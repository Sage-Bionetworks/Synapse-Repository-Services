# grid/internal/replica

CRDT replica internals for the Curation Grid. The parent `services/repository-managers/CLAUDE.md` covers the grid's hub-and-replica overview, WebSocket/json-rx protocol, and CRDT document model; this package is the server-side machinery that builds, validates, and merges replica patches. Sub-packages: `change`, `validation`, `merge`, `model`, `view`, `export`.

## Patch-span byte budgeting

CRDT patches are size-bounded, not count-bounded. `PatchUtils.MAX_BYTES_PER_PATCH` (128,000) and `MAX_CHANGE_SET_SIZE` cap how much a single patch / change-set may carry; builders chunk work to stay under these. When emitting patches, budget by serialized bytes via `PatchUtils` — don't emit unbounded patches. `GridReplicaPatchBuilderManagerImpl` buffers a change-set's patches in `BufferedPatchPublisher`, so the total span is known up front. It then reserves that range in the replica's persisted `SEQUENCE_HIGH_WATER` (main DB, see PLFM-10043) and only then publishes.

`ReplicaChangeSet` notifications to the validation pipeline are bounded separately: `GridReplicaConnectionManagerImpl.sendChangesToTopic` splits a change set into SNS messages of at most `MAX_REPLICA_CHANGE_SET_MESSAGE_BYTES` (200 KiB) of JSON. The validation worker validates each message's vector IDs on its own, so a split is equivalent to one message.

## Change-handler registry

Replica changes are dispatched through a `ChangeHandler<T>` registry keyed by `IntendedChangeType`, resolved from a constructor-injected `List<ChangeHandler<?>>`. To handle a new intended-change type, add a `ChangeHandler` bean — do not extend a central switch.

## Snapshot export

`GridReplicaSnapshotManager` owns the snapshot lifecycle; `SnapshotStore` (`SnapshotStoreImpl`) only uploads and deletes snapshot files and rows. After a new patch commits, `GridManagerImpl.savePatch` calls `GridReplicaSnapshotManager.requestSnapshotIfNeeded` with the session ID. If a snapshot is due (`PATCH_COUNT_SNAPSHOT_THRESHOLD` patches, or `SNAPSHOT_INTERVAL_MS` since the latest snapshot), `GridSnapshotExportPublisher` queues a request on `GRID_SNAPSHOT_EXPORT.fifo`, grouped by session, with the session ID as the body. The message group delivers one request per session at a time, so a session's exports never overlap. `GridSnapshotExportWorker` (services/workers) calls `GridReplicaSnapshotManager.exportSnapshotIfNeeded`, which resolves the session's `INTERNAL` connection when it runs, so a reconnect while the request is queued does not drop it; a session with no internal connection is skipped. It re-checks the decision before exporting, so requests queued behind an export that already covered their patches are skipped. Until the replica has applied every stored patch, the export throws `RecoverableMessageException` and the request is retried; the queue's dead-letter queue caps the retries.

Only a live save triggers a snapshot. Migration copies `GRID_PATCH` rows, and the staging stack rebuilds its replicas by replaying change messages; neither calls `savePatch`, so the rebuild exports no snapshot that the next migration would orphan in the shared bucket. The rebuild does run validation, but validation skips rows whose result is newer than their data (`isDataNewerThanValidationResult`), and migrated `VALIDATION` patches carry those results. It only saves, and so only requests snapshots, for rows production had not validated when the migration was taken; those few orphans are accepted. Do not request snapshots from replica sync: a staging rebuild runs it for every session.

After saving a snapshot on the production stack (`ProdDetector`), the export deletes the session's snapshots superseded more than `SUPERSEDED_SNAPSHOT_RETENTION_MS` (7 days) ago, rows first, then their S3 files. Only `getLatestSnapshot` reads snapshots, so a superseded snapshot only matters to a client still holding its presigned URL or to the staging stack, which shares the snapshot bucket and serves the latest snapshot it has migrated.

## Anti-Patterns — Do NOT

- **Do NOT skip re-applying validation results when they are unchanged.** `GridReplicaValidationManagerImpl` re-applies results unconditionally so the client can use the timestamp to detect staleness, and to avoid an infinite snapshot-triggered revalidation loop (evidence: `validation/GridReplicaValidationManagerImpl.java:196`, PLFM-9342). "Optimizing" this to skip no-op writes reintroduces both bugs.
- **Do NOT let a failed patch drop the notifications of the patches applied before it.** `GridIndexManager.applyPatch` commits each patch in its own transaction, and re-applying a committed patch returns no changes, so `GridReplicaManagerImpl` publishes the changes already applied before rethrowing (PLFM-10035).
- **Do NOT run long-running work while handling a message from `GRID_INTERNAL_EVENT.fifo`.** Each internal replica's messages (patches, validation, queries) are handled one at a time in its message group, so every one waits behind the slowest. Queue the work on its own queue and worker, as snapshot exports do through `GridSnapshotExportPublisher`.
- **Do NOT delete snapshot files from a stack that is not production, or shorten the retention below the time between migrations.** Production and staging share `<stack>.grid.snapshot.sagebase.org`, so a delete on either removes a file the other may still serve as its latest snapshot.
