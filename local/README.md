# Local Synapse stack

`./local/synapse up` builds this checkout and runs it as a complete Synapse backend on your machine: the repo, auth and file services and every worker, including the timer workers.
MySQL runs in a container, and LocalStack stands in for AWS, so the stack needs no AWS account and calls none.
It is for trying a branch end to end before it reaches a real stack: from the REST API, a client, a web app or an executor.

## What you need

- Docker, with at least 6 GB of memory for it.
- About 6 GB of free disk for the images, the build and its Maven cache.
- Ports 8080 and 4566 free on 127.0.0.1.

No Java, Maven or AWS credentials are needed on the host.
If `~/.m2/repository` exists, the build reads it, read-only, so it downloads only what that cache lacks.

## Commands

| Command | What it does |
|---|---|
| `./local/synapse up` | Builds the checkout, starts the stack, and seeds a test user. The first run takes about 15 minutes |
| `./local/synapse up --no-build` | Starts the stack from the last build |
| `./local/synapse restart` | Rebuilds the checkout and restarts the backend. The stack's data is kept |
| `./local/synapse verify` | Proves the stack works: a file up and down through S3, a table through the workers, and no call to real AWS |
| `./local/synapse it -Dit.test=ITSomeTest` | Runs the backend's integration tests against the running stack, in its network, so a test's own executor on `localhost` is reachable. Without `-Dit.test` it runs them all; tests of features that are off fail |
| `./local/synapse status` | What is running, and the addresses |
| `./local/synapse logs` | Follows the backend's log |
| `./local/synapse down` | Stops the stack and deletes its data. The build and the Maven cache in `local/.m2` are kept |

To run another branch, check it out and run `./local/synapse restart`, or `down` then `up` for an empty stack.

## The synapse.org web client

Name a [SynapseWebClient](https://github.com/Sage-Bionetworks/SynapseWebClient) checkout to build it too and serve it on `http://localhost:8888`:

```bash
SYNAPSE_LOCAL_WEB=../SynapseWebClient ./local/synapse up
```

The web client is built in a container (about 15 minutes the first time, 4 after that), so the build writes only its usual `target/`, `node/`, `node_modules/` and `.pnpm-store/` into that checkout.
It runs in the backend's network, so its server-side calls to `localhost:8080` reach the backend, and its page may call the local API and LocalStack through `org.sagebionetworks.web.client.connect.src`.
Set `SYNAPSE_LOCAL_WEB` for every later command of the same stack, such as `restart` or `status`.

To sign in, either run synapse-web-monorepo's sign-in app against the stack, which the web client sends a `localhost` user to:

```bash
pnpm exec nx run SageAccountWeb:start --mode localhost      # in a synapse-web-monorepo checkout: http://localhost:3000
```

and sign in with the test user's name and password from `local/.state/user.json`, or set the cookie `org.sagebionetworks.security.user.login.token` on `localhost:8888` to its access token.

## What runs where

| Piece | Where |
|---|---|
| REST API | `http://localhost:8080/services-repository-develop-SNAPSHOT/{repo,auth,file}/v1` |
| Admin | HTTP basic `admin:admin` on `GET /repo/v1/admin/user/1/token`, which returns an access token |
| Test user | `local/.state/user.json`: the user `local-user`, certified, with its password and a fresh access token |
| Python client | `SYNAPSE_CONFIG_FILE=local/.state/synapseConfig` points synapseclient at the stack, as the test user |
| LocalStack | `http://localhost.localstack.cloud:4566` (public DNS resolves the name to 127.0.0.1) |
| Web client, with `SYNAPSE_LOCAL_WEB` | `http://localhost:8888` |

The context path `/services-repository-develop-SNAPSHOT` is part of the stack's own address: the stack builds its endpoints and its OAuth issuer from it.

The stack is `dev`, instance `local`.
Its queues and topics are `dev-local-*`, and its buckets are the dev stack's names, such as `devdata.sagebase.org`, in LocalStack.

## How each integration point is set

Each AWS service or outside system the backend uses is either emulated by LocalStack or turned off by a stack property in `local/settings.xml`.

| Integration point | In the local stack | How |
|---|---|---|
| S3, SQS, SNS, Firehose, KMS, STS, SES, CloudWatch | LocalStack | `AWS_ENDPOINT_URL` in `local/compose.yml`, which the SDK v2 clients and `AwsClientFactory`'s v1 clients follow |
| Buckets, topics, queues and Firehose streams | Created on every LocalStack start | `local/localstack-provision.py`, from Synapse-Stack-Builder's own lists (`STACK_BUILDER_DIR` or `STACK_BUILDER_REF`) |
| Access records and snapshots | Files in LocalStack's `dev.log.sagebase.org`, under each stream's name | The Firehose streams above |
| MySQL, main and tables databases | A MySQL 8.4 container | `org.sagebionetworks.repository.database.*` and `table.cluster.*` |
| OpenSearch (search, search indexes, semantic search) | Off | `org.sagebionetworks.opensearch.enabled=false` |
| Bedrock agents and AgentCore (the AI assistant, code interpreter) | Off | `org.sagebionetworks.bedrock.enabled=false` |
| Grid real-time sessions (API Gateway websockets) | Off | `org.sagebionetworks.grid.websocket.enabled=false` |
| Per-user request throttles | Off | `org.sagebionetworks.request.throttle.enabled=false` |
| Google Cloud storage, DataCite DOIs, DocuSign | Off | Their existing `*.enabled` properties |
| Athena and Glue (the monthly statistics) | Not emulated: the statistics workers log a failure each cycle and carry on | None needed |
| Notification markdown | A local copy of Synapse's markdown service | `org.sagebionetworks.markdown.service.endpoint.template` |
| The "am I production?" check that gates notifications | This stack's own `/version` | `org.sagebionetworks.repositoryservice.endpoint.prod` |
| Downloads through CloudFront | Off, so downloads are presigned LocalStack URLs | The `DATA_DOWNLOAD_THROUGH_CLOUDFRONT` feature, turned off by `local/seed.py` |
| `//` in request paths | Merged by an nginx front door, as production's proxy does | `local/nginx.conf` |

Every property defaults to what a real stack uses, so none of this changes a stack that does not set it.
A feature that is off fails when it is called, and the rest of the stack works without it.

LocalStack's state is in memory.
After a Docker restart, run `./local/synapse down` and then `up`, so that the database and S3 start empty together.

## Troubleshooting

| Symptom | Cause and fix |
|---|---|
| `up` says a port is in use | Another program, or another Synapse, holds 8080 or 4566. Stop it |
| The backend stops during start | `./local/synapse logs`, and look for the first `Caused by:` |
| `verify` says the backend called real AWS | A client ignored `AWS_ENDPOINT_URL`. The fake key means nothing happened there; the log lines name the client |
| A request gets 401 after a restart | Restarting the backend signs everyone out. Run `./local/synapse seed` for a fresh token |
