# local/: the local Synapse stack

`./local/synapse` runs this checkout as a Synapse stack on MySQL and LocalStack, with no AWS account; `local/README.md` is the reference for people and agents alike.

- `up` takes 15 to 40 minutes, longer than a foreground command may run: run it in the background and wait for it to exit. Re-running it is safe; on a running stack it rebuilds, restarts the backend and keeps the data.
- After a Java change, `./local/synapse restart backend`; `restart web` or `restart monorepo` for a frontend. A branch that changes a table's columns needs `down`, then `up`.
- A backend restart signs everyone out: `./local/synapse seed` writes fresh access tokens to `local/.state/user.json` and `local/.state/users.json`, with the test users' passwords. `seed --demo` adds the governance demo, whose users are in `local/.state/demo.json`.
- `./local/synapse verify` after a change proves the stack still works and that nothing reached real AWS; `./local/synapse it -Dit.test=ITSomeTest` runs integration tests against it.
- A machine runs one stack: compose project `synapse-local` on fixed ports. `down` deletes its data, so never run it on a stack you did not start.
- Settings go in `local/.env` (from `local/.env.example`), stack properties in `local/settings.xml`. The stack's credentials are fake: never give it real AWS credentials, or point it or its clients at synapse.org.
