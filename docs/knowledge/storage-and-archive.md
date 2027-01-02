# SQLite Storage, Transactions & Archive Format 3

## SQLite transactions (verified 2026-11-27)

- In WAL mode a deferred transaction (`BEGIN`, which sqlite-jdbc runs for `setAutoCommit(false)`) that has
  read holds a snapshot; its first write fails at once with `SQLITE_BUSY_SNAPSHOT` when another connection
  committed since, and with `SQLITE_BUSY` ("The database file is locked") when another connection holds the
  write lock at that moment. The busy timeout does not apply to that upgrade, and retrying the same
  transaction cannot succeed. A production server's archiver failed this way on every pass (the event writer
  commits all the time), and the old code failed `ArchiveConcurrencyTest` with the `SQLITE_BUSY` variant.
  `Database.transaction` therefore runs `BEGIN IMMEDIATE` / `COMMIT` / `ROLLBACK` itself on SQLite: the
  transaction waits for the write lock under the 15 s busy timeout and reads only once it holds it.
- sqlite-jdbc 3.54.1.0 (`javap` of `SQLiteConnection` and `DB`): `setAutoCommit(false)` runs the
  transaction prefix (`begin;` in the default DEFERRED mode) and `setAutoCommit(true)` runs `commit;`;
  `commit()` runs `commit;` and then the prefix again, `rollback()` runs `rollback;` and then the prefix again.
  So the `transaction_mode=IMMEDIATE` property would take the write lock again right after every commit and
  rollback, and could fail with `SQLITE_BUSY` after a commit that succeeded: do not use it. In auto-commit
  mode, after an update `DB.ensureAutoCommit(true)` steps a cached `begin;` and returns quietly when that
  fails ("assume we are in a transaction"), so a transaction begun by hand with `BEGIN IMMEDIATE` works on a
  connection left in auto-commit mode.
- One `Archive.compact` pass of 262,144 rows (`SyntheticServer` events, SQLite file on disk, host at load
  about 7) took 9.24 s and 7.61 s before the split: reading the rows 0.42 s, encoding plus segment insert and
  index 4.50 s, `deleteIds` 1.17 s. A pass now holds the write lock (SQLite) or the row locks only for the
  check, the insert, the index update and the delete; encoding runs before. `archive.segment-events` may be
  up to 1,048,576, so a lock held over the encoding could outlast the 15 s busy timeout of a waiting writer.
- `Archive.purge` re-encodes a straddling or partly purged segment before its own short swap transaction, and the
  segment index catch-up reads and decodes each batch before its transaction (as `TextIndex.catchUp` does).
  Before that a purge batch held the write lock for up to 8 re-encodes and a catch-up batch for reading and
  decoding 64 segments; see "Concurrency facts" for the measured stalls.

## When nothing can be saved (verified 2026-12-23)

