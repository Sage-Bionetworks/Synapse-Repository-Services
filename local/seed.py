"""Seeds the local stack, and is safe to re-run.

- Downloads are served by LocalStack, not CloudFront (the DATA_DOWNLOAD_THROUGH_CLOUDFRONT feature off).
- One certified test user, `local-user`, whose password is made on the first run and kept in /state/user.json with
  a fresh access token, and a synapseclient config for it in /state/synapseConfig.
"""
import base64
import json
import os
import secrets
import urllib.error
import urllib.request

BASE = "http://localhost:8080/services-repository-develop-SNAPSHOT"
USER_NAME = "local-user"
STATE = "/state/user.json"
ADMIN_BASIC = "Basic " + base64.b64encode(b"admin:admin").decode()


def call(method, path, body=None, token=None, basic=False, svc="repo"):
    headers = {"Content-Type": "application/json"}
    if basic:
        headers["Authorization"] = ADMIN_BASIC
    elif token:
        headers["Authorization"] = "Bearer " + token
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(f"{BASE}/{svc}/v1{path}", data=data, method=method, headers=headers)
    with urllib.request.urlopen(request) as response:
        raw = response.read()
        return json.loads(raw) if raw else {}


def user_id(admin, password):
    try:
        return call("POST", "/principal/alias", {"alias": USER_NAME, "type": "USER_NAME"}, admin)["principalId"]
    except urllib.error.HTTPError as e:
        if e.code != 404:
            raise
    call("POST", "/admin/user", {"email": f"{USER_NAME}@example.org", "username": USER_NAME, "password": password,
                                 "tou": True}, admin)
    return call("POST", "/principal/alias", {"alias": USER_NAME, "type": "USER_NAME"}, admin)["principalId"]


def write_private(path, text):
    with open(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as f:
        f.write(text)


def main():
    admin = call("GET", "/admin/user/1/token", basic=True)["accessToken"]
    call("POST", "/admin/feature/DATA_DOWNLOAD_THROUGH_CLOUDFRONT/status",
         {"feature": "DATA_DOWNLOAD_THROUGH_CLOUDFRONT", "enabled": False}, admin)

    password = None
    if os.path.exists(STATE):
        with open(STATE) as f:
            password = json.load(f)["password"]
    # Letters, digits and a symbol, which the password policy requires
    password = password or "Aa1!" + secrets.token_hex(12)
    principal_id = user_id(admin, password)
    call("PUT", f"/admin/user/{principal_id}/certificationStatus?isCertified=true", token=admin)
    token = call("GET", f"/admin/user/{principal_id}/token", basic=True)["accessToken"]

    write_private(STATE, json.dumps({"userId": principal_id, "userName": USER_NAME, "password": password,
                                     "accessToken": token}, indent=2))
    write_private("/state/synapseConfig", f"""[authentication]
authtoken = {token}

[endpoints]
repoEndpoint = {BASE}/repo/v1
authEndpoint = {BASE}/auth/v1
fileHandleEndpoint = {BASE}/file/v1
portalEndpoint = http://127.0.0.1:8888/
""")
    print(f"seeded: {USER_NAME} ({principal_id}), certified; token in local/.state/user.json")


if __name__ == "__main__":
    main()
