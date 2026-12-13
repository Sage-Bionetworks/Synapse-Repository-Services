"""Proves the local stack works end to end, as the seeded user (/state/user.json):

1. the REST API answers, as the local stack;
2. a file goes up through a presigned S3 URL (LocalStack) and comes back with the same bytes;
3. a table's rows go through a transaction and a query, which the workers serve through SNS and SQS;
4. the local markdown service, which renders every notification, renders markdown;
5. LocalStack has every queue Synapse-Stack-Builder names, and each that names a failure count has its dead-letter queue.
"""
import hashlib
import json
import sys
import time
import urllib.error
import urllib.request

BASE = "http://localhost:8080/services-repository-develop-SNAPSHOT"
with open("/state/user.json") as f:
    TOKEN = json.load(f)["accessToken"]
failures = 0


def call(method, path, body=None, svc="repo", raw=False):
    headers = {"Authorization": "Bearer " + TOKEN, "Content-Type": "application/json"}
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(f"{BASE}/{svc}/v1{path}", data=data, method=method, headers=headers)
    with urllib.request.urlopen(request, timeout=60) as response:
        text = response.read()
        return response.status, (text.decode() if raw else (json.loads(text) if text else {}))


def check(label, ok, detail=""):
    global failures
    print(f"  {'OK  ' if ok else 'FAIL'}  {label}" + (f": {detail}" if detail and not ok else ""))
    failures += 0 if ok else 1


def wait_job(path, timeout=300):
    """Polls an asynchronous job while it is processing (202) and returns its response (201)."""
    deadline = time.time() + timeout
    while time.time() < deadline:
        status, body = call("GET", path)
        if status != 202:
            return body
        time.sleep(2)
    raise TimeoutError(path)


def upload(project_id, content):
    md5 = hashlib.md5(content).hexdigest()
    _, upload_status = call("POST", "/file/multipart", {
        "concreteType": "org.sagebionetworks.repo.model.file.MultipartUploadRequest", "fileName": "hello.txt",
        "contentType": "text/plain", "contentMD5Hex": md5, "fileSizeBytes": len(content),
        "partSizeBytes": 5 * 1024 * 1024}, svc="file")
    upload_id = upload_status["uploadId"]
    _, urls = call("POST", f"/file/multipart/{upload_id}/presigned/url/batch",
                   {"uploadId": upload_id, "partNumbers": [1], "contentType": "text/plain"}, svc="file")
    part = urls["partPresignedUrls"][0]
    put = urllib.request.Request(part["uploadPresignedUrl"], data=content, method="PUT",
                                 headers=part.get("signedHeaders") or {"Content-Type": "text/plain"})
    urllib.request.urlopen(put, timeout=60).read()
    call("PUT", f"/file/multipart/{upload_id}/add/1?partMD5Hex={md5}", svc="file")
    _, done = call("PUT", f"/file/multipart/{upload_id}/complete", svc="file")
    _, entity = call("POST", "/entity", {"name": "hello.txt", "parentId": project_id,
                                         "dataFileHandleId": done["resultFileHandleId"],
                                         "concreteType": "org.sagebionetworks.repo.model.FileEntity"})
    return entity["id"]


def sqs(action, body):
    # LocalStack routes a request by its X-Amz-Target, and checks no signature
    request = urllib.request.Request("http://localhost.localstack.cloud:4566/", data=json.dumps(body).encode(),
                                     method="POST", headers={"Content-Type": "application/x-amz-json-1.0",
                                                             "X-Amz-Target": "AmazonSQS." + action})
    with urllib.request.urlopen(request, timeout=60) as response:
        return json.loads(response.read())


