# Multi-instance facts

- [Sunny CoreProtect](https://github.com/Sunny-SMP/CoreProtect/blob/4ca1a43a995272ce5efe808aa867273eed0b8af3/SUNNY.md)
  uses a player click with X and Z plus 0.5, including negative coordinates, and unchanged Y
  (`ChatUtils.getCoordinateComponent`). Its shared ClickHouse event views expose world and coordinates.
  The writer identity is not an authoritative destination. Keep Hawkeye's recorder for IDs, item recovery
  and resume. Resolve the current owner for presentation and routing. See [deployment](../multi-instance.md).
- Event IDs are unique within a shard. Two fresh shards using the same second, node and rank generate
  identical IDs. Command pages use the recorder as a tie-breaker. The public numeric API cursor cannot
  separate ties. Use one scope in one shard for a partitioned world.
- A simultaneous cold start reproduced PostgreSQL catalog unique-key errors despite
  `CREATE TABLE IF NOT EXISTS`, and InnoDB deadlocks on a multi-row type insert. The opt-in
  `ServerDatabaseIntegrationTest` races 15 independent pools with 9 writers in a shared scope and
  6 independent scopes. MariaDB 11.4.5 and PostgreSQL 18.6 both stored 15 distinct rows at the same
  block and time, 9 visible in the shared scope. Use the engine variables in [architecture](architecture.md).
- PostgreSQL picks the rows of `DELETE ... WHERE id IN (SELECT id ... ORDER BY id LIMIT n)` before it waits for their
  locks: when another server deletes the same batch, the statement ends with 0 rows although more match, and a purge
  took that for the end. `FOR UPDATE` in the subselect (`EventSql.deleteBatch`) makes the limit count rows that are
  still there. As `id IN (SELECT ...)` PostgreSQL 16 joins the ids with a scan of the whole table for every batch; as
  `id = ANY(ARRAY(SELECT ... FOR UPDATE))` it looks them up in the primary key. A batch of 10,000 of 500,000 events took
  107 ms before and 40 ms after in a fifth of the table, 87 and 34 ms in four fifths, 91 and 36 ms without a world
  (medians, both forms in turn on one table, 2026-12-30). MySQL and MariaDB do that by themselves in `DELETE ... ORDER
  BY id LIMIT n`. Verified 2026-12-29 with two connections, in `ServerDatabaseIntegrationTest`. Locking first costs 5 ms
  for 10,000 events (41 to 46 ms, medians of 22).
- A purge by world finds the last id of a batch and deletes up to it, on two connections. A replayed spool can store
  thousands of old events in between, so the bounds alone do not keep to `purge.batch-size`, and another server can have
  deleted the whole batch: 0 deleted is not the end of a walk that saw a full batch. `WorldPurgeIntegrationTest` puts
  both in between by counting borrowed connections. Comparing with the 10,000th id in a scalar subquery instead counts
  events that another server is deleting, so the end of a walk proves nothing.
- MySQL 8.4 finds the last id of a batch by sorting what the world has: 163 ms where the world has four fifths of
  500,000 events, 17 ms where it has a fifth. A walk of the primary key bounded to ten times the batch (`FORCE INDEX
  (PRIMARY)`, as on SQLite) took 37 and 35 ms, and 60 ms more where the events are too few to fill a batch. MariaDB 11.4
  walks the key by itself (6 to 18 ms), and there the bound cost 28 ms and more in every case. Not used: it only helps
  one engine, in its largest world, and slows down the others (2026-12-30).
- SQLite takes `event_pos` for `world IN (?) ... ORDER BY id LIMIT n` and sorts every event of the world for each batch;
  `(world + 0) IN (?)` walks the primary key without a sort, but reads the whole table for a rare world (85 to 110 ms
  instead of under 1 ms with 1 million rows). `EventRepository.oldestOfWorlds` therefore bounds that walk. Medians of 5
  for 100,000 of 500,000 events: 723 to 729 ms with one sorted statement, 932 ms with two, 515 to 591 ms now; half of 1
  million: 8.4 s before, about 3 s. For one event in 50 the bounded walk is wasted, about 10 ms a batch; the purge
  still takes as long as with one sorted statement, but not with a bound of 20 times the limit (2026-12-29).
- InnoDB's repeatable-read snapshot survives a locking read on the parent segment. A plain read of `segment_flag` can
  then return pre-lock flags. Both queries in `SegmentRepository.flagsForUpdate` must be locking reads. The MariaDB
  regression uses two pooled connections and one segment. PostgreSQL has the same trap once an operator sets
  `default_transaction_isolation` to `repeatable read` (for the server, the database or the role), and there no locking
  read helps: the view is that of the first statement, even of an insert that waited, and a row another transaction
  added meanwhile stays invisible without an error. Only a row it changed or deleted fails with 40001. Found 2026-12-30
  with 100 events stored twice and with a lost rollback mark; hence `Database.lockingTransaction`. Work that ends by
  changing a row it has read fails instead of going wrong: a schema migration that waited for another server's did, and
  a purge that met another one, so both read what is committed too. Leases do not end that way (this file said so until
  2026-12-30): `LeaseRepository.tryAcquire` updates, inserts and reads back. When the holder gives the lease back
  between the first two, the insert goes through and the read still finds the holder, so the server that has the lease
  is told that it has not, and never gives it back. `Database.housekeeping` reads, which were one transaction with the
  server's isolation, therefore ask for `READ COMMITTED` together with their time limit. Global settings are saved
  without: such a save can fail with 40001 and says so. `ArchivingServerDatabaseIntegrationTest` runs its races on
  PostgreSQL a second time with the driver parameter `options: -c default_transaction_isolation=repeatable\ read`, so no
  second server is needed. Deadlock retries for flag updates cover the SQL transaction only. Never retry block changes
  or item adjustments with it.
- MariaDB has `innodb_snapshot_isolation` on by default since 11.6.2. A statement that locks, changes or deletes a row
  which another transaction changed, inserted or deleted after the view was taken then fails with error 1020, "Record
  has changed since last read". The SQL state is `HY000`, which a lock wait timeout (1205) has too, so only the code
  tells. The server undoes the whole transaction, not only the statement: `@@in_transaction` is 0 and rows it had
  inserted are gone (11.8.10 with the MariaDB driver and Connector/J, 11.4.14 with the setting on, 2026-12-30). Without
  it, and on MySQL 8.4, the same statements read or change the newest row. Only `EventStore.setRolledBack` and
  `writeAgain` read before they lock, and `EventStore.retryConflicts` repeats them. Packing, replacing and purging
  segments and the segment index lock first, so they cannot meet it. An import's checkpoint can, when a second run of
  the same source moves it while a segment is stored: that run ends with the error instead of "another run", and nothing
  of its segment stays. Older servers take the setting for one session, so the tests need no second MariaDB:
  `HAWKEYE_TEST_MARIADB snapshot isolation` in `ServerDatabases.settings`.
- Whoever deletes from `segment` and `segment_flag` takes every `segment` row first, one statement each, in
  `(first_id, id)` order (`SegmentRepository.delete`). With the flag rows first, a purge and a rollback in the same
  segments deadlocked on MariaDB 11.4, MySQL 8.4 and PostgreSQL 16. Flag rows are deleted one by one after that: InnoDB
  locks the gap of a missing flag row, and an `IN` list on a small table may scan, and lock, every row.
- Work that several users can start and that waits for a database must not be able to take all four `Hawkeye-Query`
  threads: lookups and rollback marks share them. `IssuerQueue` therefore keeps its threads and limits how many it has.
  Giving the thread back after each piece of work is no replacement: slow first pieces still take all four, a full pool
  refuses the next piece although it was accepted, and `shutdownNow` drops it.
- `Disableable` beans stop in no order to rely on, and the executors, the poll and the database outlive all of them. So
  whoever ends work in `onDisable` sets its own "stopped" first, and whoever would begin the next piece asks for it
  (`JobRunner.accepting`). That alone is late when another bean stops first and takes its time, so what must end with
  the plugin is told in `HawkeyePlugin.disableComponents` before any bean (`NetworkJobService.stopClaiming`).
  `JavaPlugin.isEnabled` is false a moment earlier still, but its field is not volatile. A bean that is destroyed
  already is not looked up again: Spring then throws `BeanCreationNotAllowedException`, which after a claim left the job
  running until the next start.
- Real-server check on Paper 1.21.1 build 133, Java 21, two processes, one MariaDB database, polling and
  two Mineflayer clients. One SQLite CoreProtect fixture imported 2 breaks on zone1 and resumed on zone2
  with 0 new rows. Zone1 received a zone2 result with `/tppos 60000.5 64 -39999.5 world`, and a command
  logged on zone2 appeared on zone1 with `/tppos 10.5 67 10.5 world`. An echo alias verified player
  execution without local movement. The network rollback applied one block on each backend. Actual
  transfer and landing depend on the operator's router.
