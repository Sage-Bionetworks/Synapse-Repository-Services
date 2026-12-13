"""Seeds the local stack, and is safe to re-run.

- Downloads are served by LocalStack, not CloudFront (the DATA_DOWNLOAD_THROUGH_CLOUDFRONT feature off).
- The test user `local-user`, certified, in /state/user.json with its password and a fresh access token, and a
  synapseclient config for it in /state/synapseConfig.
- A user for each role in /state/users.json, as {"<role>": {"userName", "userId", "accessToken", "password"}}: admin,
  the bootstrap admin (no password: it signs in with HTTP basic and /state/admin-secret), and act (a member of the
  Access and Compliance Team), dataManager and contributor, each certified and validated.

Every password is made on the first run and kept, and every run writes fresh access tokens.
"""
import base64
import json
import os
import secrets
import urllib.error
import urllib.request

BASE = "http://localhost:8080/services-repository-develop-SNAPSHOT"
USER_NAME = "local-user"
ROLES = {"act": "local-act", "dataManager": "local-data-manager", "contributor": "local-contributor"}
ACT_TEAM_ID = 464532  # the bootstrapped Access and Compliance Team
USER_STATE, USERS_STATE, ADMIN_SECRET = "/state/user.json", "/state/users.json", "/state/admin-secret"


def admin_basic():
    secret = "admin"
    if os.path.exists(ADMIN_SECRET):
        with open(ADMIN_SECRET) as f:
            secret = f.read().strip()
    return "Basic " + base64.b64encode(f"admin:{secret}".encode()).decode()


def call(method, path, body=None, token=None, basic=False, svc="repo"):
    headers = {"Content-Type": "application/json"}
    if basic:
        headers["Authorization"] = admin_basic()
    elif token:
        headers["Authorization"] = "Bearer " + token
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(f"{BASE}/{svc}/v1{path}", data=data, method=method, headers=headers)
    with urllib.request.urlopen(request, timeout=60) as response:
        raw = response.read()
        return json.loads(raw) if raw else {}


def get_or_create_user_id(admin, user_name, password, validated):
    alias = {"alias": user_name, "type": "USER_NAME"}
    try:
        return call("POST", "/principal/alias", alias, admin)["principalId"]
    except urllib.error.HTTPError as e:
        if e.code != 404:
            raise
    call("POST", "/admin/user", {"email": f"{user_name}@example.org", "username": user_name, "password": password,
                                 "tou": True, "validatedUser": validated}, admin)
    return call("POST", "/principal/alias", alias, admin)["principalId"]


def read_json(path):
    if not os.path.exists(path):
        return {}
    with open(path) as f:
        return json.load(f)


def write_private(path, text):
    with open(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as f:
        f.write(text)


def certified_user(admin, user_name, password, validated=False):
    """The user, made if missing, certified, with a fresh access token."""
    # Letters, digits and a symbol, which the password policy requires
    password = password or "Aa1!" + secrets.token_hex(12)
    principal_id = get_or_create_user_id(admin, user_name, password, validated)
    call("PUT", f"/admin/user/{principal_id}/certificationStatus?isCertified=true", token=admin)
    token = call("GET", f"/admin/user/{principal_id}/token", basic=True)["accessToken"]
    return {"userName": user_name, "userId": str(principal_id), "accessToken": token, "password": password}


def main():
    admin = call("GET", "/admin/user/1/token", basic=True)["accessToken"]
    call("POST", "/admin/feature/DATA_DOWNLOAD_THROUGH_CLOUDFRONT/status",
         {"feature": "DATA_DOWNLOAD_THROUGH_CLOUDFRONT", "enabled": False}, admin)
    # The web client's first page asks for each view type's default columns at once, and on an empty
    # database those requests race to create the same column models; creating them here first avoids it
    for query in ("viewEntityType=entityview&viewTypeMask=1", "viewEntityType=submissionview",
                  "viewEntityType=dataset", "viewEntityType=datasetcollection"):
        call("GET", f"/column/tableview/defaults?{query}", token=admin)

    user = certified_user(admin, USER_NAME, read_json(USER_STATE).get("password"))
    write_private(USER_STATE, json.dumps({**user, "userId": int(user["userId"])}, indent=2))
    write_private("/state/synapseConfig", f"""[authentication]
authtoken = {user["accessToken"]}

[endpoints]
repoEndpoint = {BASE}/repo/v1
authEndpoint = {BASE}/auth/v1
fileHandleEndpoint = {BASE}/file/v1
portalEndpoint = http://127.0.0.1:8888/
""")

    passwords = {role: entry.get("password") for role, entry in read_json(USERS_STATE).items()}
    users = {"admin": {"userName": call("GET", "/userProfile", token=admin)["userName"], "userId": "1",
                       "accessToken": admin}}
    for role, user_name in ROLES.items():
        users[role] = certified_user(admin, user_name, passwords.get(role), validated=True)
    call("PUT", f"/team/{ACT_TEAM_ID}/member/{users['act']['userId']}", token=admin)
    write_private(USERS_STATE, json.dumps(users, indent=2))

    print(f"seeded: {USER_NAME} ({user['userId']}) in local/.state/user.json; "
          + ", ".join(f"{role} {u['userName']} ({u['userId']})" for role, u in users.items())
          + " in local/.state/users.json")


if __name__ == "__main__":
    main()
