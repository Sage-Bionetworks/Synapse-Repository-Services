"""The governance demo, which ./local/synapse seed --demo adds to the seeded stack: access tiers, access requirements,
and data access requests in each state. Fake data only.

Users, in /state/demo.json with their passwords. The act user of /state/users.json, a member of the Access and
Compliance Team (ACT), reviews Tier 4's requests.
  steward     owns the five tier projects
  researcher  certified; accepted Tier 3's terms; approved for Tier 4 by the ACT and for Tier 5 by the Second Committee
  newuser     not certified, so it cannot accept Tier 3's terms
  dana        requests for Tier 4 and Tier 5 SUBMITTED, in each committee's queue
  eve         Tier 4 request REJECTED
  frank       Tier 4 request CANCELLED by frank
  grace       Tier 4 request begun, never submitted
  reviewer2   validated, and a member of the Second Committee team, which reviews Tier 5's requests in the ACT's place

Projects, each with a wiki, a data folder of two CSV files, and a clinical table:
  Tier 1 - Open Data            anyone, signed in or not, can download (OPEN_DATA)
  Tier 2 - Registered Users     any signed-in user can download
  Tier 3 - Click-through Terms  certified users accept its terms first (a SelfSignAccessRequirement)
  Tier 4 - Controlled Access    the ACT approves each request (a ManagedACTAccessRequirement); its data has DUO codes
  Tier 5 - Second Committee     the Second Committee approves each request, through the requirement's own ACL

Each tier project is in each demo user's favorites, since search is off. Safe to re-run: a finished demo is kept as it
is, and one that stopped partway is made again.
"""
import csv
import hashlib
import io
import json
import random
import secrets
import sys
import time
import urllib.error
import urllib.request

from seed import USERS_STATE, call, certified_user, get_or_create_user_id, read_json, write_private

DEMO_STATE = "/state/demo.json"
PUBLIC, AUTHENTICATED = 273949, 273948  # the bootstrapped principals of anonymous and of every signed-in user
USERS = ["steward", "researcher", "newuser", "dana", "eve", "frank", "grace", "reviewer2"]
SECOND_COMMITTEE = "Second Committee"
TIERS = {
    1: ("Tier 1 - Open Data", "Anyone, signed in or not, can browse and download."),
    2: ("Tier 2 - Registered Users", "Sign in to download."),
    3: ("Tier 3 - Click-through Terms", "Certified users accept the terms of use, then download."),
    4: ("Tier 4 - Controlled Access", "The Access and Compliance Team approves each request. Data use: Alzheimer "
                                      "disease research only (DUO:0000007), publication required (DUO:0000019), "
                                      "approved users only (DUO:0000026)."),
    5: ("Tier 5 - Second Committee", "The Second Committee, not the Access and Compliance Team, approves each "
                                     "request. Data use: Parkinson disease research only (DUO:0000007)."),
}
DUO = {4: {"dataUseCodes": ["DUO:0000007", "DUO:0000019", "DUO:0000026"], "dataUseDisease": ["MONDO:0004975"]},
       5: {"dataUseCodes": ["DUO:0000007"], "dataUseDisease": ["MONDO:0005180"]}}
COLUMNS = [("participantId", "STRING", 20), ("age", "INTEGER", None), ("sex", "STRING", 2),
           ("diagnosis", "STRING", 20), ("apoe4Carrier", "BOOLEAN", None), ("mmse", "INTEGER", None)]


def entity_child(token, name, parent_id=None):
    """The ID of the entity of that name under the parent (a project when there is none), or None."""
    try:
        return call("POST", "/entity/child", {"entityName": name, "parentId": parent_id}, token)["id"]
    except urllib.error.HTTPError as e:
        if e.code != 404:
            raise
        return None


def create(token, concrete_type, name, parent_id=None, **fields):
    return call("POST", "/entity", {"concreteType": f"org.sagebionetworks.repo.model.{concrete_type}", "name": name,
                                    "parentId": parent_id, **fields}, token)["id"]


def annotate(token, entity_id, values):
    annotations = call("GET", f"/entity/{entity_id}/annotations2", token=token)
    annotations["annotations"] = {key: {"type": "LONG" if isinstance(value, int) else "STRING",
                                        "value": [str(v) for v in (value if isinstance(value, list) else [value])]}
                                  for key, value in values.items()}
    call("PUT", f"/entity/{entity_id}/annotations2", annotations, token)


