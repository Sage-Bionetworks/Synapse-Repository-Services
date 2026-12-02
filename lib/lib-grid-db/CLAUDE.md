# lib-grid-db

Relational database persistence layer for the JSON-Joy CRDT grid. Stores CRDT patches and node state in MySQL tables, enabling efficient reads without loading entire documents into memory.

## Package Structure

```
org.sagebionetworks.grid.db
├── GridDatabaseConfig       # Spring @Configuration: DataSource, JdbcTemplate, transaction manager
├── GridIndexDao / Impl      # Low-level JDBC operations against the 10 grid tables
├── GridIndexManager / Impl  # High-level patch/snapshot application with batching
├── OperationDispatcher/Impl # Routes operations to type-specific handlers
├── OperationHandler<T>      # Interface for operation-type handlers
├── GridTransaction          # Custom @Transactional annotation for grid transaction manager
├── MessageChain             # POJO for json-rx message chain tracking
├── PendingValidation        # A row whose latest change is not validated yet
├── SeekingNodeReaderProvider # Factory for snapshot file readers (mockable)
└── handler/                 # 9 OperationHandler implementations
    ├── NewConstantHandler   (new_con)
    ├── NewObjectHandler     (new_obj)
    ├── NewVectorHandler     (new_vec)
    ├── NewArrayHandler      (new_arr)
    ├── InsertValueHandler   (ins_val)
    ├── InsertObjectHandler  (ins_obj)
    ├── InsertVectorHandler  (ins_vec)
    ├── InsertArrayHandler   (ins_arr)
    └── DeleteHandler        (del)
```

## Database Tables (10 tables)

All tables are keyed by `(SESSION_ID, REPLICA_ID)` with cascading FK to `GRID_REPLICA`.

| Table | Purpose | DDL File |
|-------|---------|----------|
| `GRID_REPLICA` | Session/replica tracking, `LAST_MESSAGE_ID` | `Grid-Replica-ddl.sql` |
| `GRID_REPLICA_INDEX` | Node type index (kind ENUM: con/obj/vec/arr/val/str/bin) | `Grid-Index-ddl.sql` |
| `GRID_REPLICA_CLOCK` | Vector clock storage (replicaId → max sequence) | `Grid-Clock-ddl.sql` |
| `GRID_REPLICA_CON` | Constant nodes — JSON value + CRC32 hash for fast lookup | `Grid-Constant-ddl.sql` |
| `GRID_REPLICA_VAL` | Value nodes — JSON reference to another node | `Grid-Value-ddl.sql` |
| `GRID_REPLICA_OBJ` | Object nodes — JSON map of key→reference | `Grid-Object-ddl.sql` |
| `GRID_REPLICA_VEC` | Vector nodes — JSON array of constant references | `Grid-Vector-ddl.sql` |
| `GRID_REPLICA_RGA` | RGA array elements — predecessor links, soft-delete tombstones | `Grid-Rga-ddl.sql` |
| `GRID_REPLICA_MESSAGE` | Message chain tracking with TTL expiration | `Grid-Message-ddl.sql` |
| `GRID_REPLICA_PENDING_VALIDATION` | Rows whose data changed since they were validated, with the latest patch that changed each | `Grid-Pending-Validation-ddl.sql` |

DDL files are in `src/main/resources/schema/`.

## Architecture

### Layered Design

```
GridIndexManager        (high-level: applyPatch, applySnapshot, exportSnapshot, message chains)
    ↓
OperationDispatcher     (groups operations by type, dispatches in enum order)
    ↓
OperationHandler<T>     (one per OperationType, processes batch of typed operations)
    ↓
GridIndexDao            (raw JDBC: batch inserts, RGA traversal, clock management, streamed reads for snapshot export)
    ↓
10 MySQL tables         (via JdbcTemplate / NamedParameterJdbcTemplate)
```

### Patch Application Flow

1. `GridIndexManager.applyPatch()` checks idempotency (is patch already in replica clock?)
2. Groups patch operations by `OperationType`
3. `OperationDispatcher` routes each group to the matching `OperationHandler`
4. Each handler persists nodes via `GridIndexDao` batch methods
5. Replica clock is updated with the patch's logical timestamp
6. Each changed `vec` (row data vector) is queued in `GRID_REPLICA_PENDING_VALIDATION` with the patch's ID, in the patch's transaction
7. Returns `Map<IndexType, Set<LogicalTimestamp>>` of changed nodes

### Pending Validation

`GRID_REPLICA_PENDING_VALIDATION` is how the validation worker learns which rows to validate (PLFM-10037). `applyPatch` queues each row it changes, with the patch's ID in `PATCH_REP`/`PATCH_SEQ`, in the patch's transaction, so a committed change is never lost before it is validated. A row changed again replaces its patch ID.

The validation manager reads a batch with `getPendingValidation`, validates it and publishes the results, then calls `removePendingValidation`. That deletes each row only if its patch ID is still the one it was read with, so a row changed during validation stays queued. A result computed from the older data carries that data's hash (PLFM-10230), so it reads as stale until the row is validated again. `clearReplicaData` empties the table, because a snapshot is followed by validating every row.

- **Do NOT delete a pending row without comparing its patch ID.** A patch that changed the row after it was read would otherwise never be validated.
- **Do NOT insert or delete these rows in any order other than primary key order.** `addPendingValidation` and `removePendingValidation` both work in that order, so their batches cannot deadlock.

