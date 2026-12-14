"""Proves the local stack works end to end, as the seeded user (/state/user.json):

1. the REST API answers, as the local stack;
2. each test user with a password (/state/user.json, /state/users.json) signs in with it;
3. a CSV file goes up through a presigned S3 URL (LocalStack), comes back with the same bytes, and the workers make its
   preview, which LocalStack serves;
4. a table's rows go through a transaction and a query, which the workers serve through SNS and SQS;
5. the local markdown service, which renders every notification, renders markdown;
6. LocalStack has every queue Synapse-Stack-Builder names, and each that names a failure count has its dead-letter queue;
7. with SYNAPSE_LOCAL_LAMBDA=1, a Lambda function on LocalStack reaches the backend, and the backend's address of its
   function URL reaches the function;
8. with the governance demo seeded (/state/demo.json, ./local/synapse seed --demo): who may download each tier's files
   and query its table, each committee's queue, and the notifications, which stay in LocalStack's S3.
"""
import base64
import hashlib
import io
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request
import zipfile

BASE = "http://localhost:8080/services-repository-develop-SNAPSHOT"
with open("/state/user.json") as f:
    TOKEN = json.load(f)["accessToken"]
failures = 0


def call(method, path, body=None, svc="repo", raw=False, token=TOKEN):
    headers = {"Content-Type": "application/json", **({"Authorization": "Bearer " + token} if token else {})}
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


def status_of(method, path, body=None, svc="repo", raw=False, token=TOKEN):
    """The HTTP status of the call, and its body: for a call that may be refused."""
    try:
        return call(method, path, body, svc, raw, token)
    except urllib.error.HTTPError as e:
        return e.code, {}


def upload(project_id, content):
    md5 = hashlib.md5(content).hexdigest()
    _, upload_status = call("POST", "/file/multipart", {
        "concreteType": "org.sagebionetworks.repo.model.file.MultipartUploadRequest", "fileName": "hello.csv",
        "contentType": "text/csv", "contentMD5Hex": md5, "fileSizeBytes": len(content),
        "partSizeBytes": 5 * 1024 * 1024}, svc="file")
    upload_id = upload_status["uploadId"]
    _, urls = call("POST", f"/file/multipart/{upload_id}/presigned/url/batch",
                   {"uploadId": upload_id, "partNumbers": [1], "contentType": "text/csv"}, svc="file")
    part = urls["partPresignedUrls"][0]
    put = urllib.request.Request(part["uploadPresignedUrl"], data=content, method="PUT",
                                 headers=part.get("signedHeaders") or {"Content-Type": "text/csv"})
    urllib.request.urlopen(put, timeout=60).read()
    call("PUT", f"/file/multipart/{upload_id}/add/1?partMD5Hex={md5}", svc="file")
    _, done = call("PUT", f"/file/multipart/{upload_id}/complete", svc="file")
    _, entity = call("POST", "/entity", {"name": "hello.csv", "parentId": project_id,
                                         "dataFileHandleId": done["resultFileHandleId"],
                                         "concreteType": "org.sagebionetworks.repo.model.FileEntity"})
    return entity["id"]


LOCALSTACK = "http://localhost.localstack.cloud:4566"


def sqs(action, body):
    # LocalStack routes a request by its X-Amz-Target, and checks no signature
    request = urllib.request.Request(LOCALSTACK + "/", data=json.dumps(body).encode(), method="POST",
                                     headers={"Content-Type": "application/x-amz-json-1.0",
                                              "X-Amz-Target": "AmazonSQS." + action})
    with urllib.request.urlopen(request, timeout=60) as response:
        return json.loads(response.read())


def sign_in(user_name, password):
    """The access token of a sign-in with the password, or None."""
    status, body = status_of("POST", "/login2", {"username": user_name, "password": password}, svc="auth", token=None)
    return body.get("accessToken") if status == 201 else None


def check_sign_ins():
    users = {"local-user": json.load(open("/state/user.json"))}
    if os.path.exists("/state/users.json"):
        users.update(json.load(open("/state/users.json")))
    refused = [name for name, user in users.items()
               if user.get("password")
               and status_of("GET", "/userProfile", token=sign_in(user["userName"], user["password"]) or "-")[1].get(
                   "userName") != user["userName"]]
    check("each test user signs in with its password", not refused, ", ".join(refused))


