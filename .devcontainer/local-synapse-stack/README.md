# The local-synapse-stack devcontainer

**Synapse: local-synapse-stack (no AWS)** runs the whole stack inside the container with `./local/synapse` (`local/README.md`): MySQL, LocalStack, the repo, auth and file services and every worker, with no AWS account.
It is the workspace image of the other configuration (`../README.md`), plus:

- a Docker engine of its own, which starts with the container and runs the stack;
- Node 22 with pnpm, Python 3.11 with synapseclient and boto3, the GitHub CLI, Claude Code, and the libraries and font Playwright's Chromium needs.

## What you need

- Docker on the host with 4 CPUs and 16 GB of memory, and about 22 GB of free disk: the image takes 2.8 GB, the engine's images and the stack's data 3.2 GB, the build with its Maven cache 2.5 GB, and the frontends' checkouts and builds about 10 GB.
- VS Code with the Dev Containers extension, IntelliJ IDEA with Dev Containers support, or the Dev Containers CLI.
- Linux or macOS. On Windows, open it from WSL2, with the checkout in WSL2's own file system: the container uses the host's paths, which must be Linux paths.
- The checkout in a folder of checkouts, such as `~/src`. The container mounts the folder that holds the checkout at its own path, so a git worktree whose main checkout is in the same folder works; a worktree inside the main checkout, such as `.claude/worktrees/<name>`, does not. Before the container is created, `check-folder.sh` refuses a home directory or a system folder.
- Ports 8080, 4566, 8888, 3000 and 3010 free on the host, where the editor forwards the stack's; stop a host `./local/synapse` first.

## First start

"Reopen in Container" and pick **Synapse: local-synapse-stack (no AWS)**.
The container's Docker engine starts with it, and then:

```
./local/synapse up        # about 40 minutes the first time
./local/synapse verify
.devcontainer/local-synapse-stack/check.sh    # the tools, and what the container keeps out
```

The editor forwards 8080 (the REST API), 4566 (LocalStack), 8888 (the web client), 3000 (the sign-in app) and 3010 (the OAuth consent page) to your machine.
The Dev Containers CLI forwards no ports, so without an editor the stack answers only inside the container:

```
npx @devcontainers/cli up --workspace-folder . --config .devcontainer/local-synapse-stack/devcontainer.json
npx @devcontainers/cli exec --workspace-folder . --config .devcontainer/local-synapse-stack/devcontainer.json ./local/synapse up
```

Closing the editor's window stops the container, and with it the engine.
LocalStack keeps nothing across that, so after the container starts again run `./local/synapse down`, then `up`; until then `up` stops and says so.

## What it holds and what it keeps out

- The image holds no credentials: no AWS configuration and no Synapse token. The stack's own users and their tokens are in `local/.state/` once `up` has seeded them.
- For the processes in the container, Synapse's production and staging hosts (`repo-prod`, `auth-prod`, `file-prod`, `repo-staging`, `auth-staging` and `file-staging.prod.sagebase.org`, `www.synapse.org`, `synapse.org`, `accounts.synapse.org`) resolve to `0.0.0.0`, so a client left on its default endpoints cannot reach them. The containers the engine runs resolve them normally.
- The instance metadata address of an EC2 host is refused, for the container and for the engine's containers, and the AWS SDKs are told not to ask it.
- `check.sh` checks each of these.

## It is not a sandbox

Hand it to an unsupervised agent only on a machine you would hand to the agent:

- The container runs privileged, which its Docker engine needs, so anything in it can become root on its Docker host.
- The mounted folder, and the git configuration and hooks of the checkouts in it, are shared read-write with the host, whose git runs them.
- Opened from VS Code, the container gets your git credential helper, SSH agent and Docker logins; a Codespace adds a `GITHUB_TOKEN`.

For an agent working alone, use a throwaway machine, such as a scratch VM or a CI runner, or open a fresh clone with the Dev Containers CLI, which forwards none of the editor's credentials.

## Notes

- Each container has its own engine volume, `synapse-local-docker-<devcontainerId>`, so its images and MySQL's data outlast a rebuild of that container, and two checkouts never share an engine.
- The Maven cache volume, `synapse-local-m2-repository`, is this configuration's own. `./local/synapse` downloads into each checkout's `local/.m2` and reads the cache only as a read-only fallback.
- With `SYNAPSE_LOCAL_DEBUG=1` in `local/.env`, the editor's Java debugger, which the container installs, attaches to the backend on `localhost:8989` ("Debugging from your IDE" in `local/README.md`). The editor runs inside the container, so the port needs no forwarding.
- The `devcontainer` workflow brings this configuration up, runs `check.sh`, then `./local/synapse up` and `verify` inside it.