### Snapshot Import Flow

Snapshots are imported without loading the entire file into memory:
1. `SnapshotFileIndexBuilder` builds a byte-offset index of the CBOR snapshot file
2. `SeekingNodeReader` reads nodes by type range using the index
3. Nodes are batched (default 1000) and persisted via `GridIndexDao`
4. Import order: constants → objects → values → vectors (with constant lookups) → arrays + RGA elements

### Snapshot Export Flow

`GridIndexManager.exportSnapshot()` streams a replica's current state out to a CBOR file without loading the full document into memory:
1. Runs in one `@GridTransaction(readOnly = true, isolation = REPEATABLE_READ)`, so every read (including the final clock read) comes from one InnoDB consistent view while patches keep committing, and the export takes no row locks
2. Gets the root `ObjectNode` to determine the root node ID for the CBOR header
3. Streams each node table with one query per type via `GridIndexDao.forEachConstant`, `forEachObject`, `forEachValue` (excludes root (0,0) node), `forEachVector` (Connector/J fetch size `Integer.MIN_VALUE`, one row in memory at a time)
4. Fetches all array IDs via `getAllArrayIds`, reads each full `ArrayNode` including tombstones
5. Merges the database replica clock into the encoder's derived clock so the saved `ClockTable` exactly matches the DB state — preventing clock skew when the snapshot is imported on another replica

- **Do NOT call back into the database from a `forEach*` consumer.** A streaming result set occupies its connection until the read returns; any other statement on it fails.
- **Do NOT add `FOR SHARE` / `FOR UPDATE` to export reads.** `READ ONLY` rejects `FOR UPDATE` but not `FOR SHARE`; `GridIndexManagerAutowiredTest.testExportSnapshotWithNoLocksHeld` requires the export to hold 0 rows in `performance_schema.data_locks`.
- **Do NOT lower the export to `READ_COMMITTED` or split it into several transactions.** Each statement would then see a different state, and `testExportSnapshotWithPatchAppliedDuringExport` fails.

### RGA Insert Algorithm

The `GRID_REPLICA_RGA` table implements the Replicated Growable Array with predecessor links (`REF_REP`/`REF_SEQ`). Insertion uses a recursive CTE query (`FindInsertLocation.sql`) to find the correct position following the RGA algorithm — traversing the predecessor chain while respecting causal ordering via `(DATA_SEQ, DATA_REP)` comparison.

`ListArrayOrder.sql` provides paginated traversal of RGA arrays using a recursive CTE with `LIMIT`/`OFFSET`.

## Key Patterns

### `@GridTransaction` Annotation

Custom transaction annotation that binds to `gridTransactionManager` (NOT the main app's primary transaction manager). Required because the grid uses a **separate database** from the main Synapse database. Uses `REQUIRED` propagation; `readOnly` and `isolation` are aliases, with `isolation` defaulting to `READ_COMMITTED`. A method that joins an existing transaction runs at that transaction's isolation, so a non-default `isolation` only takes effect on the outermost `@GridTransaction`.

### Handler Pattern

Each `OperationHandler<T>` is a Spring `@Component` discovered via constructor injection into `OperationDispatcherImpl`. Handlers are stored in a map keyed by `OperationType` for O(1) dispatch. All handlers follow the same structure: extract IDs, save to index, persist type-specific data, return changed timestamps.

### Idempotency

Patches are deduplicated via the replica clock. If a patch's sequence number is already present in `GRID_REPLICA_CLOCK`, the patch is skipped. This makes reapplication safe.

### Soft Deletes

RGA nodes use `IS_DELETED` boolean flag (tombstone) rather than physical deletion, preserving causal ordering for concurrent operations.

### Reverse Lookup Indexes

References in the CRDT point down: an RGA node to its object, a row object to its data vector. `GRID_REPLICA_OBJ.DATA_VEC_REP/SEQ` (virtual generated columns from `OBJ_VAL->'$.data'`) and the `GRID_RGA_DATA` index let a query climb from a vector to its row without walking the rows array (PLFM-10227).

- **Do NOT make these indexes `UNIQUE`.** A replica must apply every patch the hub stored. A uniqueness failure would fail the same patch on every retry and stop the session's replicas.
- **Do NOT replace the generated columns with a functional index.** MySQL does not use a functional index on the `JSON_VALUE` expression when it is joined against another column.

### Message Chains

Track json-rx request/response chains with TTL-based expiration. Message IDs cycle from 0 to 65535 per the json-rx spec. Used for coordinating WebSocket message sequences.

## Spring Configuration

- `grid-db-spb.xml` — component scan for `org.sagebionetwork grid`, imports `stack-configuration.spb.xml`
- `GridDatabaseConfig` — `@Configuration` class creating `BasicDataSource`, `JdbcTemplate`, `DataSourceTransactionManager` beans

## Testing

- `GridIndexDaoImplTest` — Spring integration test (`@ContextConfiguration`) testing all DAO operations
- `GridIndexManagerImplTest` — Mockito unit test for patch/snapshot/export logic
- `GridIndexManagerAutowiredTest` — Performance/scale test (10M cells target, PLFM-9032)
- `OperationDispatcherImplTest` — Tests operation grouping and handler dispatch
- One unit test per handler (e.g., `NewConstantHandlerTest`, `InsertArrayHandlerTest`)