def preview_text(entity_id, token=TOKEN, timeout=120):
    """The text of the file's preview, which a worker makes after the upload, served by LocalStack's S3."""
    deadline = time.time() + timeout
    while time.time() < deadline:
        status, url = status_of("GET", f"/entity/{entity_id}/filepreview?redirect=false", raw=True, token=token)
        if status == 200:
            return urllib.request.urlopen(url, timeout=60).read().decode(errors="replace")
        time.sleep(3)
    return ""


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


# A function that answers with the backend's /version, which it reaches on the stack's network
HANDLER = """import urllib.request
def handler(event, context):
    url = "http://backend:8080/services-repository-develop-SNAPSHOT/repo/v1/version"
    with urllib.request.urlopen(url, timeout=30) as response:
        return {"statusCode": 200, "body": response.read().decode()}
"""


def lambda_api(method, path, body=None):
    # LocalStack routes a request by the service its signature names, and checks no signature
    headers = {"Content-Type": "application/json",
               "Authorization": "AWS4-HMAC-SHA256 Credential=test/20260101/us-east-1/lambda/aws4_request, "
                                "SignedHeaders=host, Signature=0"}
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(LOCALSTACK + path, data=data, method=method, headers=headers)
    with urllib.request.urlopen(request, timeout=60) as response:
        text = response.read()
        return json.loads(text) if text else {}


def check_lambda():
    name = f"synapse-local-verify-{int(time.time())}"
    code = io.BytesIO()
    with zipfile.ZipFile(code, "w") as archive:
        archive.writestr("handler.py", HANDLER)
    lambda_api("POST", "/2015-03-31/functions", {
        "FunctionName": name, "Runtime": "python3.13", "Handler": "handler.handler", "Timeout": 60,
        "Role": "arn:aws:iam::000000000000:role/lambda", "Code": {"ZipFile": base64.b64encode(code.getvalue()).decode()}})
    try:
        # The first function pulls LocalStack's Python runtime image
        deadline = time.time() + 300
        while lambda_api("GET", f"/2015-03-31/functions/{name}")["Configuration"].get("State") != "Active":
            if time.time() > deadline:
                raise TimeoutError(f"the function {name} never became active")
            time.sleep(2)
        function_url = lambda_api("POST", f"/2021-10-31/functions/{name}/url", {"AuthType": "NONE"})["FunctionUrl"]
        url_id = function_url.split("//", 1)[1].split(".", 1)[0]
        with urllib.request.urlopen(f"http://localhost:8082/lambda-url/{url_id}/", timeout=120) as response:
            body = response.read().decode()
        check("a Lambda function reaches the backend, and the backend reaches its function URL",
              '"stackInstance":"local"' in body.replace(" ", ""), body[:200])
    finally:
        lambda_api("DELETE", f"/2015-03-31/functions/{name}")


def main():
    status, version = call("GET", "/version")
    check("the REST API answers as the local stack", version.get("stackInstance") == "local", str(version))
    check_sign_ins()
    check_queues()

    _, project = call("POST", "/entity", {"name": f"verify {int(time.time())}",
                                          "concreteType": "org.sagebionetworks.repo.model.Project"})
    project_id = project["id"]
    try:
        content = f"greeting,sent\nhello from the local stack,{time.time()}\n".encode()
        file_id = upload(project_id, content)
        _, url = call("GET", f"/entity/{file_id}/file?redirect=false", raw=True)
        downloaded = urllib.request.urlopen(url, timeout=60).read()
        check("a file goes up and comes back through LocalStack's S3", downloaded == content,
              f"downloaded {downloaded[:60]!r} from {url.split('?')[0]}")
        preview = preview_text(file_id)
        check("the workers make a CSV file's preview, which LocalStack's S3 serves", "greeting" in preview,
              preview[:100] or "no preview within 2 minutes")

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
    if os.environ.get("SYNAPSE_LOCAL_LAMBDA") == "1":
        check_lambda()
    if os.path.exists("/state/demo.json"):
        check_demo(json.load(open("/state/demo.json")))
    sys.exit(1 if failures else 0)


def can_query(table_id, token):
    status, job = status_of("POST", f"/entity/{table_id}/table/query/async/start", {
        "concreteType": "org.sagebionetworks.repo.model.table.QueryBundleRequest", "entityId": table_id,
        "query": {"sql": f"select * from {table_id} limit 1"}, "partMask": 1}, token=token)
    if status != 201:
        return False
    for _ in range(60):
        status, result = status_of("GET", f"/entity/{table_id}/table/query/async/get/{job['token']}", token=token)
        if status != 202:
            return status in (200, 201) and bool(result["queryResult"]["queryResults"].get("rows"))
        time.sleep(2)
    return False