def check_queues():
    with open("/local/.stack-builder/sns-and-sqs-config.json") as f:
        descriptors = json.load(f)["queueDescriptors"]
    urls = {url.rsplit("/", 1)[1]: url for url in sqs("ListQueues", {"QueueNamePrefix": "dev-local-"})["QueueUrls"]}
    missing = []
    for descriptor in descriptors:
        name = "dev-local-" + descriptor["queueName"]
        if name not in urls:
            missing.append(name)
        elif "deadLetterQueueMaxFailureCount" in descriptor:
            # SQS refuses a dead-letter queue of the other kind, FIFO or standard, so its presence settles its kind too
            policy = sqs("GetQueueAttributes", {"QueueUrl": urls[name], "AttributeNames": ["RedrivePolicy"]})
            target = json.loads(policy.get("Attributes", {}).get("RedrivePolicy", "{}")).get("deadLetterTargetArn", "")
            if target.rpartition(":")[2] not in urls:
                missing.append(f"{name}'s dead-letter queue")
    check("LocalStack has every queue Synapse-Stack-Builder names, with its dead-letter queue", not missing,
          ", ".join(missing))


def main():
    status, version = call("GET", "/version")
    check("the REST API answers as the local stack", version.get("stackInstance") == "local", str(version))
    check_queues()

    _, project = call("POST", "/entity", {"name": f"verify {int(time.time())}",
                                          "concreteType": "org.sagebionetworks.repo.model.Project"})
    project_id = project["id"]
    try:
        content = f"hello from the local stack, {time.time()}\n".encode()
        file_id = upload(project_id, content)
        _, url = call("GET", f"/entity/{file_id}/file?redirect=false", raw=True)
        downloaded = urllib.request.urlopen(url, timeout=60).read()
        check("a file goes up and comes back through LocalStack's S3", downloaded == content,
              f"downloaded {downloaded[:60]!r} from {url.split('?')[0]}")

        _, column = call("POST", "/column", {"name": "n", "columnType": "INTEGER"})
        _, table = call("POST", "/entity", {"name": "numbers", "parentId": project_id, "columnIds": [column["id"]],
                                            "concreteType": "org.sagebionetworks.repo.model.table.TableEntity"})
        table_id = table["id"]
        _, job = call("POST", f"/entity/{table_id}/table/transaction/async/start", {
            "concreteType": "org.sagebionetworks.repo.model.table.TableUpdateTransactionRequest",
            "entityId": table_id, "changes": [{
                "concreteType": "org.sagebionetworks.repo.model.table.AppendableRowSetRequest",
                "entityId": table_id, "toAppend": {
                    "concreteType": "org.sagebionetworks.repo.model.table.PartialRowSet", "tableId": table_id,
                    "rows": [{"values": [{"key": column["id"], "value": str(n)}]} for n in (1, 2, 3)]}}]})
        wait_job(f"/entity/{table_id}/table/transaction/async/get/{job['token']}")
        _, job = call("POST", f"/entity/{table_id}/table/query/async/start", {
            "concreteType": "org.sagebionetworks.repo.model.table.QueryBundleRequest", "entityId": table_id,
            "query": {"sql": f"select sum(n) from {table_id}"}, "partMask": 1})
        result = wait_job(f"/entity/{table_id}/table/query/async/get/{job['token']}")
        total = result["queryResult"]["queryResults"]["rows"][0]["values"][0]
        check("a table's rows go through the workers and come back from a query", total == "6", f"sum was {total}")
    finally:
        call("DELETE", f"/entity/{project_id}")

    markdown = urllib.request.Request("http://localhost:8089/md2html", method="POST",
                                      data=json.dumps({"markdown": "**local**", "output": "html"}).encode(),
                                      headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(markdown, timeout=60) as response:
        html = json.loads(response.read())["result"]
    check("the local markdown service renders markdown", "<strong>local</strong>" in html, html[:200])
    sys.exit(1 if failures else 0)


if __name__ == "__main__":
    try:
        main()
    except urllib.error.HTTPError as e:
        sys.exit(f"  FAIL  {e.code} {e.url}: {e.read()[:300].decode(errors='replace')}")
