"""LocalStack ready hook: creates the S3 buckets, SNS topics, SQS queues and Firehose streams the local stack expects.

The lists come from Synapse-Stack-Builder, which creates the same resources for a real stack:
src/main/resources/templates/repo/sns-and-sqs-config.json and kinesis-log-streams.json, and
templates/s3/s3-buckets-config.json, copied into /stack-builder by ./local/synapse. LocalStack runs this on every
start, since its state is in memory.
"""
import json
from concurrent.futures import ThreadPoolExecutor

import boto3

STACK, INSTANCE = "dev", "local"
# Origins of the web client and of synapse-web-monorepo's dev servers, which upload to the data bucket directly
CORS = {"CORSRules": [{"AllowedOrigins": ["*"], "AllowedMethods": ["GET", "PUT", "POST", "HEAD"],
                       "AllowedHeaders": ["*"], "ExposeHeaders": ["ETag"], "MaxAgeSeconds": 3000}]}

aws = {"endpoint_url": "http://localhost:4566", "region_name": "us-east-1",
       "aws_access_key_id": "test", "aws_secret_access_key": "test"}
s3, sns, sqs = boto3.client("s3", **aws), boto3.client("sns", **aws), boto3.client("sqs", **aws)
firehose = boto3.client("firehose", **aws)

with open("/stack-builder/sns-and-sqs-config.json") as f:
    messaging = json.load(f)
with open("/stack-builder/s3-buckets-config.json") as f:
    buckets = [b["name"].replace("${stack}", STACK) for b in json.load(f)["buckets"]]
with open("/stack-builder/kinesis-log-streams.json") as f:
    streams = [d["name"] for d in json.load(f)["streamDescriptors"]]


def bucket(name):
    s3.create_bucket(Bucket=name)
    s3.put_bucket_cors(Bucket=name, CORSConfiguration=CORS)


def topic(name):
    return sns.create_topic(Name=name)["TopicArn"]


def queue(descriptor):
    name = f"{STACK}-{INSTANCE}-{descriptor['queueName']}"
    attributes = {"VisibilityTimeout": str(descriptor.get("messageVisibilityTimeoutSec", 30))}
    if name.endswith(".fifo"):
        attributes["FifoQueue"] = "true"
        sqs.create_queue(QueueName=name[:-5] + "-dead-letter.fifo", Attributes={"FifoQueue": "true"})
    else:
        sqs.create_queue(QueueName=name + "-dead-letter")
    url = sqs.create_queue(QueueName=name, Attributes=attributes)["QueueUrl"]
    arn = sqs.get_queue_attributes(QueueUrl=url, AttributeNames=["QueueArn"])["Attributes"]["QueueArn"]
    for topic_name in descriptor.get("subscribedTopicNames", []):
        sns.subscribe(TopicArn=topics[topic_name], Protocol="sqs", Endpoint=arn,
                      Attributes={"RawMessageDelivery": "true"})


def stream(name):
    # The access records and snapshots that the workers send, as files in the log bucket
    prefix = f"{STACK}{INSTANCE}{name}"
    firehose.create_delivery_stream(DeliveryStreamName=prefix, DeliveryStreamType="DirectPut",
                                    ExtendedS3DestinationConfiguration={
                                        "BucketARN": f"arn:aws:s3:::{STACK}.log.sagebase.org",
                                        "RoleARN": "arn:aws:iam::000000000000:role/firehose",
                                        "Prefix": f"{prefix}/records/"})


with ThreadPoolExecutor(8) as pool:
    list(pool.map(bucket, buckets))
    stack_topics = list(pool.map(topic, [f"{STACK}-{INSTANCE}-{t}" for t in messaging["snsTopicNames"]]))
    global_topics = list(pool.map(topic, messaging["snsGlobalTopicNames"]))
    topics = dict(zip(messaging["snsTopicNames"] + messaging["snsGlobalTopicNames"], stack_topics + global_topics))
    list(pool.map(queue, messaging["queueDescriptors"]))
    list(pool.map(stream, streams))
print(f"synapse-local: {len(buckets)} buckets, {len(topics)} topics, {len(messaging['queueDescriptors'])} queues, "
      f"{len(streams)} streams")