- Deleting 65,536 packed rows (three rounds, engines on the same machine): by id, 500 a statement, 184 to 227 ms on
  SQLite, 940 to 1,208 on MariaDB, 887 and more on MySQL, 673 to 1,110 on PostgreSQL; 5,000 a statement helps
  PostgreSQL only (175 to 415); `id BETWEEN` 122 to 148, 610 to 678, 631 to 880 and 40 to 60. So
  `Archive.commitCompaction` deletes the range when `lockUnchanged` saw nothing else in it. PostgreSQL's `FOR UPDATE`
  does not keep new rows out of a range (InnoDB's does): the count of deleted rows tells, and the pass is undone. A
  test can bring such a row in between without a hook: lock the last row of the range, wait until the pass waits for it
  (its statement then has its snapshot), insert, and let go.
  A whole pass over 65,536 events went from 2,417 to 2,124 ms on MySQL and from 2,320 to 2,037 ms on MariaDB (medians of
  six rounds, 28f74bb and a421b20 in turn, another writer storing 100 events every 20 ms). The single statement has a
  price on MariaDB: the slowest batch of that writer took 151 ms instead of 65 (135 to 168, before 15 to 197). MySQL
  stayed at about 40 ms. The event writer has a thread of its own, so only the batch waits.
- MySQL and MariaDB do not take a statement above `max_allowed_packet` (64 and 16 MiB by default): error 1153, and the
  connection is gone, which the driver often reports as `Socket error` or `Connection is closed`. Connector/J writes
  bytes into the statement and `0`, `'` and `\` as two, so 16 MiB of zeros need 32 MiB. A segment is stored with one
  `INSERT`, and `CONCAT` cannot build a larger value from parts, because its result has the same limit. So an archiving
  pass asks for `@@SESSION.max_allowed_packet`, adds the size of the statement up after encoding and before its
  transaction (`SegmentRepository.statementBytes`, an upper bound), and halves the events until it fits, with an eighth
  to spare for a rewrite. It remembers the smaller payload budget for the shard, or every pass would encode 48 MiB to
  store a part. The budget grows again only when a pass that read all of it gave a segment of at most three eighths of
  the limit, so that twice as much fits: until 2026-12-29 the stored half of a segment that was too large counted, and
  with segments between 7/8 and all of the limit every pass encoded in vain (32,000 events of 5 to 7 KB on MariaDB 11.4:
  50 s and 2.6 GB allocated before, 26 s and 1.5 GB after). `Archive.prepareAll` does the same for imports.
  `EventRepository.insert` ends a statement at 1 MiB of payloads there for the same reason, which leaves room for
  escaping on a server set to 4 MiB (a batch of 22 MB was never stored on such a MariaDB with statements of 4 MiB).
  Batches of 1, 3 and 22 MB took as long as with 4 MiB, within the noise. PostgreSQL needed 270 instead of 231 ms for
  the 22 MB, so it and SQLite keep 4 MiB. A single event above the limit cannot be stored at all. The writer keeps it in
  a spool file, tries that again every 30 seconds and stores everything else; the up to 2,000 events of that file wait
  with it. Before
  (2026-12-29, MariaDB 11.4, also on 28f74bb), 48 MiB of payloads of which half compressed were tried again in every
  run, and a batch of 450 events of 50 KB was never stored.
- An item or text search over a hot area must not page by id: each statement reads and sorts the whole area. 40,000
  events in the area among 240,000 took 3 to 10 s to count on SQLite and 1.2 s on PostgreSQL 16; along the position
  index it is 0.3 to 0.5 s. MySQL 8.4 and MariaDB 11.4 sort faster: 0.35 to 0.43 s before, 0.27 to 0.34 s now. A page
  that matches nothing went from 3 s to 1 s on SQLite and from 0.9 to 0.45 s on MariaDB. PostgreSQL walks the
  primary key instead once its statistics say that the area is a large part of the table, and gains nothing then.
- MySQL and MariaDB fetch a whole payload to evaluate `data IS NOT NULL` or `LENGTH(data)`. 1,500 rows of 128 KiB at the
  new end of the table cost every newest-first page of a search 3 s there, whatever is selected.
- `SELECT ... FOR UPDATE` and `DELETE` fetch the whole row there too, whatever they name: InnoDB reads every column
  under an exclusive lock. So asking `data IS NULL` in `lockUnchanged` costs nothing on top. 1,500 rows of 128 KiB
  (every fourth without a payload) in a buffer pool of 96 MiB took 2.0 s and 6,300 to 7,200 pages from the disk with
  it and without it on MySQL 8.4, 2.2 s and 7,560 on MariaDB 11.4, and the `DELETE` after it as much again. A packing
  pass reads at most 48 MiB of payloads (`Archive.PAYLOAD_BUDGET`) just before, so they are still in memory: with 360
  such rows both forms took 5 to 6 ms and read nothing. A shared lock reads no payload (2 to 4 ms for the 1,500), but
  two transactions that both want to go on to an exclusive one end in a deadlock (2026-12-29, medians of four to six).
- The same goes for `SUM(LENGTH(body))` over the segments, which `/hawkeye status` sent: InnoDB keeps a large value in
  pages of its own and follows all of them for its length. 40 segments of 6.9 MB (10.5 million events) in a buffer pool
  of 96 MB took 3.3 s and 13,600 pages from the disk on MySQL 8.4, 4.1 s and 14,500 on MariaDB 11.4. From the headers
  it is 47 and 28 ms and 83 and 38 pages, none from the disk (2026-12-29, medians of five calls).
- For a count, all ten columns instead of three take MariaDB 55 percent more time (`HotPage.Columns.PAYLOAD`).
  Every column counts with many small payloads: without the position where no area needs it, and with the length read
  only for a row without a payload, the page and count of a rare item took 338 instead of 423 ms on SQLite. It was
  lower in six of seven rounds, by 5 percent in the median of the pairs (2027-01-02).
- Flagging archived events holds the write lock for the hot `UPDATE`s and one flag row a segment only
  (`Archive.locate` runs before): 6,144 events in 24 segments of 16,384 take 5 to 6 ms for the 13 updates that find
  nothing hot and 1 to 5 ms for the flag rows; mapping the ids takes 5 ms with warm caches and 30 ms cold, off the lock.
  `FlagTargets` puts the targets a segment spans in a table, but searches for each row when there are 16 or more per
  row: a segment of 100 rows that spanned 2,000,000 targets took 97 ms and 34 MB for its table, and takes 0.007 ms.
  Asking a sorted `long[]` of 256 targets for each of 393,216 rows took 30 ms, more than boxed ids in a `HashSet`
  (branch misses), a table of primitives 5 ms. `LongStream.distinct()` boxes every value.
- A full disk still answers reads, `SELECT 1` and `Connection#isValid`: only a write shows it (`[SQLITE_FULL]
  Insertion failed because database is full`). So `EventWriter.save` writes the heartbeat when it has nothing else to
  write, also when it is asked for after the last write of a pass that is still under way (it was answered from that
  write, in 20 of 80 runs of a test), and `/hawkeye status` reports the writer's failure, not the pool's.
- A locked SQLite file answers after the 15 s busy timeout. A refused rollback came back after up to 11.5 s, and
  `/hawkeye status` calls a write unanswered after 5 s (`EventWriter.UNANSWERED_MILLIS`).
- MariaDB leaves a write without an answer for as long as somebody holds `FLUSH TABLES WITH READ LOCK` (a backup does).
  A rollback waited 47 s on one before `save` got a limit of its own: 15 s for one statement, no limit while batches go
  through. The statement hangs on the `Hawkeye-Database` thread; the writer gives the answer (since 2026-12-28).
- `LOCK TABLES … WRITE` on the event table (MariaDB 11.4) stops reads as well: the writer hangs in its first
  `SELECT MAX(id)`, and `/hawkeye status` hung in the archive figures until the lock was gone. The status now shows them
  as `?` after 5.5 s, and one hanging read is not joined by more, which would use up the four query threads.
- What is in the spool counts as not saved until it is stored: also when the folder or a file in it
  cannot be opened. Only a damaged file is moved aside (`.broken`), because no later attempt can read it.
- An `OutOfMemoryError` while events move from the queue to the writer may lose some, and nobody can tell which. The
  writer goes on, but nothing counts as saved until a restart (`WriterFailures.damaged`).
- Checked on Paper 1.21.1 and 26.3: a rollback, restore and undo were refused with the world unchanged while another
  process held `BEGIN IMMEDIATE`, and while the disk was full; the rollback worked 2 s after there was space again. On
  26.3 with MariaDB 11.4 the same held for a read lock and for a paused server.
- A disk is full without root rights through an `LD_PRELOAD` library that makes `pwrite64`, `write` and `fallocate`
  fail with `ENOSPC` for files that would grow under one folder while a flag file exists. A `tmpfs` needs `unshare`,
  which this host refuses.
- With a full disk at shutdown, or a spool folder that takes no files, the database gets the events until
  `writer.shutdown-timeout-seconds` is over. What is left then can be kept nowhere: it is lost, and the log says how many
  events that were. Checked on Paper with the folder set to read-only, a timeout of 1 s and four million edited blocks.
- What waits at shutdown is spooled file by file (`ShutdownSpool`, 2026-12-29). It was taken from the queue at once
  before: four million edited blocks became as many events (1.5 GB of heap, sorted as one list, G1 humongous
  allocations). Seen on Paper 1.21.1 with FastAsyncWorldEdit, 2 GB of heap and an edit of 4,194,304 blocks: with a
  timeout of 1 s only 193,840 were stored and no file was written. With the default of 15 s `onDisable` gave up after
  20 s and the last file was done after 24 s, so everything was there after a restart, but only because the process
  lived that long.
  Synthetic, the real `EventWriter` on SQLite, 2 GB of heap, 4,194,304 edited blocks and 1,000 other events, a timeout of
  1 s: 2,400,326 of them missing after 6.0 s before, none missing after 3 to 4 s now (79 files, 397 MB). With 999,000
  other events behind the edit 4,968,153 were missing before, none now after 4.2 s.
- What a spool file costs is mostly its `fsync`, so few large files beat many small ones, and two threads keep the disk
  busy while the next file is numbered. A queue entry of an edit takes a few bytes a block, an event over 100.
- A slow disk counts by the file, not by the event: with half a second a file, a marker behind an edit waits for the two
  files that are being written and for the one begun before it. Dividing the time by the events so far hides that.
- With two processors shared with two busy loops the same edit is too much for 1 s + 5 s: 0.3 to 2.5 million blocks were
  left out, counted exactly, and no other event. A stopping server runs this code for the first time, so most of its
  1 µs of processor time an event is not the code itself. Tried without a gain that stands out of the noise: sorting by
  numbers instead of comparing events, copying the repeated fields of a spool file, and compressing it with zstd (a
  fiftieth of the bytes). More of `writer.shutdown-timeout-seconds` is what helps such a host.
- The tests run with 512 MB of heap. A test that keeps a million events fails there; look at the spool a file at a time.
- Events of an outage go to spool files, not to a second database (2026-12-28; design in `docs/architecture.md`,
  "Database outages"). Measured in batches of 2,000 events, 200,000 in all, three runs, ext4: the real `EventStore` on a
  SQLite file 44,642, 51,358 and 54,471 events/s at 345 B an event, the spool codec with an `fsync` a file 232,250,
  271,631 and 396,741 events/s at 187 B an event. SQLite as the fallback would also need the replay the files have.
- The spool writes through a `FileOutputStream` and `getFD().sync()`, not a `FileChannel`: an interrupted thread closes
  a channel, and the writer is interrupted when it does not stop in time.
- A successful read must not end an outage, or the failure count: a full disk answers `SELECT MAX(id)` between two
  failed writes, and `/hawkeye status` would show a new "since" every time (`EventWriter.accept`).
- A spool file the database refuses for what is in it ("poison") looks like an outage when it is the only thing tried.
  So an outage tries the file tried least, and only a refusal right after another write succeeded counts against the
  file.
- An event could be in the event table and in the archive at once (until 2026-12-30): a spool file that was stored but not
  deleted, or a batch sent again after a lost answer, only met the ids of the event table. The second copy was not
  rolled back, so a rollback gave its items back again; `ArchivingServerDatabaseIntegrationTest` shows it on the three
  engines with a batch that is sent while its rows are being packed. Asking the archive before the insert is not enough:
  the insert waits for the packing and then finds no row. Asking after it, in the same transaction, is.
- "Not found in the archive" and "could not look" are two answers (fixed 2026-12-30). When all events were in the event
  table and none in the segments that could be read, a rollback skipped the archive, although a purge had just replaced
  the segment with their second copies: one copy was marked, the other not. `FlagTargets.mayBeArchived` keeps them
  apart. The number `setRolledBack` returns is an upper bound: with one event stored twice and another one purged it
  says 2.
- A spool file without events is valid (`EventSpool.write(List.of())`), and what stores a file in parts must end one
  that has nothing left. The writer read such a file over and over, and every rollback waited for it (until 2026-12-30).
- Tests make the disk refuse without file permissions, which mean nothing to root: a file in the place of the spool
  folder refuses writing, a folder in the place of a spool file refuses reading, and a folder with content named
  `*.spool.tmp` makes the look at the whole spool fail (`EventWriterOutageTest`).
- A part of a large spool file whose answer came late was stored again from its start (until 2026-12-30). When every
  attempt took longer than the writer's patience, the file never ended.
- In a test on SQLite a lock (`BEGIN IMMEDIATE`) stops a new writer at `newestId` already. A trigger that is slow for one
  event makes the answer to its batch late (`EventWriterOutageTest`).
- Known and not solved: with no room for spool files (`max-spool-megabytes` reached or 0, a nearly full disk), one event
  the database refuses holds up the batches in memory, as it did before there were such files. A restart moves the batch
  to a spool file, which waits alone.
- `Connection.setNetworkTimeout` is a socket read timeout in Connector/J and pgJDBC: it ends the connection, not only the
  statement. HikariCP sets its own value back when the connection returns to the pool, so only work that asks for it has
  it (`Database.answeringWithin`): the writer, rollback flags and housekeeping (leases, heartbeat, network jobs, global
  settings). Lookups, purges, archiving and migrations have none, because a long statement is normal there.
  `ServerDatabaseIntegrationTest` cuts a connection with a proxy that goes silent. It limits reads only: a batch larger
  than the socket's send buffer blocks in `write` until the system gives up.
- A network timeout alone does not bound `onDisable`: borrowing a connection, a second statement and a partly sent batch
  each wait again. So work that a stopping server does with the database runs on a daemon thread that `onDisable` joins
  for a fixed time (`HawkeyeExecutors.within`). Anything on `Hawkeye-Maintenance` can be held up by a silent database for
  a minute per statement; what must stay on time is started from `HawkeyeExecutors.timer()`, which never does the work.
- A header's arrays do not follow from one another, so `SegmentCache` asks the header itself (`SegmentHeader.weight`).
  Weighed by its chunks and units alone, a segment of 16,384 sessions counted 640 bytes, with an actor and a region for
  each row, 320 KiB: 16 MiB held 26,000 of them instead of 51.
- A view with a time limit is another `Database` object for the same pool. `Database.equals` compares the pool, or every
  cache keyed by database (`SegmentCache`) would hold each entry once per view.
- PostgreSQL does not notice that a client is gone while its statement waits for a lock
  (`client_connection_check_interval` is off by default). 110 inserts given up one after another against a locked table
  ended in `FATAL: sorry, too many clients already` (18.6). So the writer's transactions set `statement_timeout` to three
  quarters of the network timeout, with `SET LOCAL`: a session setting would reach other clients through PgBouncer. MariaDB
  11.4 ends such a session by itself, with `LOCK TABLES … WRITE` and with `FLUSH TABLES WITH READ LOCK`.
- MySQL 8.4 does not either (2026-12-29): an insert into a table under `LOCK TABLES … WRITE` still waited five seconds
  after its client had closed the connection, and `lock_wait_timeout` is a year by default. `max_execution_time` ends
  only `SELECT`, and there is no `SET LOCAL`. So `Database.answeringWithin` lowers the session's `lock_wait_timeout` and
  `innodb_lock_wait_timeout` around a transaction and around work in auto-commit mode (new dictionary names, leases),
  never raises one, and sets both back before the pool gets the connection. If that fails the pool drops the connection.
  User variables of the session hold the values meanwhile, so it costs two short statements each time (0.35 ms on the
  same machine, otherwise two round trips for a batch of the writer). `EventStore.write` looks its names up in the
  cache before it borrows a connection for them, or a batch without a new name would pay for that twice: 4.3 instead of
  4.7 ms for 100 events on MySQL and 2.6 instead of 3.0 ms on MariaDB (medians of 15 rounds of 200 batches).
  Both engines apply the opening `SET` as a whole or not at all, and refuse to set a timeout to `NULL`. So when it
  fails, setting the timeouts back fails too and the pool drops the connection; the session was never changed.
  PostgreSQL has a limit in transactions only: a dictionary insert there that waits for a lock keeps its connection
  until the lock is free. What comes again every minute or oftener would take all connections that way, so
  `Database.housekeeping` runs its reads there in a transaction too (leases, network jobs, global settings, rollback
  flags), with `READ COMMITTED` whatever the server's default is ([multi-instance](multi-instance.md)).
  `EventStore.setRolledBack` looks its events up in the archive before its transaction, so
  `Database.answeringWithin` alone left a session waiting at a locked `segment` table with every retry. The same look
  before `EventStore.writeAgain` is therefore a transaction on PostgreSQL, which costs two round trips and only batches
  that were sent before (`RollbackFlagsIntegrationTest` holds the lock for both).
- One `INSERT` of several rows is atomic in InnoDB without a transaction, so `EventStore.write` stores a batch that fits
  one statement (`EventRepository.fitsOneStatement`, the rule `insert` itself splits by) in auto-commit mode on MySQL
  and MariaDB. JDBC's transaction costs three more round trips there, as `setAutoCommit(false)`, `commit()` and
  `setAutoCommit(true)` are statements. 100 events took 3.5 instead of 4.0 ms on MySQL 8.4 and 2.1 instead of 2.7 ms on
  MariaDB 11.4 on the same machine (medians of 9 rounds of 200 batches, 2026-12-29); more over a network. A batch of
  several statements keeps its transaction however few events it has, and so does every batch on PostgreSQL, where its
  `SET LOCAL statement_timeout` needs one, and on SQLite (`BEGIN IMMEDIATE`).
- A statement that ends with a timeout or a lost connection may have been committed. Look for what it did before
  repeating it, and make it say who did it: `job.result` holds the claim of the run that applies the job. It may also be
  committed later, after the server that sent it was restarted under the same name: a cutoff by time or a holder's name
  does not tell the two apart, the claim and the lease's `expires` do. A trigger with
  `RAISE(FAIL)` after an update on SQLite reproduces it: the row stays changed and the statement fails.
- Connector/J and pgJDBC receive the whole result of a statement before the first row (no fetch size is set), so
  stopping early in Java saves nothing. An archiving pass with 96 MiB of payloads waiting and a budget of 4 MiB allocated
  102 MiB on MySQL and MariaDB and 204 MiB on PostgreSQL, against 4 MiB on SQLite. `EventRepository.oldestForArchive`
  gives each payload of a page an equal share of what is left and gets only the length of a larger one, which is safe
  whatever commits meanwhile: asking for the lengths in a statement before would let a large event that commits in
  between come along. The larger payloads that still fit are read by id, 500 a statement, so nothing comes twice. A row
  can be purged between the two statements; the read then goes on from there, and after three misses in a row the pass
  is left to the next run. A page is sized so that payloads of up to four times the usual length stay below their share.
- What that costs, for one pass over 262,144 waiting events (medians in ms, builds in turn in one JVM on a busy machine,
  so only a row compares; "sums" is the build before, which read pages below a large payload with an uncorrelated
  subquery that added the lengths up, and threw away what came after the first payload above its share):

  | Payloads | Engine | no check | sums | by id |
  |---|---|---|---|---|
  | 5% of 300 bytes | MySQL | 327 | 366 | 346 |
  | | MariaDB | 351 | 418 | 412 |
  | | PostgreSQL | 327 | 363 | 360 |
  | and 1% of 2 to 6 KB | MySQL | 351 | 404 | 400 |
  | | MariaDB | 353 | 429 | 456 |
  | and 0.02% of 100 KB | MySQL | 317 | 559 | 414 |
  | | MariaDB | 335 | 464 | 424 |
  | | PostgreSQL | 478 | 562 | 548 |

  The rest is the price of the check itself: `CASE WHEN LENGTH(data) <= ?` for every row, and one round trip a page.
  Where payloads fill the budget (5 to 7 KB each) the check saves far more than it costs: 564, 351 and 492 ms against
  885, 551 and 1,766 ms. Sending the length of a withheld payload in place of the flags instead of in a column of its
  own took 80 ms longer on MariaDB. Streaming (`setFetchSize`) was faster on MariaDB, but a result given up halfway has
  to be received to its end before the connection can be used again.
- InnoDB reads pages of the primary key faster upwards than downwards: 200,000 hot events in pages of 5,000 took 248
  against 270 ms on MySQL and 305 against 319 ms on MariaDB, and `EventStore.findAll` 7 to 8% less on both.
  PostgreSQL and SQLite do not care. So `EventStore.hotEach` reads up to the newest id there was at its start. The
  length check costs the other 10% (224 ms on MySQL with plain `data`); `LEFT(data, n)` with the length costs the same
  as `CASE` (2026-12-29).
- `SUM(LENGTH(data))` over a subquery that selects `data` makes the engines copy every payload. Over 250,000 rows it took
  230 ms on MySQL and 246 ms on MariaDB, against 107 and 82 ms with `LENGTH` directly on the table and no `LIMIT`
  (`EventRepository.payloadAtLeast`, which the archiver asks every minute).
- A page of a hot area by id sorts all rows of the area (`USE TEMP B-TREE FOR ORDER BY`), so reading a large area page
  by page is quadratic. 139,387 of 200,000 hot events within a radius of 250 took 5,065 ms on SQLite by id and 460 ms
  with the rest read by position (2026-12-29). MySQL went from 582 to 512 ms, PostgreSQL from 668 to 521 ms and MariaDB
  stayed at 679 ms. `EventSqlPlanTest` pins the plan of such a page on SQLite only. `EXPLAIN` on the servers for the
  chunk columns of a radius of 160 in one chunk row: MySQL and MariaDB read a range of the index on `(world, pos)` and
  need no sort; PostgreSQL reads it as a bitmap and sorts what the range holds, for every page of it.
- Segment ids tell what was packed after a moment only within one writer: an identity column gives ids out before the
  commit. While an import stores segments, one that got its id earlier can commit after a larger one was seen, and then
  `EventStore.count` can count its events twice, and `SegmentReader.readAll` can miss it when it replaces a purged one.
  Accepted: it needs an import, the archiver or a purge, and a read within the same milliseconds.
- SQLite does not use the index on a `BINARY` column for `LIKE`, which ignores case there and nowhere else. The block
  states of a type are a range instead, from `key[` to before `key\`, exact because every engine compares the names by
  code point (`DictionaryRepository.typeIdsOf`).
- Real server, 2026-12-28 (Paper 1.21.1, FastAsyncWorldEdit `//set` of 16,384 blocks a step, MariaDB 11.4): the
  database killed and the server then killed with `SIGKILL`; a start without the database; the database frozen for 87 s
  (`SIGSTOP`); an outage, a normal stop and a start. All 147,456 events were stored, each once, and a rollback of all of
  them left the area empty. The build before lost the 16,384 events of the first step. A killed MariaDB is noticed
  only after `storage.connection-timeout-millis` (10 s), the time HikariCP looks for a connection.

## Generic plans on PostgreSQL (verified 2026-12-29, PostgreSQL 16, pgJDBC 42.7)

- After about ten runs on one connection PostgreSQL plans a statement without its values. `id BETWEEN $1 AND $2` then
  looks selective, so a count walks the primary key through the whole table. Exact counts of 200,000 evenly spread hot
  events, warm, before and with `Sql.planForValues`: radius 5: 3.1 and 3.9 ms, 25: 62 and 5.5, 100: 94 and 31, 250: 200
  and 89. Counts of everything went from 90 to 42 ms, of one action from 69 to 40, of one block type from 59 to 35.
- Planning costs up to 1.4 ms, which a count of one player or one block does not get back (4.5 to 6.0 and 1.7 to 2.1
  ms), so those stay prepared (`EventFilter.seeksOneIndex`).
- Never do the same for pages. Radius 100, page of 10: 1.4 ms with the general plan, 32 ms planned for its values. Every
  event in pages of 5,000: 523 against 1,489 ms, because each page becomes a scan of the table and a sort. An area of
  radius 25 would gain (94 to 18 ms), radius 100 and 250 lose 24 and 41%.
- `PGStatement.setPrepareThreshold` holds for one statement object, so nothing leaks to other statements or to the next
  user of the connection. It cannot tell a default 5 from one the operator set, so `DatabaseFactory` looks at the names
  of the parameters.

## How full a database server's disk is (verified 2026-12-28)

Hawkeye's design is in `docs/architecture.md`, "Disk monitor"; the setup for operators is on the wiki page "Disk space".

- MariaDB 11.4: the `DISKS` plugin ships with the server but is not active (`INSTALL SONAME 'disks'`). A user without
  the `FILE` privilege gets no rows and no error. A view with `SQL SECURITY DEFINER` works for a user without it. The
  numbers are KiB.
- MySQL 8.4 has nothing like it. `@@hostname` and `@@datadir` can be read by everybody.
- PostgreSQL 17 has no figure either, and hides `data_directory` from a user without `pg_read_all_settings`: `pg_settings`
  leaves the row out. A `SECURITY DEFINER` function of a superuser can run `df` through `COPY ... FROM PROGRAM` for a user
  without rights, any number of times on one connection. The `system_stats` extension was only read about, never run here.
- In a container the file system is the host's, so a panel's disk limit is not seen.

## Archive format 3 (verified 2026-12-10)

- `SegmentRepackBenchmark` (opt-in: `HAWKEYE_BENCH_REPACK=<hawkeye.db>`, opened read-only;
  `HAWKEYE_BENCH_REPACK_SEGMENTS`, 10 by default; `HAWKEYE_BENCH_REPACK_OUT=<folder>`) decodes a stratified
  sample of a kept database's segments, encodes their rows again with the running build and prints the bytes of
  every part and the encode, decode and match times. It compiles against the format 2 build too, so two builds
  compare on the same rows. Re-encoding keeps the stored payload bytes (a deflated text row stays deflated).
- Measured against commit eb3967c (format 2), 20 of the replay database's 5,337 segments (5,242,880 events) and
  4 of the 10 million item-event database's 38 (1,048,576 events), bytes exact, times the median of three
  alternating runs a side at load 3-7:

  | | replay format 2 | replay format 3 | item format 2 | item format 3 |
  |---|---:|---:|---:|---:|
  | header | 82,470 | 29,934 | 1,444,879 | 129,709 |
  | time frame | 1,604,611 | 1,604,606 | 2,548,896 | 2,137,714 |
  | unit scalars | 2,949,346 | 2,375,191 | 5,288,929 | 4,767,972 |
  | unit payloads | 1,576,044 | 1,575,602 | 6,525,728 | 6,525,536 |
  | total (B/event) | 6,230,401 (1.188) | 5,603,189 (1.069) | 15,811,399 (15.08) | 13,563,885 (12.94) |
  | encode, one thread | 52.2 s | 43.1 s | 257 s | 283 s |
  | decode every row | 2,372 ms | 2,233 ms | 2,365 ms | 2,179 ms |
  | shared frames | 96 ms | 96 ms | 54 ms | 39 ms |
  | match: busy block / chunks around it | 24 / 59 ms | 14 / 33 ms | 8.0 / 7.8 ms | 7.7 / 7.1 ms |
  | match: actor / action / both | 144 / 136 / 152 ms | 104 / 101 / 90 ms | 56 / 58 / 65 ms | 44 / 44 / 36 ms |

  The item encode is zstd 19 over about 50 MB of payloads a segment (the same bytes in both formats); its run
  medians moved between 0.93x and 1.10x of format 2 over five sets of runs, so no claim either way.
  `StorageFootprintTest` (60,000 random block events): archived 4.7 -> 4.4 bytes per event, hot unchanged.
- Where the bytes went: a busy block's rows repeat their place (77-86% of placed replay rows repeat the row
  before), so places are stored once per run; units averaging at least eight rows a tuple store (actor, action,
  subject, secondary, amount 0/1/other) once in a table; scattered rows' times are byte-plane offsets (deltas of
  random slots compress worse); the header is one zstd 9 frame (item-heavy headers were 9% of that archive).