def review_queue(requirement_id, reviewer_token, names):
    """The requirement's submissions that the reviewer may review, as the reviewers' dashboard searches them: each
    submitter's name and the submission's state. An ACT member sees all of them, anyone else those of a requirement
    whose ACL lets one of their groups review."""
    status, page = status_of("POST", "/dataAccessSubmission/search", {"accessRequirementId": requirement_id},
                             token=reviewer_token)
    return status, {names.get(s["submitterId"], s["submitterId"]): s["state"] for s in page.get("results", [])}


def check_demo(demo):
    if not demo.get("complete"):
        check("the governance demo is seeded", False, "./local/synapse seed --demo stopped partway; run it again")
        return
    users, tiers, requirements = demo["users"], demo["tiers"], demo["requirements"]
    tokens = {name: sign_in(user["userName"], user["password"]) for name, user in users.items()}
    check("each demo user signs in with its password", all(tokens.values()),
          ", ".join(name for name, token in tokens.items() if not token))
    tokens["anonymous"] = None
    may = {"anonymous": {1}, "newuser": {1, 2}, "dana": {1, 2}, "researcher": {1, 2, 3, 4, 5}}
    wrong_downloads, wrong_queries = [], []
    for name, allowed in may.items():
        for tier, entities in tiers.items():
            downloads = status_of("GET", f"/entity/{entities['files'][0]}/file?redirect=false", raw=True,
                                  token=tokens[name])[0] == 200
            if downloads != (int(tier) in allowed):
                wrong_downloads.append(f"{name} Tier {tier}")
            if can_query(entities["table"], tokens[name]) != (int(tier) in allowed):
                wrong_queries.append(f"{name} Tier {tier}")
    check("each tier's files download for those it allows, and no one else (anonymous: 1; newuser, dana: 1-2; "
          "researcher: 1-5)", not wrong_downloads, ", ".join(wrong_downloads))
    check("each tier's clinical table answers queries from those it allows, and no one else", not wrong_queries,
          ", ".join(wrong_queries))
    preview = preview_text(tiers["4"]["files"][0], tokens["researcher"])
    check("researcher reads a Tier 4 CSV file's preview from LocalStack's S3", "participantId" in preview,
          preview[:100] or "no preview")

    with open("/state/users.json") as f:
        act = json.load(f)["act"]
    names = {user["userId"]: name for name, user in users.items()}
    for reviewer, tier, expected in (
            (act["accessToken"], "4", {"researcher": "APPROVED", "dana": "SUBMITTED", "eve": "REJECTED",
                                       "frank": "CANCELLED"}),
            (tokens["reviewer2"], "5", {"researcher": "APPROVED", "dana": "SUBMITTED"})):
        status, states = review_queue(requirements[tier], reviewer, names)
        committee = "the Access and Compliance Team" if tier == "4" else "the Second Committee"
        check(f"{committee} sees Tier {tier}'s requests in their states", states == expected,
              f"HTTP {status}: {states}")
    status, states = review_queue(requirements["4"], tokens["reviewer2"], names)
    check("the Second Committee sees none of Tier 4's requests", status == 200 and not states, f"HTTP {status}: {states}")

    # A stack other than production writes each email to its S3 bucket, as <recipient>.json, in place of sending it
    recipients = []
    for _ in range(24):
        with urllib.request.urlopen("http://localhost.localstack.cloud:4566/devdata.sagebase.org?list-type=2&max-keys=1000",
                                    timeout=60) as response:
            recipients = re.findall(r"<Key>([^<]*@[^<]*)\.json</Key>", response.read().decode(errors="replace"))
        if recipients:
            break
        time.sleep(5)
    outside = [r for r in recipients if not r.endswith("@example.org")]
    check(f"the notifications are in LocalStack's S3 ({len(recipients)}), each to a test user", recipients and not outside,
          f"to {outside[:3]}" if outside else "none within 2 minutes")


if __name__ == "__main__":
    try:
        main()
    except urllib.error.HTTPError as e:
        sys.exit(f"  FAIL  {e.code} {e.url}: {e.read()[:300].decode(errors='replace')}")
