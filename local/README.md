# Local Synapse stack

`./local/synapse up` builds this checkout and runs it as a complete Synapse backend on your machine: the repo, auth and file services and every worker, including the timer workers.
MySQL runs in a container, and LocalStack stands in for AWS, so the stack needs and calls no AWS account.
The few outside systems it still reaches, all public and read-only, are listed under "How each integration point is set".
It is for trying a branch end to end before it reaches a real stack, from the REST API, the Python or Java client, or the integration tests.

## What you need

- Linux or macOS. On Windows, run it inside WSL2, from a checkout in WSL2's own file system.
- Docker with Compose v2 (`docker compose`), and at least 8 GB of memory for Docker, or 10 GB with the web client, since a rebuild runs beside the running stack. Docker Desktop sets it under Settings, Resources.
- About 10 GB of free disk for the images, the build and its Maven cache.
- Ports 8080 and 4566 free on 127.0.0.1, and 8888 for the web client, 3000 and 3010 for the sign-in apps.
- Internet access to Docker Hub, Maven Central and GitHub.

No Java, Maven or AWS credentials are needed on the host.
If `~/.m2/repository` exists, the build reads it, read-only, so it downloads only what that cache lacks.

## First run

```bash
./local/synapse up        # about 15 minutes the first time
./local/synapse verify
TOKEN=$(python3 -c 'import json; print(json.load(open("local/.state/user.json"))["accessToken"])')
curl -H "Authorization: Bearer $TOKEN" http://localhost:8080/services-repository-develop-SNAPSHOT/repo/v1/userProfile
```

## Commands

| Command | What it does |
|---|---|
| `./local/synapse up` | Builds the checkout, starts the stack, and seeds the test users. The first run takes about 15 minutes. On a running stack it rebuilds and restarts the backend, keeping the data |
| `./local/synapse up --no-build` | Starts the stack from the last build |
| `./local/synapse restart` | Rebuilds the checkout and restarts the backend. The stack's data is kept |
| `./local/synapse verify` | Proves the stack works: a file up and down through S3, a table through the workers, the local markdown service, every queue with its dead-letter queue, and no call to real AWS or a Sage service |
| `./local/synapse it -Dit.test=ITSomeTest` | Runs the backend's integration tests against the running stack, in its network, so a server a test starts on `localhost` is reachable. Without `-Dit.test` it runs them all, and skips the tests of a feature that is off |
| `./local/synapse seed` | Seeds the test users again, with fresh access tokens |
| `./local/synapse status` | What is running, and the addresses |
| `./local/synapse logs` | Follows the backend's log |
| `./local/synapse down` | Stops the stack and deletes its data. The build and the Maven cache in `local/.m2` are kept |

To run another branch, check it out and run `./local/synapse restart`, or `down` then `up` for an empty stack.
A branch that changes a table's columns needs `down` and `up`, since the stack creates a missing table but never alters one.

## The synapse.org web client