- Tried and left out (measured on the same samples): grouping a unit's payloads by (action, subject) saved 3% of
  replay payload bytes and none on items, and made building rows in stored order 1.3-1.5x slower
  (`SegmentCodecBenchmark`: the payload frame is read out of order); keeping the time column's steps back apart
  saved 0.5% of replay time bytes and decoded slower than plain zig-zag deltas; a tuple table for units with up
  to one tuple per two rows wrote two-byte varint indexes that made matching slower than format 2 (the indexes
  are now one or two byte planes and the table needs eight rows a tuple). zstd frames without the content size
  decode at the same speed as with it (0.5 ms for a 280 KB time frame either way) and save 3 bytes a frame.
- `SegmentCodecBenchmark` (synthetic, 262,144 events, most units without runs or a table) at the same commits:
  encoding with zstd 4.60 -> 4.46 s, decoding every row 300 -> 293 ms, matching within the noise, except "match
  and count: busiest block" (a chat position: one unplaced and one placed unit), 2.4 -> 3.5 ms in every set of
  runs, which a same-JVM comparison of the two formats on those units does not reproduce (1.4-1.7 ms both).
- `ArchiveReadBenchmark` (8 segments and 100,000 hot rows on SQLite, a database written by each build): every
  lookup, page and count within the run-to-run noise (0.82-1.18x, single runs up to 2x apart); counts of
  everything 0.93x, block breaks 0.96-1.01x, name searches 0.99-1.03x.
