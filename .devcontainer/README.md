# Synapse Repository Services devcontainer

A JDK 21 + Maven workspace container and a local MySQL 8.4 sidecar that replaces the manual JDK/Maven/MySQL/`settings.xml`/AWS-config steps of the Confluence "Developer Bootstrap" page.

## Choose a configuration

This folder holds two configurations, and your editor asks which one to open.

| Configuration | What it is for | What it needs |
|---|---|---|
| **Synapse Repository Services** (`devcontainer.json`) | Building and testing against your own AWS dev stack | Membership of `synapse-developers`, a dev stack, `aws sso login` |
| **Synapse: local-synapse-stack (no AWS)** (`local-synapse-stack/devcontainer.json`) | Running the whole stack inside the container with `./local/synapse`, for a developer or an agent | Docker with 16 GB of memory; no AWS account |

Everything from "Prerequisites" to "Troubleshooting" is about the first; [The local-synapse-stack configuration](#the-local-synapse-stack-configuration) is about the second.

## Prerequisites

- Docker (Docker Desktop, Rancher Desktop, or Engine with Compose v2) with at least 4 CPUs and 16 GB of memory allocated.
- One of: VS Code with the Dev Containers extension, IntelliJ IDEA with Dev Containers support, or GitHub Codespaces.
- Eclipse is not supported; use the Confluence Developer Bootstrap page instead.
- Windows: clone inside WSL2, or use "Clone Repository in Container Volume", for filesystem performance.

## One-time setup

- Be a member of the `synapse-developers` GitHub team.
- Build your personal dev stack with the `build_synapse_dev_stack.yml` [workflow](https://github.com/Sage-Bionetworks/synapse-ops-dev/actions/workflows/build_synapse_dev_stack.yml) in synapse-ops-dev. The instance name you choose (at most 7 characters) is your `DEVELOPER_NAME`.

## First start

```
cp .devcontainer/.env.example .devcontainer/.env
# edit .devcontainer/.env and set DEVELOPER_NAME
```

Then "Reopen in Container". The `postCreateCommand` (`setup.sh`) creates your databases, writes `~/.m2/settings.xml` and, if absent, `~/.aws/config`.

Codespaces: add a user secret `DEVELOPER_NAME` for this repository instead. If postCreate still reports it unset, create `.devcontainer/.env` in the codespace and re-run `bash .devcontainer/setup.sh`.

## AWS

```
aws sso login --use-device-code
```

The token cache lives in the shared `synapse-aws-config` volume, so one login covers every worktree/clone.

## Build and test

```
mvn clean install -DskipTests
mvn test -pl <module>
```

Most Spring-autowired tests need your AWS dev stack and a valid SSO session.

## Run the services

```
cd integration-test && mvn cargo:run
```

Then open `http://localhost:8080/services-repository-develop-SNAPSHOT/repo/v1/version`.

## Optional settings

Copy `settings.properties.example` to `settings.properties` (gitignored) to add or override `settings.xml` properties, for example Google Cloud credentials. Re-run `bash .devcontainer/setup.sh` afterwards.

## Reset databases

```
bash .devcontainer/setup.sh --reset-db
```

Many tests assume a clean database.

## MySQL

MySQL is pinned to the production version (`Constants.RDS_ENGINE_VERSION` in Synapse-Stack-Builder) with the production parameter-group flags. When bumping, update `image:` in `docker-compose.yml`. Downgrades require deleting the `mysql-data` volume.

## Codespaces

No prebuilds are configured. If the team adopts Codespaces, consider prebuilds on `develop` (needs org admin; costs Actions minutes and storage).

## Git and worktrees

Git is not usable inside the container for `git worktree` checkouts: their `.git` file points at a host path that is not mounted. Commit from the host. Normal clones work inside the container, except pre-commit hooks, which are not installed in the image; commit from the host if you use `pre-commit install`.

## Changing DEVELOPER_NAME

Edit `.env`, re-run `bash .devcontainer/setup.sh`, then `mvn clean install -DskipTests` (`stack.properties` is filtered at build time).

## Troubleshooting

- postCreate failed: read the message, fix `.env`, re-run `bash .devcontainer/setup.sh`.
- Build fails connecting to the database: on the host run `docker compose -f .devcontainer/docker-compose.yml ps` (the container has no Docker CLI) and check that `mysql8` is healthy.

## The local-synapse-stack configuration

The same workspace image, plus:

- a Docker engine of its own, on which `./local/synapse` runs the whole stack: MySQL, LocalStack, the repo, auth and file services and every worker (`local/README.md`);
- Node 22 with pnpm, Python 3.11 with synapseclient and boto3, the GitHub CLI, Claude Code, and the libraries Playwright's Chromium needs.

It holds no credentials: no AWS configuration and no Synapse token.
Synapse's production hosts (`repo-prod.prod.sagebase.org`, `www.synapse.org`) resolve to `0.0.0.0`, so a client left on its default endpoints fails at once instead of reaching synapse.org.
The stack's own users and their tokens are in `local/.state/` once `./local/synapse up` has seeded them.

The folder that holds this checkout is mounted at its own path, so git worktrees work, and a SynapseWebClient or synapse-web-monorepo checkout next to this one can serve `SYNAPSE_LOCAL_WEB` or `SYNAPSE_LOCAL_MONOREPO`.

### First start

"Reopen in Container" and pick **Synapse: local-synapse-stack (no AWS)**.
The container's Docker engine starts with it, and then:

```
./local/synapse up        # about 15 minutes the first time
./local/synapse verify
```

The editor forwards the stack's ports to your machine: 8080 (the REST API) and 4566 (LocalStack), and 8888, 3000 and 3010 with the web client and sign-in layers.

Without an editor, the Dev Containers CLI does the same:

```
npx @devcontainers/cli up --workspace-folder . --config .devcontainer/local-synapse-stack/devcontainer.json
npx @devcontainers/cli exec --workspace-folder . --config .devcontainer/local-synapse-stack/devcontainer.json ./local/synapse up
```

### Notes

- The container runs privileged, which its Docker engine needs.
- The engine's images and the stack's data live in the `synapse-local-docker` volume, so they outlast a rebuild of the container; `./local/synapse down` empties the stack.
- The `devcontainer` workflow brings this configuration up and runs `./local/synapse up` and `verify` inside it.