def share(token, entity_id, principal_id, access):
    acl = call("GET", f"/entity/{entity_id}/acl", token=token)
    acl["resourceAccess"] = [ra for ra in acl["resourceAccess"] if ra["principalId"] != principal_id]
    acl["resourceAccess"].append({"principalId": principal_id, "accessType": access})
    call("PUT", f"/entity/{entity_id}/acl", acl, token)


def upload_csv(token, parent_id, name, rows):
    """A CSV file of the rows, through a presigned S3 upload; its preview the backend's workers make."""
    buffer = io.StringIO()
    writer = csv.DictWriter(buffer, fieldnames=list(rows[0]), lineterminator="\n")
    writer.writeheader()
    writer.writerows(rows)
    content = buffer.getvalue().encode()
    md5 = hashlib.md5(content).hexdigest()
    upload = call("POST", "/file/multipart", {
        "concreteType": "org.sagebionetworks.repo.model.file.MultipartUploadRequest", "fileName": name,
        "contentType": "text/csv", "contentMD5Hex": md5, "fileSizeBytes": len(content),
        "partSizeBytes": 5 * 1024 * 1024}, token, svc="file")
    if upload["state"] == "COMPLETED":
        # Synapse keeps a user's upload of the same file, as from an earlier run, and answers with it
        return create(token, "FileEntity", name, parent_id, dataFileHandleId=upload["resultFileHandleId"])
    upload_id = upload["uploadId"]
    part = call("POST", f"/file/multipart/{upload_id}/presigned/url/batch",
                {"uploadId": upload_id, "partNumbers": [1], "contentType": "text/csv"}, token,
                svc="file")["partPresignedUrls"][0]
    urllib.request.urlopen(urllib.request.Request(part["uploadPresignedUrl"], data=content, method="PUT",
                                                  headers=part.get("signedHeaders") or {"Content-Type": "text/csv"}),
                           timeout=60).read()
    call("PUT", f"/file/multipart/{upload_id}/add/1?partMD5Hex={md5}", token=token, svc="file")
    handle_id = call("PUT", f"/file/multipart/{upload_id}/complete", token=token, svc="file")["resultFileHandleId"]
    return create(token, "FileEntity", name, parent_id, dataFileHandleId=handle_id)


def wait_job(token, path):
    """The response of an asynchronous job, once it is no longer processing."""
    for _ in range(150):
        response = call("GET", path, token=token)
        if response.get("jobState") != "PROCESSING":
            return response
        time.sleep(2)
    raise TimeoutError(path)


def clinical_table(token, parent_id, cohort):
    column_ids = [call("POST", "/column", {"name": name, "columnType": kind,
                                           **({"maximumSize": size} if size else {})}, token)["id"]
                  for name, kind, size in COLUMNS]
    table_id = create(token, "table.TableEntity", "clinical", parent_id, columnIds=column_ids)
    job = call("POST", f"/entity/{table_id}/table/transaction/async/start", {
        "concreteType": "org.sagebionetworks.repo.model.table.TableUpdateTransactionRequest", "entityId": table_id,
        "changes": [{"concreteType": "org.sagebionetworks.repo.model.table.AppendableRowSetRequest",
                     "entityId": table_id, "toAppend": {
                         "concreteType": "org.sagebionetworks.repo.model.table.PartialRowSet", "tableId": table_id,
                         "rows": [{"values": [{"key": column_id, "value": str(row[name]).lower()
                                               if isinstance(row[name], bool) else str(row[name])}
                                              for column_id, (name, _, _) in zip(column_ids, COLUMNS)]}
                                  for row in cohort]}}]}, token)
    wait_job(token, f"/entity/{table_id}/table/transaction/async/get/{job['token']}")
    return table_id