- Rolled-back flags as runs: a rollback of 50,000 neighbouring rows is a few bytes instead of 50,000
  (`FlagOrdinalsTest`).

## SQLite space (verified 2026-12-06, sqlite-jdbc 3.54.1.0)

- SQLite never gives freed pages back with `auto_vacuum=NONE` (the default of a file created without it): a
  client's archiver stalled (`SQLITE_BUSY_SNAPSHOT`), the hot table grew past 100 GB, and after the backlog was
  packed the 136 GB file was 101 GB free pages. `PRAGMA auto_vacuum=INCREMENTAL` plus `VACUUM` converts an
  existing WAL database; `PRAGMA incremental_vacuum` does nothing while the mode is 0.
- `PRAGMA incremental_vacuum(N)` frees one page per step. sqlite-jdbc: `Statement.execute` steps it once (one
  page, returns `false`), `executeUpdate` steps it to the end (N pages), `executeQuery` throws "query does not
  return ResultSet" (`SqliteSpaceTest`).
- After `VACUUM` the main file shrinks only at a checkpoint no reader blocks; `wal_checkpoint(TRUNCATE)` then
  also empties the WAL. `Database.exclusive` keeps Hawkeye's own readers out meanwhile.
- `PRAGMA temp_store_directory` works in sqlite-jdbc 3.54.1.0: `VACUUM`'s temporary file (`etilqs_*`, unlinked
  at once, visible in `/proc/self/fd`) is created in the folder it names (`SqliteSpaceTest`). It is
  process-wide for that copy of the native library, so `SqliteSpace.compact` sets it back to `''`.
