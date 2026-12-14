"""LocalStack ready hook: creates the S3 buckets, SNS topics, SQS queues and Firehose streams the local stack expects.

The lists come from Synapse-Stack-Builder, which creates the same resources for a real stack:
src/main/resources/templates/repo/sns-and-sqs-config.json and kinesis-log-streams.json, and
templates/s3/s3-buckets-config.json, copied into /stack-builder by ./local/synapse. The queues and subscriptions are
the template's (repo/sns-and-sqs-template.json.vpt): SNS envelopes, and a dead-letter queue where a queue names a
failure count. LocalStack runs this on every start, since its state is in memory, and ./local/synapse up runs it again
on a running LocalStack, so it creates what is missing and gives what exists the config's attributes.
"""
import json
import xml.etree.ElementTree as ElementTree
from concurrent.futures import ThreadPoolExecutor

import boto3

# The stack and instance that local/settings.xml gives the backend
PROPERTIES = {element.tag.rpartition("}")[2]: element.text for element in ElementTree.parse("/settings.xml").iter()}
STACK, INSTANCE = PROPERTIES["org.sagebionetworks.stack"], PROPERTIES["org.sagebionetworks.stack.instance"]
# Pages on this machine, such as the web client and synapse-web-monorepo's apps, upload to the buckets directly; a page
# on any other origin may not read or write them
CORS = {"CORSRules": [{"AllowedOrigins": ["http://localhost:*", "http://127.0.0.1:*"],
                       "AllowedMethods": ["GET", "PUT", "POST", "HEAD"],
                       "AllowedHeaders": ["*"], "ExposeHeaders": ["ETag"], "MaxAgeSeconds": 3000}]}

aws = {"endpoint_url": "http://localhost:4566", "region_name": "us-east-1",
       "aws_access_key_id": "test", "aws_secret_access_key": "test"}
s3, sns, sqs = boto3.client("s3", **aws), boto3.client("sns", **aws), boto3.client("sqs", **aws)
firehose = boto3.client("firehose", **aws)

with open("/stack-builder/sns-and-sqs-config.json") as f:
    messaging = json.load(f)
with open("/stack-builder/s3-buckets-config.json") as f:
    buckets = [b["name"].replace("${stack}", STACK) for b in json.load(f)["buckets"]]
# The bucket the integration tests use as a user's own (StackConfiguration.getExternalS3TestBucketName), which a real
# stack's account has apart from Stack-Builder
buckets.append(f"{STACK}.external.s3.test.sagebase.org")
with open("/stack-builder/kinesis-log-streams.json") as f:
    streams = [d["name"] for d in json.load(f)["streamDescriptors"]]


def bucket(name):
    try:
        s3.create_bucket(Bucket=name)
    except s3.exceptions.BucketAlreadyOwnedByYou:
        pass  # made by an earlier run
    s3.put_bucket_cors(Bucket=name, CORSConfiguration=CORS)


def topic(name):
    return sns.create_topic(Name=name)["TopicArn"]


def queue_arn(url):
    return sqs.get_queue_attributes(QueueUrl=url, AttributeNames=["QueueArn"])["Attributes"]["QueueArn"]


def create_queue(name, attributes):
    try:
        return sqs.create_queue(QueueName=name, Attributes=attributes)["QueueUrl"]
    except sqs.exceptions.QueueNameExists:
        # Made by an earlier run, with attributes the config has changed since
        url = sqs.get_queue_url(QueueName=name)["QueueUrl"]
        sqs.set_queue_attributes(QueueUrl=url, Attributes={k: v for k, v in attributes.items() if k != "FifoQueue"})
        return url


def queue(descriptor):
    name = f"{STACK}-{INSTANCE}-{descriptor['queueName']}"
    attributes = {"VisibilityTimeout": str(descriptor.get("messageVisibilityTimeoutSec", 30))}
    if "messageRetentionPeriodSec" in descriptor:
        attributes["MessageRetentionPeriod"] = str(descriptor["messageRetentionPeriodSec"])
    fifo = {"FifoQueue": "true"} if name.endswith(".fifo") else {}
    attributes.update(fifo)
    if "deadLetterQueueMaxFailureCount" in descriptor:
        # SQS lets a FIFO queue send its dead letters only to a FIFO queue, whose name, as Stack-Builder's
        # SqsQueueDescriptor makes it, ends in .fifo too
        dead_letter_name = name.removesuffix(".fifo") + "-dead-letter" + (".fifo" if fifo else "")
        dead_letter = create_queue(dead_letter_name, fifo)
        attributes["RedrivePolicy"] = json.dumps({"deadLetterTargetArn": queue_arn(dead_letter),
                                                  "maxReceiveCount": str(descriptor["deadLetterQueueMaxFailureCount"])})
    arn = queue_arn(create_queue(name, attributes))
    for topic_name in descriptor.get("subscribedTopicNames", []):
        sns.subscribe(TopicArn=topics[topic_name], Protocol="sqs", Endpoint=arn)


def stream(name):
    # The access records and snapshots that the workers send, as files in the log bucket
    prefix = f"{STACK}{INSTANCE}{name}"
    try:
        firehose.create_delivery_stream(DeliveryStreamName=prefix, DeliveryStreamType="DirectPut",
                                        ExtendedS3DestinationConfiguration={
                                            "BucketARN": f"arn:aws:s3:::{STACK}.log.sagebase.org",
                                            "RoleARN": "arn:aws:iam::000000000000:role/firehose",
                                            "Prefix": f"{prefix}/records/"})
    except firehose.exceptions.ResourceInUseException:
        pass  # made by an earlier run


with ThreadPoolExecutor(8) as pool:
    list(pool.map(bucket, buckets))
    stack_topics = list(pool.map(topic, [f"{STACK}-{INSTANCE}-{t}" for t in messaging["snsTopicNames"]]))
    global_topics = list(pool.map(topic, messaging["snsGlobalTopicNames"]))
    topics = dict(zip(messaging["snsTopicNames"] + messaging["snsGlobalTopicNames"], stack_topics + global_topics))
    list(pool.map(queue, messaging["queueDescriptors"]))
    list(pool.map(stream, streams))
print(f"synapse-local: {len(buckets)} buckets, {len(topics)} topics, {len(messaging['queueDescriptors'])} queues, "
      f"{len(streams)} streams")