Name a [SynapseWebClient](https://github.com/Sage-Bionetworks/SynapseWebClient) checkout to build it too and serve it on `http://localhost:8888`.
The checkout must have the `org.sagebionetworks.web.client.connect.src` property, without which the web client's policy blocks the plain-http local API and `verify` fails.

```bash
SYNAPSE_LOCAL_WEB=../SynapseWebClient ./local/synapse up
```

The web client is built in a container (about 15 minutes the first time, 4 after that), so the build writes only its usual `target/`, `node/` and `node_modules/` into that checkout, and keeps pnpm's store in `local/.cache`.
The build compiles one browser permutation, so open it in Chrome, Edge or Safari; Firefox cannot load it.
It runs in the backend's network, so its server-side calls to `localhost:8080` reach the backend, and its page may call the local API and LocalStack through `org.sagebionetworks.web.client.connect.src`.
Later commands, such as `restart` or `verify`, keep the web client until `down`.

To sign in, either serve the sign-in app too (below), which the web client sends a user to, or set the cookie `org.sagebionetworks.security.user.login.token` on `localhost:8888` to a test user's access token.

## Sign-in and the OAuth consent page

Name a [synapse-web-monorepo](https://github.com/Sage-Bionetworks/synapse-web-monorepo) checkout to build its sign-in app and Synapse's OAuth consent page too, in their `localhost` mode, and serve them:

```bash
SYNAPSE_LOCAL_MONOREPO=../synapse-web-monorepo ./local/synapse up
```

| App | Address |
|---|---|
| SageAccountWeb, the sign-in app that the web client and the consent page send a user to | `http://127.0.0.1:3000` |
| synapse-oauth-signin, the consent page that "Sign in with Synapse" opens: the stack's OAuth authorization endpoint | `http://127.0.0.1:3010` |

Sign in with a test user's name and password from `local/.state/users.json`.
The apps keep the session in a cookie of their host name, which every port shares, so use one host name, `127.0.0.1` or `localhost`, for all of them.
The checkout needs both apps' `localhost` mode (each app's `.env.localhost`), which synapse-web-monorepo documents in "Running against a local Synapse backend" of `packages/synapse-react-client/README.md`.
The apps are built in a container with Node 22 and a Java runtime (about 10 minutes the first time), so the build writes only `node_modules/`, `.nx/` and each app's `build/` into that checkout, and keeps pnpm's store in `local/.cache`.
The checkout's `node_modules/` also has what its `apps/portals-e2e` needs, so a Playwright test there runs against the stack without another `pnpm install`.
Later commands keep them until `down`.

## Lambda functions on LocalStack

`SYNAPSE_LOCAL_LAMBDA=1 ./local/synapse up` lets LocalStack run Lambda functions, each in a container on the stack's Docker network; it is off by default.
LocalStack starts those containers with the host's Docker, so this mode mounts `/var/run/docker.sock` into LocalStack.
Anything that can reach 127.0.0.1:4566 can then start containers on this machine's Docker, so use the mode only on a machine no one else logs in to.

| From | To | Address |
|---|---|---|
| A function | The backend | `http://backend:8080/services-repository-develop-SNAPSHOT`, on the stack's Docker network |
| The backend | A function URL | `http://localhost:8082/lambda-url/{url-id}/`, the front door's route to LocalStack's `{url-id}.lambda-url.us-east-1.localhost.localstack.cloud` |
| The host | A function URL | `http://localhost:8080/lambda-url/{url-id}/` |

`verify` then deploys a throwaway function that calls the backend, and calls it at the backend's address of its function URL.
The mode is kept until `down`, and `up` refuses to change it on a running stack, since that would recreate LocalStack and lose its in-memory state.

## rapid-infra

Name a rapid-infra checkout to run its local mode with the stack:

```bash
SYNAPSE_LOCAL_LAMBDA=1 SYNAPSE_LOCAL_RAPID=../rapid-infra ./local/synapse up
```

`up` then runs that checkout's `tools/local_stack.py up` once the stack is seeded, `verify` runs its `verify`, and `down` runs its `down` before it stops the stack.
Each runs on the host, with `python3` from `PATH`, in the checkout, and with `SYNAPSE_LOCAL_STATE` naming this stack's `local/.state/users.json`.
What it deploys and what it needs are rapid-infra's to document, in its `docs/develop/local.md`.
Later commands keep the checkout until `down`.

## What runs where

| Piece | Where |
|---|---|
| REST API | `http://localhost:8080/services-repository-develop-SNAPSHOT/{repo,auth,file}/v1` |
| Admin | HTTP basic `admin:<secret>` on `GET /repo/v1/admin/user/1/token`, which returns an access token. The secret is in `local/.state/admin-secret`, made for each stack, since any web page open in a browser could use a well-known one; the docker-registry and CloudMailIn listeners take it too |
| Test users | `local/.state/users.json`, and `local/.state/user.json` for `local-user`; see below |
| Python client | `synapseclient.Synapse(configPath="local/.state/synapseConfig")`, then `login()`, or `synapse --configPath local/.state/synapseConfig ...`, is the test user on the stack. Without `configPath`, synapseclient reads `~/.synapseConfig`, which points at synapse.org |
| LocalStack | `http://localhost.localstack.cloud:4566` (public DNS resolves the name to 127.0.0.1) |
| Web client, with `SYNAPSE_LOCAL_WEB` | `http://localhost:8888` |
| Sign-in app and OAuth consent page, with `SYNAPSE_LOCAL_MONOREPO` | `http://127.0.0.1:3000` and `http://127.0.0.1:3010` |

The context path `/services-repository-develop-SNAPSHOT` is part of the stack's own address: the stack builds its endpoints and its OAuth issuer from it.

The stack is `dev`, instance `local`.
Its queues and topics are `dev-local-*`, and its buckets are the dev stack's names, such as `devdata.sagebase.org`, in LocalStack.

## Test users

`up` and `seed` write each user's name, ID, password and a fresh access token to `local/.state/users.json`, by role, as `{"<role>": {"userName", "userId", "accessToken", "password"}}`.
Other repositories' local modes read that file, so its shape stays as it is.

| Role | User | What it can do |
|---|---|---|
| `admin` | The bootstrap admin, user 1 | Everything; it has no password, only the admin secret above |
| `act` | `local-act` | Certified, validated, and a member of the Access and Compliance Team (ACT), so it does what the ACT does, such as reviewing access requests |
| `dataManager` | `local-data-manager` | Certified and validated, for the user who sets up a project and its curation |
| `contributor` | `local-contributor` | Certified and validated, for the user who submits data to it |
| (none) | `local-user` | Certified, in `local/.state/user.json`, with a synapseclient config in `local/.state/synapseConfig` |

Every password is made on the first `up` and kept until you delete `local/.state`.
All of them are fake and exist only in this stack.

## How each integration point is set

Each AWS service or outside system the backend uses is either emulated by LocalStack or turned off by a stack property in `local/settings.xml`.

| Integration point | In the local stack | How |
|---|---|---|
| S3, SQS, SNS, Firehose, KMS, STS, SES, CloudWatch | LocalStack | `AWS_ENDPOINT_URL` in `local/compose.yml`, which the SDK v2 clients and `AwsClientFactory`'s v1 clients follow, and `AWS_ENDPOINT_URL_S3` for the SDK v2's S3 requests, since LocalStack takes their virtual-hosted addressing only under `s3.localhost.localstack.cloud` |
| Buckets, topics, queues and Firehose streams | Created on every LocalStack start | `local/localstack-provision.py`, from Synapse-Stack-Builder's own lists (`STACK_BUILDER_DIR` or `STACK_BUILDER_REF`), and `dev.external.s3.test.sagebase.org`, which the integration tests use as a user's own bucket |
| Access records and snapshots | Files in LocalStack's `dev.log.sagebase.org`, under each stream's name | The Firehose streams above |
| MySQL, main and tables databases | A MySQL 8.4 container | `org.sagebionetworks.repository.database.*` and `table.cluster.*` |
| OpenSearch (search, search indexes, semantic search) | Off: the search index worker logs a failure for each entity and wiki change, and carries on | `org.sagebionetworks.opensearch.enabled=false` |
| Bedrock agents and AgentCore (the AI assistant, code interpreter) | Off | `org.sagebionetworks.bedrock.enabled=false` |
| Grid real-time sessions (API Gateway websockets) | Off | `org.sagebionetworks.grid.websocket.enabled=false` |
| Per-user request throttles | Off | `org.sagebionetworks.request.throttle.enabled=false` |
| Google Cloud storage, DataCite DOIs, DocuSign | Off | Their existing `*.enabled` properties |
| Athena and Glue (the monthly statistics) | Not emulated: the statistics workers log a failure each cycle and carry on | None needed |
| Notification markdown | A local copy of Synapse's markdown service | `org.sagebionetworks.markdown.service.endpoint.template` |
| The "am I production?" check that gates notifications | This stack's own `/version` | `org.sagebionetworks.repositoryservice.endpoint.prod` |
| The OAuth consent page, which the OIDC discovery document names | `http://127.0.0.1:3010/`, synapse-web-monorepo's synapse-oauth-signin, served with `SYNAPSE_LOCAL_MONOREPO` | `org.sagebionetworks.oauth.authorization.endpoint` |
| The latest Terms of Service version | Read from GitHub (`Sage-Bionetworks/Sage-Governance-Documents`) | None |
| Sign-in through Google, ORCID and the other identity providers | Their public discovery documents are read, but sign-in through them is not set up | None |
| The lists of buckets, topics and queues | Read from GitHub's Synapse-Stack-Builder by every `up`, unless `STACK_BUILDER_DIR` names a checkout | `STACK_BUILDER_REF` |
| Downloads through CloudFront | Off, so downloads are presigned LocalStack URLs | The `DATA_DOWNLOAD_THROUGH_CLOUDFRONT` feature, turned off by `local/seed.py` |
| `//` in request paths | Merged by an nginx front door, as production's proxy does | `local/nginx.conf` |

Every property defaults to what a real stack uses, so none of this changes a stack that does not set it.
A feature that is off fails when it is called, and the rest of the stack works without it.

LocalStack's state is in memory.
After a Docker restart, run `./local/synapse down` and then `up`, so that the database and S3 start empty together.

## Troubleshooting

| Symptom | Cause and fix |
|---|---|
| `up` says a port is in use | It names the port and the container or process that holds it. Stop that, and run `up` again |
| `up` says LocalStack is unhealthy | Provisioning failed: `docker compose -f local/compose.yml logs localstack` names the error |
| The backend stops during start | `./local/synapse logs`, and look for the first `Caused by:` |
| `verify` says the backend called real AWS | A client ignored `AWS_ENDPOINT_URL`. The fake key means nothing happened there; the log lines name the client |
| `verify` says the backend called a Sage service | A URL in `local/settings.xml` no longer covers what the backend calls; the log lines name it |
| A request gets 401 after a restart | Restarting the backend signs everyone out. Run `./local/synapse seed` for a fresh token |
| The backend fails with `Unknown column` or another SQL error after you switch branches | The branch changes a table the stack already has: `./local/synapse down`, then `up` |
| A download from a browser or the host cannot resolve `localhost.localstack.cloud` | Your DNS drops answers of 127.0.0.1, as some routers and VPNs do: add `127.0.0.1 localhost.localstack.cloud` to `/etc/hosts` |