def tier_project(steward, tier):
    """The tier's project: its wiki, a data folder of two CSV files, and a clinical table, all fake."""
    name, about = TIERS[tier]
    rng = random.Random(tier)
    cohort = [{"participantId": f"T{tier}-{i:03d}", "age": rng.randint(45, 90), "sex": rng.choice("FM"),
               "diagnosis": rng.choice(["control", "MCI", "AD", "ALS", "PD"]), "apoe4Carrier": rng.random() < 0.3,
               "mmse": rng.randint(10, 30)} for i in range(1, 21)]
    assays = [{"participantId": row["participantId"], "assay": rng.choice(["rnaSeq", "proteomics", "WGS"]),
               "qcPass": rng.random() > 0.1} for row in cohort]
    project_id = create(steward, "Project", name)
    call("POST", f"/entity/{project_id}/wiki", {"title": name, "markdown": f"# {name}\n{about} Fake data."}, steward)
    folder_id = create(steward, "Folder", "data", project_id)
    files = [upload_csv(steward, folder_id, file_name, rows)
             for file_name, rows in (("participants.csv", cohort), ("assay_summary.csv", assays))]
    for entity_id in [folder_id] + files:
        annotate(steward, entity_id, {"tier": tier, **DUO.get(tier, {})})
    return {"project": project_id, "folder": folder_id, "files": files,
            "table": clinical_table(steward, project_id, cohort)}


def requirement(admin, concrete_type, project_id, name, terms, **fields):
    """An access requirement on the whole project, its folder and table too, with its terms as its wiki."""
    ar = call("POST", "/accessRequirement", {
        "concreteType": f"org.sagebionetworks.repo.model.{concrete_type}", "accessType": "DOWNLOAD", "name": name,
        "description": name, "subjectIds": [{"id": project_id, "type": "ENTITY"}], **fields}, admin)
    call("POST", f"/access_requirement/{ar['id']}/wiki", {"title": name, "markdown": terms}, admin)
    return str(ar["id"])


def request(user, project_id, requirement_id, purpose, submit=True):
    """A data access request from the user, submitted unless asked not to; the submission's ID."""
    research_project = call("POST", "/researchProject", {
        "accessRequirementId": requirement_id, "projectLead": user["userName"], "institution": "Local University",
        "intendedDataUseStatement": purpose}, user["accessToken"])
    data_access_request = call("POST", "/dataAccessRequest", {
        "concreteType": "org.sagebionetworks.repo.model.dataaccess.Request", "accessRequirementId": requirement_id,
        "researchProjectId": research_project["id"],
        "accessorChanges": [{"userId": user["userId"], "type": "GAIN_ACCESS"}]}, user["accessToken"])
    if not submit:
        return None
    return call("POST", f"/dataAccessRequest/{data_access_request['id']}/submission", {
        "requestId": data_access_request["id"], "requestEtag": data_access_request["etag"],
        "subjectId": project_id, "subjectType": "ENTITY"}, user["accessToken"])["submissionId"]


def review(reviewer, submission_id, state, reason=None):
    call("PUT", f"/dataAccessSubmission/{submission_id}",
         {"submissionId": submission_id, "newState": state, **({"rejectedReason": reason} if reason else {})},
         reviewer["accessToken"])


def second_committee(admin, member_id):
    """The Second Committee team, made if missing, with the member in it."""
    teams = call("GET", "/teams?fragment=Second%20Committee", token=admin).get("results", [])
    team = next((t for t in teams if t["name"] == SECOND_COMMITTEE), None) or call("POST", "/team", {
        "name": SECOND_COMMITTEE, "description": "Reviews Tier 5's data access requests. Local stack only.",
        "canPublicJoin": False}, admin)
    call("PUT", f"/team/{team['id']}/member/{member_id}", token=admin)
    return team["id"]


def demo_users(admin, previous):
    users = {}
    for name in USERS:
        password = previous.get(name, {}).get("password")
        if name == "newuser":
            password = password or "Aa1!" + secrets.token_hex(12)
            user_id = get_or_create_user_id(admin, "local-demo-newuser", password, False)
            token = call("GET", f"/admin/user/{user_id}/token", basic=True)["accessToken"]
            users[name] = {"userName": "local-demo-newuser", "userId": str(user_id), "accessToken": token,
                           "password": password}
        else:
            users[name] = certified_user(admin, f"local-demo-{name}", password, validated=(name == "reviewer2"))
    return users


def save(state):
    write_private(DEMO_STATE, json.dumps(state, indent=2))


