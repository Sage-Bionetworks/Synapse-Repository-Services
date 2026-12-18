# manager/curation

Curation task runs.
A run's executor is an OAuth client that acts for the run-as user with a run's access token (see `manager/oauth/CLAUDE.md`, "Run access tokens").
The client's exchange policy gates the invocation, the token exchange, refresh and consent.

## Run lifecycle

- `TaskRunManager` moves a run PENDING → RUNNING → COMPLETED, or to NEEDS_ATTENTION.
- The token exchange, the executor's status reports and other workers move runs concurrently, so every move re-reads the run under its row lock (`TaskRunDao.getForUpdate`) and moves it only if it is still in the state the mover expects.
- No transaction is held during an executor's HTTP request.
- A completion commits in a transaction of its own before the next task is created in another, so a failed next task never rolls back a completion.
- Every move to NEEDS_ATTENTION goes through `needsAttentionIf`, which revokes the run's tokens in the transaction that moves the run.
- Every change to a run, including a status report that changes nothing, sets its `MODIFIED_ON`, which is the run's heartbeat.
  A run copies its task's `heartbeatSeconds` when it is created, so the sweep in `invokeDueRuns` selects only runs past their own deadline, and editing a task never changes a running run's timeout.

## Notices

- A move to NEEDS_ATTENTION, and a SUCCEEDED run whose next task can't be created, message the run-as user and the task's `onErrorNotifyPrincipalId`, never the assignee, who is an Upload Task's contributor.
- The run-as user sends the notice, so `MessageManager`'s rules on messaging a team apply; saving a task refuses an `onErrorNotifyPrincipalId` the run-as user may not message (`MessageManager.canMessage`) and any bootstrap principal.
- A notice is sent after the change it reports commits, and a failure is only logged: a notice must never roll back or block a run's move.

## Run events

- A run's history is append-only: each change worth auditing adds a `TaskRunEvent` in the transaction that makes the change, and nothing updates or deletes one.
  The events are deleted with the run's task.
- A status report adds STATUS_REPORTED only when it changes the run's progress or message; executors report far more often than that.
- Events are a secondary migration type of the run, so `TaskRunDao.addEvent` also changes the run's etag; migration would skip an event added without it.