- `Statement.cancel()` interrupts a running `VACUUM` (`SQLITE_INTERRUPT`); SQLite rolls it back and
  `auto_vacuum` stays 0 (`SqliteSpaceTest`).
- `journal_size_limit` is a sqlite-jdbc connection property (`SQLiteConfig`); a Hikari data source property sets
  it on every pooled connection (`DatabaseFactoryTest`).
- `cache_size` and `wal_autocheckpoint` are such properties too; sqlite-jdbc ignores a name it does not know. With
  SQLite's defaults (2 MiB, 1,000 pages) a batch of 2,000 events with 1 KB of item data spilled its pages in the middle
  of the transaction, and nearly every commit checkpointed. `temp_store=MEMORY` must stay unset: `VACUUM` would
  build its copy of the database in memory instead of in `temp_store_directory`.
- Timing on this host: `VACUUM` of a 60 MB file with 6 MB live took 0.6 s; the tests' 25-40 MB files take
  0.1-0.3 s. `@TempDir` is under the RAM-backed `/tmp` here, so the space tests stay at tens of MB.

- Archiving used to fail the same way on every pass when one batch could not be encoded (each pass reads the
  same oldest rows again): a zstd exception, a payload frame above `Compression.MAX_RAW_BYTES` (16,384 rows of
  over 4 KB of `data`), a row failing `SegmentEncoder.validate`. `ArchiveResilienceTest` covers the payload budget
  and a row poisoned by SQL (`amount = -5`); `CompressionTest` the zstd fallback through the `Compression.zstd`
  seam. `LENGTH(data)` in the `due` check keeps a young batch that only the budget fills from waiting 24 h.