def main():
    admin = call("GET", "/admin/user/1/token", basic=True)["accessToken"]
    previous = read_json(DEMO_STATE)
    if previous.get("complete") and all(entity_child(admin, name) for name, _ in TIERS.values()):
        print("The governance demo is already seeded (local/.state/demo.json).")
        return
    users = demo_users(admin, previous.get("users", {}))
    save({"complete": False, "users": users})
    act = read_json(USERS_STATE)["act"]
    steward = users["steward"]["accessToken"]
    # A demo that stopped partway is made again
    for name, _ in TIERS.values():
        stale = entity_child(admin, name)
        if stale:
            call("DELETE", f"/entity/{stale}", token=admin)

    tiers = {tier: tier_project(steward, tier) for tier in TIERS}
    share(steward, tiers[1]["project"], PUBLIC, ["READ"])
    for tier in TIERS:
        share(steward, tiers[tier]["project"], AUTHENTICATED, ["READ", "DOWNLOAD"])
    for entity_id in [tiers[1]["folder"], tiers[1]["table"]] + tiers[1]["files"]:
        call("PUT", f"/entity/{entity_id}/datatype?type=OPEN_DATA", token=admin)

    requirements = {
        3: requirement(admin, "SelfSignAccessRequirement", tiers[3]["project"], "Tier 3 terms of use",
                       "I will not attempt to re-identify participants, and I will cite the dataset in any "
                       "publication.", isCertifiedUserRequired=True, isValidatedProfileRequired=False),
        4: requirement(admin, "ManagedACTAccessRequirement", tiers[4]["project"], "Tier 4 controlled access",
                       "Alzheimer disease research only (DUO:0000007). Publication required (DUO:0000019). The "
                       "Access and Compliance Team grants access to named users after it reviews an intended data "
                       "use statement.", isIDURequired=True, isIDUPublic=False),
        5: requirement(admin, "ManagedACTAccessRequirement", tiers[5]["project"], "Tier 5 second committee",
                       "Parkinson disease research only (DUO:0000007). The Second Committee grants access to named "
                       "users after it reviews an intended data use statement.", isIDURequired=True,
                       isIDUPublic=False),
    }
    call("POST", "/accessApproval", {"concreteType": "org.sagebionetworks.repo.model.AccessApproval",
                                     "requirementId": requirements[3], "accessorId": users["researcher"]["userId"]},
         users["researcher"]["accessToken"])

    tier4 = (tiers[4]["project"], requirements[4])
    review(act, request(users["researcher"], *tier4, "Train an APOE4-stratified progression model for Alzheimer "
                                                     "disease."), "APPROVED")
    request(users["dana"], *tier4, "Study sex differences in MMSE decline in Alzheimer disease.")
    review(act, request(users["eve"], *tier4, "Build a general-purpose clinical model across diseases."),
           "REJECTED", "The purpose is outside DUO:0000007 (Alzheimer disease research only).")
    submission = request(users["frank"], *tier4, "Compare ALS and Alzheimer disease biomarkers.")
    call("PUT", f"/dataAccessSubmission/{submission}/cancellation", token=users["frank"]["accessToken"])
    request(users["grace"], *tier4, "Replicate a published Alzheimer disease GWAS.", submit=False)

    # The Second Committee reviews Tier 5's requests: the requirement's ACL lets the team review its submissions
    team_id = second_committee(admin, users["reviewer2"]["userId"])
    call("POST", f"/accessRequirement/{requirements[5]}/acl", {
        "id": requirements[5], "resourceAccess": [{"principalId": int(team_id), "accessType": ["REVIEW_SUBMISSIONS"]}]},
         admin)
    tier5 = (tiers[5]["project"], requirements[5])
    review(users["reviewer2"], request(users["researcher"], *tier5, "Map dopaminergic decline in Parkinson "
                                                                   "disease."), "APPROVED")
    request(users["dana"], *tier5, "Study sleep and Parkinson disease progression.")

    for user in users.values():
        for tier in tiers.values():
            try:
                call("POST", f"/favorite/{tier['project']}", token=user["accessToken"])
            except urllib.error.HTTPError as e:
                if e.code != 409:
                    raise

    save({"complete": True, "users": users, "tiers": {str(tier): t for tier, t in tiers.items()},
          "requirements": {str(tier): r for tier, r in requirements.items()}, "secondCommittee": team_id})
    print("seeded the governance demo: " + ", ".join(f"Tier {tier} ({t['project']})" for tier, t in tiers.items())
          + "; " + ", ".join(f"{name} ({u['userName']})" for name, u in users.items())
          + " in local/.state/demo.json")


if __name__ == "__main__":
    try:
        main()
    except urllib.error.HTTPError as e:
        sys.exit(f"{e.code} {e.url}: {e.read()[:300].decode(errors='replace')}")
