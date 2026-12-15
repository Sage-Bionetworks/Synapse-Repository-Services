# Local Synapse stack

`./local/synapse up` builds this checkout and runs it as a complete Synapse backend on your machine: the repo, auth and file services and every worker, including the timer workers.
It also builds and serves the frontends that use it: the synapse.org web client, the sign-in app and Synapse's OAuth consent page (see "The frontends").
MySQL runs in a container, and LocalStack stands in for AWS, so the stack needs and calls no AWS account.
The few outside systems it still reaches, all public and read-only, are listed under "How each integration point is set".
It is for trying a branch end to end before it reaches a real stack, from the REST API, the Python or Java client, or the integration tests.

## Getting started

With Docker running, with 10 GB of memory and about 20 GB of free disk (see "What you need"), from this checkout:

```bash
./local/synapse plan      # checks this machine and says what up will do, changing nothing
./local/synapse up        # about 40 minutes the first time
./local/synapse verify
```

Then:

- Open the web client at `http://localhost:8888` in Chrome, Edge or Safari, and sign in with a test user's name and password from `local/.state/users.json` (see "Test users").
- Call the REST API as `local-user`, with the access token in `local/.state/user.json`, or from Python with `synapseclient.Synapse(configPath="local/.state/synapseConfig")`:
  ```bash
  TOKEN=$(python3 -c 'import json; print(json.load(open("local/.state/user.json"))["accessToken"])')
  curl -H "Authorization: Bearer $TOKEN" http://localhost:8080/services-repository-develop-SNAPSHOT/repo/v1/userProfile
  ```
- After a code change, run `./local/synapse restart`, or `restart backend` to rebuild only the backend; to start over with an empty stack, `./local/synapse down`, then `up`.
- For access tiers, access requirements and committee queues to try, run `./local/synapse seed --demo` ("The governance demo").
- To set breakpoints in the backend from your IDE, set `SYNAPSE_LOCAL_DEBUG=1` and attach to `127.0.0.1:8989` ("Debugging from your IDE").

The other repositories:

- The web client comes from [SynapseWebClient](https://github.com/Sage-Bionetworks/SynapseWebClient), and the sign-in app and the consent page from [synapse-web-monorepo](https://github.com/Sage-Bionetworks/synapse-web-monorepo). `up` builds each from a checkout beside this one (`../SynapseWebClient`, `../synapse-web-monorepo`) when there is one, and otherwise fetches its own copy into `local/.checkouts/`. To work on a frontend, clone its repo beside this checkout ("The frontends").
- The buckets, topics and queues come from [Synapse-Stack-Builder](https://github.com/Sage-Bionetworks/Synapse-Stack-Builder), read from GitHub unless `STACK_BUILDER_DIR` names a checkout.

The stack's configuration:

- `local/.env`, your environment file: `cp local/.env.example local/.env`, then set what you need there. `local/.env.example` lists every setting of `./local/synapse` with its default; git ignores `local/.env`, and a variable set in your shell overrides it ("Settings").
- `local/settings.xml`: every stack property the local stack sets, from the local databases and fake credentials to the integration switches below. Edit it and run `./local/synapse restart`.
- `local/.state/`: what `up` generates, such as the test users and the admin secret.

Switches:

| Switch | Set in | What it does |
|---|---|---|
| `SYNAPSE_LOCAL_WEB`, `SYNAPSE_LOCAL_MONOREPO` | `local/.env` or your shell | The path of your own checkout of that frontend, or `none` to leave it out (the backend alone needs 8 GB). The stack keeps the choice until `down` |
| `STACK_BUILDER_DIR`, `STACK_BUILDER_REF` | `local/.env` or your shell | A Synapse-Stack-Builder checkout, or the GitHub ref to read (`develop`), for the buckets, topics and queues |
| `SYNAPSE_LOCAL_HOST_M2` | `local/.env` or your shell | The Maven cache the build reads and never writes (`~/.m2/repository`) |
| `SYNAPSE_LOCAL_REACT_CLIENT` | `local/.env` or your shell | `1` builds the web client with synapse-react-client from your synapse-web-monorepo checkout, in place of its release ("Your synapse-react-client in the web client") |
| `SYNAPSE_LOCAL_DEBUG` | `local/.env` or your shell | `1` lets a debugger attach to the backend on `127.0.0.1:8989`, and to `it --debug`'s tests on `127.0.0.1:5005` ("Debugging from your IDE"); it takes effect on `up` |
| `SYNAPSE_LOCAL_OTEL` | `local/.env` or your shell | `1` sends the backend's traces, metrics and logs to Grafana on `127.0.0.1:3020`, with its MCP server on `127.0.0.1:3021` ("Traces, metrics and logs"); it takes effect on `up` |
| `org.sagebionetworks.opensearch.enabled`, `.bedrock.enabled`, `.grid.websocket.enabled` | `local/settings.xml` | `false`: LocalStack has no OpenSearch, Bedrock or API Gateway websockets, so search, the AI agents and grid real-time sessions are off ("How each integration point is set") |
| `org.sagebionetworks.request.throttle.enabled` | `local/settings.xml` | `false`, so one developer's bursts are not throttled; `true` turns the per-user throttles on |

## What you need

- Linux or macOS. On Windows, run it inside WSL2, from a checkout in WSL2's own file system.
- Docker with Compose v2 (`docker compose`), and at least 10 GB of memory for Docker, or 8 GB with `SYNAPSE_LOCAL_WEB=none`, since a rebuild runs beside the running stack; 1 GB more with `SYNAPSE_LOCAL_OTEL=1`. Docker Desktop sets it under Settings, Resources.
- About 20 GB of free disk: about 10 GB for the backend's images, build and Maven cache, and about 10 GB for the frontends' checkouts and builds. `up` checks for it before a first build, and for 5 GB before a later one.
- Ports 8080 and 4566 free on 127.0.0.1, and 8888 for the web client, 3000 and 3010 for the sign-in app and the consent page, 3020 and 3021 for Grafana with `SYNAPSE_LOCAL_OTEL=1`.
- Internet access to Docker Hub, Maven Central and GitHub.

No Java, Maven or AWS credentials are needed on the host.
If `~/.m2/repository` exists, the build reads it, read-only, so it downloads only what that cache lacks.

## Commands

| Command | What it does |
|---|---|
| `./local/synapse plan` | Changes nothing: lists everything `up` would stop on (Docker's memory, the disk, ports in use, a frontend checkout without the change it needs), then what `up` will build (and which frontend builds it keeps), download and start, how long it takes, and how to remove it all. It exits non-zero while anything needs fixing |
| `./local/synapse up` | Builds the checkout and the frontends, starts the stack, and seeds the test users. The first run takes about 40 minutes. A frontend whose checkout has not changed since `up` last built it (its commit, uncommitted changes and new files) is not built again. On a running stack it rebuilds and restarts the backend, keeping the data, and creates any bucket, topic, queue or stream that Synapse-Stack-Builder has named since the stack started |
| `./local/synapse up --no-build` | Starts the stack from the last build |
| `./local/synapse restart` | Rebuilds the checkout and the frontends, changed or not, and restarts the backend. The stack's data is kept |
| `./local/synapse restart backend` | Rebuilds and restarts only what you name: `backend`, `web` (the web client) or `monorepo` (the sign-in app and the consent page), or several |
| `./local/synapse verify` | Proves the stack works: each test user signs in with its password, a CSV file goes up and down through S3 and the workers make its preview, a table goes through the workers, the local markdown service answers, every queue has its dead-letter queue, and no call reached real AWS or a Sage service. With the governance demo seeded, it checks the demo too |
| `./local/synapse it -Dit.test=ITSomeTest` | Runs the backend's integration tests against the running stack, in its network, so a server a test starts on `localhost` is reachable. Without `-Dit.test` it runs them all, and skips the tests of a feature that is off. `it --debug` waits for a debugger first ("Debugging from your IDE") |
| `./local/synapse seed` | Seeds the test users again, with fresh access tokens |
| `./local/synapse seed --demo` | Seeds them, and adds the governance demo ("The governance demo") |
| `./local/synapse status` | What is running, and the addresses |
| `./local/synapse logs` | Follows the backend's log |
| `./local/synapse down` | Stops the stack and deletes its data. The build and the Maven cache in `local/.m2` are kept |

Each progress line starts with the time since the command started.
When Docker has 16 GB of memory or more, `up` and `restart` build the backend, the web client and the monorepo at once, which saves several minutes, and keep each one's output in `local/.state/build-<part>.log`, which they show the end of if it fails.
With less, they build one after another.

To run another branch, check it out and run `./local/synapse restart`, or `down` then `up` for an empty stack.
A branch that changes a table's columns needs `down` and `up`, since the stack creates a missing table but never alters one.

## Settings

Every setting of `./local/synapse` is in [`local/.env.example`](.env.example), with its default and what it does.
Copy it to `local/.env`, which git ignores, and set what you need there:

```bash
cp local/.env.example local/.env
```

A variable set in your shell, such as `SYNAPSE_LOCAL_WEB=none ./local/synapse up`, overrides the file.
In the file, relative paths are relative to `local/`, and a leading `~/` is your home directory.

## The frontends

`up` builds each frontend from a checkout of its repo, and takes the first of these:

1. The checkout its variable names, in your shell or in `local/.env`: `SYNAPSE_LOCAL_WEB` for [SynapseWebClient](https://github.com/Sage-Bionetworks/SynapseWebClient), `SYNAPSE_LOCAL_MONOREPO` for [synapse-web-monorepo](https://github.com/Sage-Bionetworks/synapse-web-monorepo). The value `none` leaves that frontend out.
2. A checkout of the repo beside this one: `../SynapseWebClient` or `../synapse-web-monorepo`. `up` warns that it builds it, and names its branch.
3. Its own copy, which `up` fetches into `local/.checkouts/` at the change the frontend needs to serve a local stack, and warns that it does: SynapseWebClient's `refs/pull/6125/head` and synapse-web-monorepo's `refs/pull/3599/head`.

```bash
./local/synapse up                                                    # beside-this-one checkouts, or up's own copies
SYNAPSE_LOCAL_WEB=~/src/SynapseWebClient ./local/synapse up           # your checkout of the web client
SYNAPSE_LOCAL_WEB=none SYNAPSE_LOCAL_MONOREPO=none ./local/synapse up  # the backend alone
```

A checkout that lacks the change, such as one on `develop` before it merges, stops `up` with the commands that get it.
The stack keeps the checkouts it took until `down`, so later commands, and a later `up`, need no variable.
`up` updates its own copy only after a `down`, and only if the copy's files have no changes, so build your own frontend changes in your own checkout.
The copies stay in `local/.checkouts/` after `down`.

## The synapse.org web client

`up` serves the web client on `http://localhost:8888`.
Its checkout needs the `org.sagebionetworks.web.client.connect.src` property, without which the web client's policy blocks the plain-http local API and `verify` fails.

The web client is built in a container (about 15 minutes the first time, 4 after that), so the build writes only its usual `target/`, `node/` and `node_modules/` into that checkout, and keeps pnpm's store in `local/.cache`.
It leaves out GWT's compile report (`-Dgwt.compiler.compileReport=false`), several hundred MB that nothing here reads.
The build compiles one browser permutation, so open it in Chrome, Edge or Safari; Firefox cannot load it.
It runs in the backend's network, so its server-side calls to `localhost:8080` reach the backend, and its page may call the local API and LocalStack through `org.sagebionetworks.web.client.connect.src`.
Later commands, such as `restart` or `verify`, keep the web client until `down`.

To sign in, use the sign-in app (below), which the web client sends a user to. With `SYNAPSE_LOCAL_MONOREPO=none`, set the cookie `org.sagebionetworks.security.user.login.token` on `localhost:8888` to a test user's access token instead.

### Your synapse-react-client in the web client

Most of the web client's newer pages come from synapse-react-client, which is in synapse-web-monorepo (`packages/synapse-react-client`), and the web client otherwise builds with the release that its `package.json` names.
With `SYNAPSE_LOCAL_REACT_CLIENT=1`, `up` and `restart` build the monorepo first, which builds your synapse-react-client too, and then build the web client with that build laid over the release's files in its `node_modules/`:

```bash
SYNAPSE_LOCAL_REACT_CLIENT=1 ./local/synapse restart monorepo web
```

`restart web` alone takes the monorepo's last build of it.
A build without the setting installs the release's packages again.
The web client imports your build as it does the release, so a synapse-react-client that needs a package the release does not have fails the web client's build with that package's name; add the package to the web client's `package.json`.

## Sign-in and the OAuth consent page

`up` builds synapse-web-monorepo's sign-in app and Synapse's OAuth consent page in their `localhost` mode, and serves them:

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

## What runs where

| Piece | Where |
|---|---|
| REST API | `http://localhost:8080/services-repository-develop-SNAPSHOT/{repo,auth,file}/v1` |
| Admin | HTTP basic `admin:<secret>` on `GET /repo/v1/admin/user/1/token`, which returns an access token. The secret is in `local/.state/admin-secret`, made for each stack, since any web page open in a browser could use a well-known one; the docker-registry and CloudMailIn listeners take it too |
| Test users | `local/.state/users.json`, and `local/.state/user.json` for `local-user`; see below |
| Python client | `synapseclient.Synapse(configPath="local/.state/synapseConfig")`, then `login()`, or `synapse --configPath local/.state/synapseConfig ...`, is the test user on the stack. Without `configPath`, synapseclient reads `~/.synapseConfig`, which points at synapse.org |
| LocalStack | `http://localhost.localstack.cloud:4566` (public DNS resolves the name to 127.0.0.1) |
| Web client | `http://localhost:8888` |
| Sign-in app and OAuth consent page | `http://127.0.0.1:3000` and `http://127.0.0.1:3010` |
| Grafana, with `SYNAPSE_LOCAL_OTEL=1` | `http://127.0.0.1:3020`, and its MCP server on `http://127.0.0.1:3021/mcp` ("Traces, metrics and logs") |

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

## The governance demo

`./local/synapse seed --demo` adds fake data with each kind of access control, and data access requests in each state, for trying governance features in the web client or through the API:

| Project | Who may download its files and query its `clinical` table |
|---|---|
| Tier 1 - Open Data | Anyone, signed in or not (`OPEN_DATA`) |
| Tier 2 - Registered Users | Any signed-in user |
| Tier 3 - Click-through Terms | A certified user who accepts its terms (a `SelfSignAccessRequirement`) |
| Tier 4 - Controlled Access | A user the ACT approves (a `ManagedACTAccessRequirement`); its data has DUO codes |
| Tier 5 - Second Committee | A user the Second Committee team approves, through the requirement's own ACL, in the ACT's place |

Each project has a wiki and a `data` folder of two CSV files, owned by `steward`.
The demo's users, with their names, IDs and passwords, are in `local/.state/demo.json`; `act` (above) reviews Tier 4's requests:

| User | State |
|---|---|
| `researcher` | Accepted Tier 3's terms; approved for Tier 4 by the ACT and for Tier 5 by the Second Committee |
| `newuser` | Not certified, so it cannot accept Tier 3's terms |
| `dana` | Requests for Tier 4 and Tier 5 submitted, in each committee's queue |
| `eve`, `frank`, `grace` | Tier 4 requests rejected, cancelled, and begun but never submitted |
| `reviewer2` | Validated, and in the Second Committee, which reviews Tier 5's requests |

Each tier project is in each demo user's favorites, since search is off.
`seed --demo` keeps a finished demo, and makes one that stopped partway again; `down` deletes it with the rest of the data.
`verify` then also checks who may download and query each tier, each committee's queue, and that the notifications the requests send are in LocalStack's S3 (`devdata.sagebase.org`, one `<recipient>.json` each), each to a test user.

## Debugging from your IDE

With `SYNAPSE_LOCAL_DEBUG=1` in `local/.env`, the next `up` starts the backend's JVM, the Tomcat that serves the repo and workers WARs, with a debugger's agent on `127.0.0.1:8989`.
Attach your IDE to it, with this checkout open, and set breakpoints in its code:

- IntelliJ IDEA: Run, Edit Configurations, add Remote JVM Debug, host `localhost`, port `8989`.
- VS Code, with the Java debugger (the devcontainer has it): a launch configuration of `"type": "java", "request": "attach", "hostName": "localhost", "port": 8989`.

The JVM runs the code that `up` or `restart backend` built, so a breakpoint holds where your sources match that build.
Your IDE can reload a method body that you change in it (IntelliJ's Run, Debugging Actions, Reload Changed Classes); any other change takes `restart backend`.
`./local/synapse it --debug -Dit.test=ITSomeTest` starts the integration tests' JVM waiting for a debugger on `127.0.0.1:5005`, and runs the tests once one attaches.

The JVMs run in the stack's containers, with its fake credentials, rather than in your IDE, whose JVM would read your own `~/.m2/settings.xml` and `~/.aws`.
The ports are on `127.0.0.1` only, and only with the setting, since anything that reaches a debugger's port can run code in its JVM.
Outside the local stack, `mvn cargo:run -Dorg.sagebionetworks.integration.jvmargs=-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=8989` in `integration-test` does the same for a Tomcat on your machine.

## Traces, metrics and logs

With `SYNAPSE_LOCAL_OTEL=1` in `local/.env`, the next `up` loads the OpenTelemetry Java agent into the backend's JVM, which sends the traces, metrics and logs of both WARs to Grafana's all-in-one OpenTelemetry backend (otel-lgtm) in the stack.
`up` downloads the agent once into `local/.cache/otel`, checked against a pinned SHA-256, and Docker needs about 1 GB more memory.
`verify` then checks that its own requests reach Grafana as traces, without the backend's command line, that Grafana opens on the Synapse backend dashboard, and that the MCP server answers.

- Grafana, on `http://127.0.0.1:3020`, opens on the Synapse backend dashboard: requests per second, server errors, and p95 and p99 latency, overall and by route; the slowest MySQL statements and the connections in use by pool; requests slower than 500 ms, and warnings and errors.
  A trace's logs sit under its spans, and Explore queries traces (Tempo), metrics (Prometheus) and logs (Loki).
- Grafana's MCP server, read-only, lets a coding agent do the same, for example to check a change's latency or errors while it works: `claude mcp add --transport http grafana http://127.0.0.1:3021/mcp`.

The spans leave out the backend's command line, which carries the stack's settings as `-D` arguments, the values of query parameters that carry a secret, such as OAuth's `code` and `refresh_token`, and everything outside a request: only a request starts a trace, so the workers' scheduled SQL and queue calls, hundreds a second, are left out.
Grafana has no sign-in and gives anyone who reaches it the Admin role, so any program on this machine can read and change it.
Its ports are on `127.0.0.1` only, it and the MCP server have a network of their own that only the backend joins, and the MCP server answers only requests addressed to `127.0.0.1:3021` or `localhost:3021`.
The telemetry stays in the otel-lgtm container until `down`, or until an `up` without the setting, which removes Grafana's containers.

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
| The OAuth consent page, which the OIDC discovery document names | `http://127.0.0.1:3010/`, synapse-web-monorepo's synapse-oauth-signin, served unless `SYNAPSE_LOCAL_MONOREPO=none` | `org.sagebionetworks.oauth.authorization.endpoint` |
| The latest Terms of Service version | Read from GitHub (`Sage-Bionetworks/Sage-Governance-Documents`) | None |
| Sign-in through Google, ORCID and the other identity providers | Their public discovery documents are read, but sign-in through them is not set up | None |
| The lists of buckets, topics and queues | Read from GitHub's Synapse-Stack-Builder by every `up`, unless `STACK_BUILDER_DIR` names a checkout | `STACK_BUILDER_REF` |
| Downloads through CloudFront | Off, so downloads are presigned LocalStack URLs | The `DATA_DOWNLOAD_THROUGH_CLOUDFRONT` feature, turned off by `local/seed.py` |
| `//` in request paths | Merged by an nginx front door, as production's proxy does | `local/nginx.conf` |

Every property defaults to what a real stack uses, so none of this changes a stack that does not set it.
A feature that is off fails when it is called, and the rest of the stack works without it.

LocalStack's state is in memory, so a LocalStack that stops, as on a Docker restart, or that compose recreates for a change to its configuration, comes back empty under a database that still names its files.
`up` then stops, and says to run `./local/synapse down` and then `up`, so that the database and S3 start empty together.

## Troubleshooting

| Symptom | Cause and fix |
|---|---|
| `up` says a port is in use | It names the port and the container or process that holds it. Stop that, and run `up` again |
| `up` says LocalStack is unhealthy | Provisioning failed: `docker compose -f local/compose.yml logs localstack` names the error |
| `up` says LocalStack stopped, or was recreated, and lost the stack's files | LocalStack keeps its state in memory, and the database outlived it: `./local/synapse down`, then `up` |
| `up` says a directory has too little free disk | Free space there, or in Docker's data root, which `docker system df` shows the use of |
| A build fails while others run at once | The end of its log is above, and all of it is in `local/.state/build-<part>.log` |
| The web client's build cannot resolve a package, with `SYNAPSE_LOCAL_REACT_CLIENT=1` | Your synapse-react-client needs a package its release does not: add it to the web client's `package.json` |
| The backend stops during start | `./local/synapse logs`, and look for the first `Caused by:` |
| `verify` says the backend called real AWS | A client ignored `AWS_ENDPOINT_URL`. The fake key means nothing happened there; the log lines name the client |
| `verify` says the backend called a Sage service | A URL in `local/settings.xml` no longer covers what the backend calls; the log lines name it |
| A request gets 401 after a restart | Restarting the backend signs everyone out. Run `./local/synapse seed` for a fresh token |
| The backend fails with `Unknown column` or another SQL error after you switch branches | The branch changes a table the stack already has: `./local/synapse down`, then `up` |
| A download from a browser or the host cannot resolve `localhost.localstack.cloud` | Your DNS drops answers of 127.0.0.1, as some routers and VPNs do: add `127.0.0.1 localhost.localstack.cloud` to `/etc/hosts` |
