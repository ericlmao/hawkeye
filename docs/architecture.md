# Hawkeye architecture

Hawkeye records what happens to a Paper/Folia world (blocks, containers, items, kills, signs, chat,
commands, sessions) and lets staff look it up, inspect blocks, roll changes back and restore them,
on one server or across a network of servers. This document is the design contract: the storage
format, the threading model and the multi-server protocol. Code follows it; change it in the same
commit as the code.

## Goals, measured against CoreProtect

| Concern | CoreProtect (PlayPro + the ericlmao fork) | Hawkeye |
|---|---|---|
| Code structure | Static state (`ConfigHandler` has 132 public statics), classes of 1,000-3,900 lines, hand-parsed commands, raw `Thread`s | Spring beans with constructor injection, layered packages checked by ArchUnit, Cloud 2 annotation commands, owned executors, no class near 1,000 lines |
| Row size | `time int` (overflows 2038), separate x/y/z, `rowid`, 3+ B-tree indexes per table | One 64-bit id carries the second, the server and the rank in that second; one 64-bit packed position; two secondary indexes |
| Old data | The fork packs cold SQLite data into segments; MySQL and the other engines keep full rows | Every engine packs settled events into immutable segments of 262,144 events (archive format 3) read by byte range. A real history of 1.40 billion events that takes 3.40 GB in the fork's SQLite database takes 1.52 GB in Hawkeye's: 1.09 bytes per event against 2.43 (`ReplayBenchmark`) |
| Storage engines | Four engines and four query builders (DuckDB, ClickHouse, SQLite segments, MySQL) | One schema, one query builder, three dialects (SQLite, MySQL/MariaDB, PostgreSQL) behind a small `Dialect` seam |
| Multi-server | One writer per database; id allocation is an in-memory counter that races under several writers | Ids are generated locally and never collide; dictionaries are insert-or-get against unique keys; any number of servers share one database |
| Sharding | None | Each server writes to its home shard; network lookups fan out to every shard and merge by id |
| Network operations | None | Durable network jobs (rollback/restore on other servers) with a Redis or database-polling bus |
| Freshness | Lookups miss events still in the 500 ms queue | Every lookup first flushes the local queue (read-your-writes) |
| Durability | Queue lost on crash or database outage | Events of an outage are kept in files on disk within seconds and stored once the database works again; a crash or a stop in between does not lose them. Rollbacks wait for them: none runs while an event is not stored |

## Storage format

### Event id (`util.event.EventIds`)

Every event has a 64-bit id, issued on the server that captured it, without a database round trip:

```
 63      62 ............................ 22   21 ........ 12   11 ........ 0
 [0]     [ milliseconds since 2025-01-01Z ]   [ node id    ]   [ sequence  ]
          41 bits (until 2094)                 10 bits          12 bits
```

- The id is the primary key and the time column at once: a time window is an id range
  (`EventIds.floor(t)` .. `EventIds.ceiling(t)`), and `ORDER BY id DESC` is newest-first.
- The node id is the server's registration number in its shard (`hawkeye_server`, 1..1023), so two
  servers never produce the same id, and ids from all servers interleave by time.
- **The one-second grid.** Capture only stamps events (`[time][sequence]`, capture order). The writer
  (`core.queue.id.IdAssigner`) buffers them by second (their *slot*) until the second has closed (plus
  250 ms of grace), sorts each slot's events in `util.event.EventOrder` and numbers them 0, 1, 2, ... (their
  *rank*). The rank fills the sequence bits and then the millisecond bits, so an id is
  `slot * 1000 ms + rank` and is never more than a second off; a slot holds 4,096,000 events.
- **The order inside a second.** Events about a player rather than a place (chat, commands, books,
  game modes, sessions, inventory snapshots; action codes 40..59) come first, in capture order; every
  other event follows by world name, packed position and capture order. The archive stores rows in
  exactly this order, so it rebuilds every rank from the stored rows and never stores one. Changes to
  one block keep their order, and a conversation reads in order.
- Late events of a slot continue its numbering (the counters of the last 120 slots are kept); the
  writer starts after the newest stored slot on restart, so no id is ever issued twice.
- **Hopper moves.** Before numbering, the writer adds up what hoppers and droppers move (`core.queue.event.MoveMerger`).
  A transfer is a withdrawal at the source followed by an equal deposit at the destination; queued one after the other,
  the two are held as one sum (the writer does not cut a backlog between them). For up to `logging.hopper-merge-seconds`
  (60) after the first one, equal transfers (mover, both blocks, item with its data) are one withdrawal and one deposit
  with their amounts added, at most what one slot holds of the item (`util.serialize.StackSizes`, never more than 64),
  because a rollback makes an event whole or not at all. Sums that share a block form a line (a chest, the hopper below
  it, the chest that one fills). A line is released as one and all its events get the stamp of its last move, so they
  are often late events of their second, and a time limit takes the line or leaves it. A line is released when one of
  its sums is old enough or full, before any other event at one of its blocks, and before an event that is no container
  transaction at a block beside one (the other half of a double chest), so a break or a player's transaction keeps its
  place among the moves. In front of an event that was stamped before the line's last move and queued after it (an
  edit), a line whose sums all began earlier gets the stamp just before the event's, so the break of a container stays
  behind what was moved into it. A flush (every lookup and rollback on this server) and shutdown release everything;
  another server sees a held move only once it is released. Held moves count as queued. A crash loses what is held.

### Packed position (`util.position.BlockPositions`)

```
 63 ............ 42   41 ............ 20   19 .. 16   15 .. 12   11 ...... 0
 [ chunk x, signed ]  [ chunk z + 2^21 ]   [ x & 15 ]  [ z & 15 ]  [ y + 2048 ]
       22 bits             22 bits           4 bits      4 bits      12 bits
```

- Covers the whole world border (±33.5 million blocks) and y from -2048 to 2047.
- Chunk-major ordering: every block of a chunk column is one contiguous range, and a run of chunks
  with the same chunk x is also one contiguous range. A radius lookup is therefore
  `2 * ceil(r / 16) + 1` index range scans (3 for r = 10, 15 for r = 100), not a scan of the x slab.
- An exact block lookup is one index seek on `(world, pos)`.

### Tables

All tables carry the configured prefix (default `hawkeye_`).

| Table | Columns | Keys |
|---|---|---|
| `schema` | `version` | Migration bookkeeping (`core.sql.Migrations`) |
| `server` | `id SMALLINT`, `name`, `scope`, `last_seen` (0 for an import or dev node) | PK `id`, unique `name` |
| `world` | `id INT`, `scope`, `name` | unique `(scope, name)` |
| `actor` | `id INT`, `kind`, `key`, `name`, `name_lower` | unique `key`, index `name_lower` |
| `type` | `id INT`, `value` | unique `value` |
| `event` | `id BIGINT`, `world INT`, `pos BIGINT`, `actor INT`, `action SMALLINT`, `subject INT`, `secondary INT NULL`, `amount INT NULL`, `flags SMALLINT`, `data BLOB NULL` | PK `id`, index `(world, pos)`, index `(actor)` |
| `job` | network jobs (see below) | PK `id`, index `(target, status)` |
| `lease` | `name`, `holder`, `expires` | PK `name` |
| `segment` | `id` (auto-increment, never reused), `first_id BIGINT`, `last_id BIGINT`, `events INT`, `header` (small blob), `body` (SQLite `BLOB`, MySQL `LONGBLOB`, PostgreSQL `BYTEA` stored `EXTERNAL`) | PK `id`, indexes `(last_id, id, first_id)` (reading order, and covering for every segment's id range) and `(first_id)` |
| `segment_flag` | `segment`, `ordinals` (blob: ascending ordinals of the rolled-back rows as delta varints, or, when smaller, a 0 byte and then runs: `core.repository.archive.FlagOrdinals`) | PK `segment` |
| `region_segment` | `world INT`, `region BIGINT`, `newest BIGINT`, `body` (a compressed frame) | PK `(world, region)`, index `(newest)` |
| `block_segment` | `world INT`, `chunk BIGINT`, `newest BIGINT`, `body` (a compressed frame) | PK `(world, chunk)`, index `(newest)` |
| `actor_segment` | `actor INT`, `newest BIGINT`, `body` (raw `IdRuns` bytes) | PK `actor`, index `(newest)` |
| `text_segment` | `gram BIGINT`, `newest BIGINT`, `body` (`TextRow`: segment ids and sparse unit masks) | PK `gram`, index `(newest)` |
| `segment_index` | `id` (1: places and actors, 2: item texts), `indexed_from BIGINT` | PK `id` |
| `import_state` | `source` (up to 191 characters), `revision BIGINT`, `state` (text; MySQL `MEDIUMTEXT`), `updated BIGINT` | PK `source` |
| `data_migration` | `name` (up to 64 characters), `phase INT` (0 hot table, 1 segments, 2 done), `bound BIGINT` (the largest segment id to rewrite), `next_segment BIGINT` | PK `name` |
| `setting` | `name` (up to 191 characters: `logging.chat`, `commands.root-aliases`), `value` (one line of YAML; MySQL `MEDIUMTEXT`), `updated BIGINT`, `updated_by` (up to 64 characters: a server or player name) | PK `name` |

- **Dictionaries.** Worlds, actors and types are interned to small integers. `type` holds every
  namespaced value an event refers to: block states (`minecraft:oak_stairs[facing=east,...]`), item
  materials (`minecraft:diamond`) and entity types (`minecraft:zombie`); the action says which.
  Dictionary rows are immutable, so every server caches them forever and no invalidation traffic
  exists. A new value is `INSERT ... ON CONFLICT DO NOTHING` followed by a select, which is safe
  with any number of concurrent writers. A batch whose names are all in the cache borrows no connection for them.
- **World scope.** A world is keyed by `(scope, name)`. The scope defaults to the server name, so
  `world` on `survival` and `world` on `creative` are different worlds. Servers that share world
  files (MultiPaper) configure the same scope.
- **Actors.** Players are keyed by UUID (`kind = PLAYER`) and keep their latest name; non-player
  causes are keyed by a `#name` (`#tnt`, `#creeper`, `#fire`, `#water`, `#piston`, ...). Imported
  history creates missing actors but never renames a known one (`ActorRepository.internKeepingNames`):
  the source's name of a player may be older than the one the live writer has seen.
- **`subject` / `secondary`.** For block actions `subject` is the block the action is about (the
  broken block for a break, the placed block for a place) and `secondary` is the other side of the
  change (the block left behind after a break, the block replaced by a place). Rollback restores
  `subject` for a break and `secondary` for a place; restore does the opposite. For item actions
  `subject` is the material and `amount` the count; for kills it is the entity type. Container
  actions 10 and 11 (a container block or an entity carrying one) are reversible; 12 and 13 (an ender
  chest, a plugin's inventory, another player's inventory: recorded where the player stood) are
  history only, so a rollback never changes the world for them. Actions 10 and 11 recorded since
  `ct:` keep the container block's type in `secondary` (`capture.container.ContainerTypes`: the block at
  the transaction's location when it has a block entity, asked once per material); `ct:` filters on it.
  Older builds never read `secondary` for these actions, so no schema or format changed. Earlier history,
  imported history and entity containers have none.
- **`flags`.** Bit 0: rolled back. Archived events keep it in `segment_flag` instead. An event can be
  written already rolled back (`PendingEvent.rolledBack`: imported history whose source had undone it).
- **`data`.** An optional payload, tagged by its first byte (`util.codec.PayloadCodec`): text (chat,
  commands), sign sides (before and after; a broken or placed sign's dye, glow and wax follow them), an item (only
  when the item has components), what a broken or placed block held (its slots, then its own data, see
  [Block data](#block-data)), an entity (for kill and removal rollback), or a player inventory
  snapshot (tag 7: a detail text such as where a teleport went or the death message, then the
  non-empty slots by `PlayerInventory#getContents()` index, 41 for the cursor; `amount` holds the item
  count), or a virtual container item (tag 8: the inventory's label, then the item's raw NBT as the
  rest of the body, empty for a plain stack), or who an entity event was about (tag 9: UUID as two longs,
  name, maximum health as double bits, 0 when unknown), kept only for a player or an entity with a custom name
  that has no entity snapshot (a killed player, a named mob leashed or killed without `restore-entities`; a
  snapshot's own `CustomName` and attributes are read at lookup time instead). Items and entities are
  the NBT of Paper's version-safe serialization (it carries the data version, so the server's data
  fixers upgrade old rows), stored uncompressed (`util.serialize.ItemBytes`, `util.serialize.EntityBytes`) so the archive,
  which compresses many rows together, finds what repeats between snapshots; rows in Paper's own gzip
  form (from earlier builds) read the same. Entity snapshots are normalized first
  (`util.serialize.EntitySnapshots`): what a respawn resets, re-rolls or takes from the event row is stripped.
  No payload is compressed by itself: the archive compresses many rows together, which finds what repeats
  between texts and signs too. Rows of earlier builds may hold text and sign bodies of 128 bytes or more
  deflated (tag bit `0x80`); they read the same.

### Archive

The `event` table is the hot tier: every row individually indexed, cheap to insert and to flag. The
cold tier is `segment`: immutable segments of archive format 3 (`core.storage.segment`), written
by `core.storage.archive.Archive` under the `archive` lease (one server per shard). Segments of format 2,
written by builds before schema version 9, stay as they are and are read forever: the header's first byte
names the format, and every decoder keeps both layouts. Nothing converts them; a purge or a kill-victim
rewrite of one writes format 3.

- **Packing.** Every `archive.interval-minutes` (1) a run packs the `archive.segment-events` (262,144)
  oldest hot events that are older than `archive.settle-seconds` (60) into one segment and deletes
  them from `event`, and repeats until nothing is packed. Fewer events are packed only once the oldest
  is older than `archive.after-hours` (24), so a quiet server is archived too, in smaller segments. A
  segment holds any worlds and servers; segments are time slices whose id ranges can overlap (a late
  event is packed after its neighbours). A pass reads the rows in auto-commit mode without a lock,
  encodes them with no connection borrowed (`Archive.prepareCompaction`, `Archive.prepare`), and then
  runs one short transaction (`Archive.commitCompaction`): it locks the hot rows in the packed id range
  (`FOR UPDATE` on MySQL and PostgreSQL) and checks that every packed row is still there with the same
  `flags` and has not been given a payload (the kill victims below), then deletes the rows and stores the
  segment. A row written into the range after the read is not in the segment and stays hot. Without such a row
  one statement deletes the whole id range, otherwise the rows go by id; if PostgreSQL let one in after the
  check, more rows go than were packed and
  the transaction is undone. The rows go before the segment is stored, so that such an event has little time to come
  between and the segment index is locked for less of the transaction. When a packed row was deleted or flagged
  meanwhile (a purge, a rollback), the transaction writes nothing and the pass reads again; after `COMPACT_ATTEMPTS` (3) such
  passes the run stops and the next one tries. So the event writer waits only for the short write of a
  pass, never for its compression. Packing compresses on the calling thread; a bulk import
  (`EventStore.writeArchived`) compresses on a pool, likewise before its transaction.
  A pass also stops reading before the row that would take its payload (`data`) bytes past
  `Archive.PAYLOAD_BUDGET` (48 MiB; at least one row), and such a pass counts as a full segment: a unit's
  payload frame can then never exceed the 64 MiB frame limit. SQLite reads the rows one by one. The drivers of the
  server engines receive a whole result first, so there a pass reads pages of 1,024 to 16,384 rows that cannot exceed
  what is left of the budget: the server sends a payload only when it is no larger than an equal share of that for
  every row of the page, and only the length of a larger one. The larger ones that still fit are then read by id, so
  nothing is received twice. When a batch does not encode, or its segment is above the `max_allowed_packet` of MySQL or
  MariaDB, its first half is tried, and so on down to one row (`PrefixEncoding`), and the next passes read less until
  twice as much would fit again; a single row that still fails stays in the hot table (one WARN with its id) and later
  passes of this process read after it (an in-memory floor per shard; after a restart one pass finds it again). A zstd failure on a frame falls back to zstd level 3, deflate, then stored
  bytes (`Compression`, one WARN per start). `/hawkeye status` shows the archiver's last run and failures.
- **Lock, then read.** A transaction that waits for a lock and then reads what its holder changed runs in
  `Database.lockingTransaction`: storing, replacing and purging segments, the segment index, rollback flags, the deletes
  of a purge, and events that are sent again (`Migrations` does the same itself). On PostgreSQL it asks for `READ
  COMMITTED` before its first statement. That is the default there, but a server, database or role can be set to
  `REPEATABLE READ`, where the view of the first statement stays: an event sent again was stored twice, and a purge that
  cut a segment lost the marks of the rollback it had waited for. Neither the session nor the pool changes, and the
  writer's ordinary batches ask for nothing. The reads of `Database.housekeeping`, one transaction there, ask for it in
  the same round trip as for their time limit: a lease is updated, inserted and then read back. Saving global settings
  does not. MySQL and MariaDB take their view at the first plain read, so such work locks before it reads.
  Two transactions cannot: rollback flags list the segments first, and events that are sent again look for themselves in
  the archive. MariaDB with `innodb_snapshot_isolation`, its default since 11.6.2, undoes them when what they lock then
  was changed since they read (error 1020), and `EventStore` runs them again, three times in all, as after a deadlock.
- **Transactions on SQLite.** Every write transaction (`Database.transaction`) begins with `BEGIN
  IMMEDIATE`, so it holds the database's write lock from its first statement, waiting for it under the
  busy timeout (15 s). A deferred transaction that reads first would fail its first write at once
  (`SQLITE_BUSY`, or `SQLITE_BUSY_SNAPSHOT` in WAL mode when another connection committed since its
  read), whatever the busy timeout. The write lock is SQLite's equivalent of the `FOR UPDATE` row locks
  the other engines take, so the statements that lock with `FOR UPDATE` elsewhere are plain reads there.
- **Stored order.** Unplaced rows by id, then placed rows by (world index in the world order,
  position, id); the world order is the worlds by (scope, name), the order the writer ranks in. Rows
  are numbered 0..n-1 in this order (*ordinals*) and cut into *units* of 16,384 rows; unplaced and
  placed rows never share a unit.
- **Header** (cached parsed by segment id): version (3), then one compressed frame (zstd level 9; format 2
  headers are not compressed) holding counts, base slot, the world, node and actor lists, an action mask, every
  distinct chunk of the placed rows (grouped by world: per world its chunk count, then each chunk's x step and
  z step from the previous one), every distinct region (32 x 32 chunks, `chunk >> 5`) of the unplaced rows as
  sorted, delta-coded (world index, region x, region z) entries, the lengths of the shared frames
  and, per unit, its row count, first key, frame lengths, actors, action mask and slot range. From it
  a reader decides whether the segment and which units can match an `EventFilter`, and where their
  bytes are: placed units by the chunk list and their first keys, unplaced units by the region list
  (a world or area that reaches none of those regions skips them). The byte layout is in the
  `SegmentHeader` Javadoc.
- **Body.** Frames (`util.codec.binary.Compression`: stored, zstd level 19, or deflate level 9 when zstd's
  native library does not load; a zstd frame leaves out its optional content-size field, since the frame header
  states the raw length and every reader decompresses into a buffer of that length). First the shared frames:
  the time column (`TimeColumn`: per row its slot, as the zig-zag delta from the previous row's slot, or, when
  fewer than a fifth of the rows repeat the slot before them, as offsets from the base slot in byte planes,
  which zstd compresses better than deltas as random as the slots themselves), the node index (with several
  nodes), the rank difference from the expected rank (omitted when all are 0, the normal case for ids the writer
  issued), and the actor and type palettes. Then per unit a scalar frame and a payload frame (`UnitColumns`).
  The scalar frame starts with a mode byte with two choices, each made per unit when it pays: the place columns
  (world, chunk x/z deltas, local x/z byte, y) are written once per run of rows at the same place (hopper lines,
  farms and pistons repeat one block thousands of times; a run-length column follows), and within a chunk of a
  placed unit the local and y are written as increases, since rows are sorted by position; and the rest of a row
  (actor, action, subject, secondary, amount) is either five columns or an index into a table of the unit's
  distinct (actor, action, subject, secondary, amount 0 / 1 / other) tuples, most frequent first (each row's
  tuple index in one or two byte planes, read without a varint), with the other amounts apart; the table is used
  when the unit averages at least eight rows a tuple. The data length column ends the frame, and the payload
  frame holds the rows' payloads in row order. Format 2 has only the time deltas and eleven columns per unit
  (one value a row each). Grouping payloads by (action, subject) was measured and left out: 3% fewer payload
  bytes on replayed history (0.75% of the archive), none on item-heavy history, and building rows in stored
  order then reads the payload frame out of order (1.3-1.5x slower in `SegmentCodecBenchmark`).
- **Reading.** Candidates are found by id range on `last_id` (header and flags, never the body), in
  reading order (`last_id DESC` or `first_id ASC`, keyset paged). Each header selects the units that
  can match; a read then has two steps. (1) One statement fetches the selected units by `substr` on the
  body, touching ranges merged, plus the palette frame (the small last shared frame) when the filter
  names actors or types and the palettes are not cached. Each unit's scalar frame is decompressed and
  only the columns the filter needs are decoded into primitive arrays; the column rules (world, area
  and bounds, actors, actions, types, rolled-back flag: `EventFilter.matchesColumns`) give the
  matching row numbers. No row object is built and no payload decompressed. (2) Only when a row
  matched are the segment's ids obtained (the decoded shared frames, cached by weight, about 32 MB,
  else fetched and decoded), the id rules applied (`EventFilter.matchesId`: id range and nodes, and
  the keyset cursor) and rows built for the survivors; a unit's payload frame is decompressed only
  when a surviving row has data. A page builds only the survivors that can still be among its best ids:
  it carries a heap of the best ids so far (the hot rows', then each segment's) and builds no row whose
  id cannot beat the worst one kept, so a page of 10 never builds a whole segment's matches. A segment
  whose ids all pass the id rules (id range inside the filter's, beyond the cursor, its one node listed)
  skips the per-row id check, and a count of such a segment counts column matches without computing
  ids. An item or text search (`name:`, `lore:`, `ench:`, `data:`, `custom:`, `text:`) is the one rule that
  needs payloads (`EventFilter.payloadRule`, `core.repository.event.PayloadRule`): units without a payload
  frame are not selected, the column step keeps only rows with a payload (the data-length column; not for
  `custom:no`, which also matches a plain stack stored without one), and
  the rows left after the id rules (for a page, those that can still make it) have their payloads
  decompressed and their item NBT walked in place, without copying the payload or building a tag tree
  (`util.serialize.ItemTexts`, in detail with enchantments and custom data when the search needs them; `JsonText` for the JSON form of components before
  Minecraft 1.21.5); a read remembers the plain text of each string component and the answer for each
  repeated payload, so a stack moved again and again is read once. The hot table keeps
  `data IS NOT NULL` in SQL and applies the search to the rows in Java, a thousand rows a statement (a
  count reads only their ids and payloads, and their positions when it has an area). A statement of such a read (`HotPage`) returns at most 16 MiB
  of payloads, on every engine: a payload above its share (16 MiB divided by the rows asked for) stays behind, and those
  are read by id afterwards, 4 MiB at a time (or one payload, when it is larger alone) and only as far as the search
  gets. Only the payload is read then: the row stays as the filter chose it, whatever a rollback flagged since. The
  drivers of the server engines keep a whole result in memory, and 1,000 inventories can be hundreds of megabytes. A
  read without such a search has no such limit: it returns the payloads of all the rows it was asked for, up to 1,000
  for a jump to a deep page. `EventFilter.matches` is the Java twin of the SQL predicate
  (`EventFilterTest` checks they agree); both steps use its rule methods. A page stops reading segments
  once none can beat its worst event (by `first_id`/`last_id`). Planning a rollback reads every matching
  event in one pass (`EventStore.findAll`: the hot rows, then each candidate segment once, oldest
  first), not page by page. The database reads an area by position, so those rows come in no order of their ids;
  `FoundRows` sorts many such rows by the bytes of the id, within a limit on memory, and merges rows that come in long
  runs, as those of segments do. A purge that takes only a part of a segment stores the rest as a new segment, which the
  segment index did not name when the pass asked it. So the pass ends with the segments stored since it began
  (`SegmentReader.readAll`), and an event that comes twice counts once. A lookup page or a count that meets such a purge
  can miss those events; the next one has them.
  The hot rows of an area come in statements of 5,000 (1,000 with an item search): the first
  by id, and when there are more, the rest along the index on the position (`EventRepository.scanArea`), because a page
  by id has to read and sort the whole area again. Once there are more events than the caller can use, no other
  statement follows (`HotPage.goesOn`). A count with an item search reads an area the same way. Both begin
  with the newest and never look at what is stored after that, or they would run after the events of a busy server.
  A page of
  a lookup needs its events by id, so there the statements over an area grow to 16,000 rows instead: a search that
  matches little reads the area once per 16,000 events of it.
- **Counting.** `Archive.count` takes a segment budget: it reads candidates newest first and counts
  at most that many segment bodies (a candidate whose header selects no unit costs nothing); when the
  budget is spent with a candidate left that has units to count, the count stops and is a lower bound
  (`EventCount.exact` false). The hot table is counted first, without a transaction around both, so events that are
  packed meanwhile would be counted a second time in their new segment (up to `segment-events`). `EventStore.count`
  therefore asks for the largest segment id before it counts the hot table, and starts again when it is about to count a
  newer segment (which can come after many others: late events are packed behind newer ones). The third attempt stands,
  whatever is packed. The hot
  table's SQL count is always exact, and a total summed over shards
  is exact only when every shard's is. Opening a lookup or an inspection (`LookupPager.open`) runs the
  first page and a count with a budget of `LookupPager.COUNT_SEGMENTS` (16) side by side, so the reply
  never waits for the whole history; the header and footer then show the total and the page count as
  lower bounds (`lookup.at-least`, "160+"). The exact count then runs in the background
  (`LookupPager.install`, holding at most `lookup.background-counts` query threads, one per shard a
  count reads (a network lookup over more shards than that keeps its lower bound; disabling the plugin cancels
  them); a new lookup by the same sender cancels it, and cancelling a `LookupService` future cancels its
  reads; the new session and the cancel of the previous count are one step under the pager's lock, so two lookups
  by one sender opened at once never leave a session whose count the other cancelled) and becomes the session's
  total, so later pages name the page count. A page with a lower bound ends with
  `lookup.counting-note` while that count runs (`PageView.counting`) or `lookup.at-least-note` when none does
  (`LookupLines.note`, in chat and on the dialog's results screen; none beside a shard warning). Page walks and that
  count change the session atomically (`LookupSessions.update`, only while it is the same lookup instance), so neither loses
  the other's change. Until it lands, or when it is skipped, fails or misses a shard, the session has no page
  count: `/hawkeye page n` walks forward until the rows end (reporting "out of range" only there), and once
  they have ended with every shard read the session's total is exact, also over a count that took in events
  newer than page 1. A walk of several queries stops between two of them when that count has shown the page cannot exist
  ("out of range"), or when the sender opened another lookup (`PageResult.Superseded`, no reply: the newer lookup is the
  answer, also when the last query was running already); a dialog asks once more on the player's thread, right before it
  is shown, and `/hawkeye page` right before it is sent (`LookupPager.superseded`). The page buttons of a dialog turn
  the pages of its own lookup only (`LookupPager.turn`). A page of a lookup with `s:` needs `hawkeye.network` each time
  (`PageResult.NetworkNotAllowed`), like a rollback with `s:` that waits for `/hawkeye confirm`. A lookup or inspection answered in chat is always sent. A
  session that expired or was cleared replaces nothing. The walk's page starts join the session once per query, not
  once per page. `#count` and `HawkeyeApi#count` count
  every segment.
  On the 1.40 billion event replay database (2026-11-17, warm, load 6) opening the busy block takes
  81 ms against 3.2 s for its exact count (6.1 million events), radius 5 around it 181 ms against
  7.8 s (16.1 million), a block with little history 51-133 ms against 0.2-1.0 s, a block never
  touched 1.4 ms (exact either way); page 1 is never below what it shows.
- **Kill victims.** Schema version 7 adds `data_migration` with the row `kill-victims`: a background
  migration (`core.storage.archive.KillVictimMigration`) that writes the victims of player kills logged before
  kills kept them. Such a kill has no payload and the subject `minecraft:player`, but the same death wrote a
  `SNAPSHOT_DEATH` whose actor is the player who died, at the same block within the same moment; each kill takes
  the player death at its block nearest in time within a second that no earlier kill took
  (`util.event.DeathPairs`) and gets an `EntityInfo` without a health (never kept). The `Archiver` runs it on the
  archive lease holder after packing and the index catch-up, for up to `Archiver.MIGRATION_TIME` (20 s) a run, and
  stops running it once the row says done. Phase 0 reads the hot table's kills of players and its deaths
  without a payload (a death's is a whole inventory; InnoDB reads the payload of every row a scan passes as soon as a
  condition names it), asks by id which of those kills have none, and updates the `data` of the paired ones in
  place, 100 per statement, in one transaction; the largest segment id then becomes `bound`. Phase 1 walks the
  segments from `next_segment` up to `bound` by id, 16 at a time, saving the position after those (or where the time
  ran out): a segment whose header may hold a player kill and a death is read without a
  lock, paired within itself, and, when a kill pairs, encoded again with the payloads and swapped in like a purge
  rewrite (`Archive.replace`: a new segment id, the index moved to it); a rollback that changed the segment's
  flags meanwhile makes the run stop and read it again next time, a segment deleted meanwhile is skipped. An error (or
  a crash) saves no position, so the next run looks at up to 15 segments before that one again. That is harmless: the
  ones it named have new ids above `bound`, and nothing else in them changed.
  Segments above `bound` are newer packs (kills that already name their victim, or the rewrites themselves). A
  fresh database gets the row too and finishes at once.
  A kill whose death landed in another segment or tier, or that has no death snapshot (imported, dev data,
  `logging.death-snapshots` off), keeps no payload; when a page shows such a kill, `LookupPager` still looks for
  the snapshot (`core.service.lookup.KillVictims`: one lookup per kill at its block within the second, the page's
  server scope, nothing written). `HawkeyeApi` lookups return the stored rows.
- **Reading both tiers.** A lookup reads the hot table, then the archive, so events packed in between come back from
  both. `BestIds` takes the ids the hot table gave and refuses the archive's copy of each, so a copy never takes a
  place on the page; `EventStore` drops what is left. Packing cannot hide an event: the
  transaction that removes it from the hot table stores its segment, and the archive is read after.
- **Flags.** A rollback of archived events maps their ids to ordinals and rewrites the segment's `segment_flag` row
  under a lock on the segment row; a body is never rewritten for a flag. The mapping reads and unpacks the shared
  frames of every segment concerned, so `Archive.locate` does it before the transaction (`FlagTargets` keeps the
  ordinals; the rows of a segment never change). Inside it the segments are listed again: one that was packed or
  rewritten meanwhile is mapped under the lock, and one that vanished after the listing makes the transaction run again.
- **Counting.** A segment whose rows all match (`ColumnRules.keepsEveryRow`, and an id range inside the filter's) is
  counted from its header and flags. It still uses the budget of a bounded count, so `Archive.count` answers the same.
- **Size.** `/hawkeye status` shows the stored bytes. SQLite and PostgreSQL add up `LENGTH(header) + LENGTH(body)`. On
  MySQL and MariaDB that would read every body (`Dialect.lengthReadsTheValue`), so `SegmentRepository.totals` reads the
  headers, 64 at a time, and takes the body's length from them, all in one transaction, whose snapshot keeps a segment
  that is replaced meanwhile from being counted twice or not at all. It asks for `LENGTH(body)` only where a header is
  corrupt.
- **Purging.** A segment entirely older than the bound is deleted with its flags. A segment that
  straddles it, or that holds purged worlds next to others, is decoded with its flags, re-encoded
  without the purged rows as a new segment and the old one deleted. At most 8 segments per batch, which looks
  at no more than 64 (`EventStore.PURGE_LOOKS`). Batches walk the archive by (`first_id`, `id`), and a `PurgeCursor`
  carries the place from one to the next, so segments that stay are looked at once a walk. The same goes for the hot
  events of other worlds in a purge by world: each batch finds the id of its last event and deletes from the end of
  the batch before it up to there. Those are two statements, and a replayed spool or an import can add old events in
  between, so the second is limited to `purge.batch-size` too. SQLite reads the ids of a batch and deletes exactly
  those, because it would answer both statements from the index by world and sort the whole world each time. The first
  batch of a walk still asks that index, where a world with few events ends the hot part at once; later ones read the
  table by id and ask the index only when 10 times the limit was not enough to fill a batch
  (`EventRepository.oldestOfWorlds`). An event or a segment can come in behind the cursor (late
  events, a rewrite): the purge is done when a whole walk, hot table included, deleted nothing and saw no full batch
  that another server deleted first. A segment that something else replaced after
  it was listed, or whose flags changed three times while it was rewritten,
  counts as missed: the purge walks again, and fails after three walks in a row that missed some and deleted nothing. A
  rewrite reads and encodes without a lock and is swapped in like `Archive.replace` (a short transaction
  that checks the flags first and reads the segment again when a rollback changed them); the whole
  segments of the batch are deleted and the index trimmed in one short transaction at its end.
- **Space on SQLite.** SQLite keeps the pages that deletes free (packed hot rows, purges) inside the file. A
  new database starts with `auto_vacuum=INCREMENTAL` (`core.sql.SqliteSpace.initialize`, before the first
  migration), and the write-ahead log is cut back to 64 MiB at checkpoints (`journal_size_limit`), which begin at 32 MiB
  (`wal_autocheckpoint`). At the end of
  every archiver run, under the lease and with `archive.reclaim-space` on, `core.storage.archive.SpaceReclaimer`
  looks at `page_count`, `freelist_count` and `auto_vacuum`. Incremental: the free pages above a reserve of
  `max(64 MiB, segment-events x 256 bytes)` (what the hot table's churn reuses within a few runs) are released by
  `PRAGMA incremental_vacuum` in short writes of 8,192 pages, for at most 10 s, then a passive checkpoint shrinks
  the file. No auto-vacuum (a database of an older build): a one-time compaction (`PRAGMA auto_vacuum =
  INCREMENTAL; VACUUM; PRAGMA wal_checkpoint(TRUNCATE)`) when it is worth it (at least 1 GiB and a quarter of the
  file free, or at most 256 MiB live, a cheap conversion) and affordable (at most 4 GiB live, else it waits for
  the archiver to pack the backlog; twice the live bytes plus 64 MiB usable on the file's disk). It runs through
  `Database.exclusive`: every `read` and `transaction` passes a shared gate before borrowing a connection, the
  compaction waits up to 30 s for the work in flight and then has the database to itself, so nothing hits
  `SQLITE_BUSY` and the final checkpoint has no reader to wait for. Its temporary copy goes into the database's
  folder (`PRAGMA temp_store_directory`, set back afterwards), not a small `/tmp`. A failure (a full disk) changes
  nothing and is retried after 6 hours; a shutdown cancels the statement (SQLite rolls the `VACUUM` back). Full
  auto-vacuum, set by an operator, is left alone.

Measured on 2.43 million replayed real events (bytes per event):

| Layout | B/event |
|---|---|
| CoreProtect fork reference (rows by chunk, player, time; zstd 19 per 8,192 rows) | 2.22 |
| Position order, ranks stored | 2.24 |
| Position order, ranks implied, one frame per 262,144 events | 1.18 |
| ... units of 16,384 rows (the format) | 1.22 |
| ... 1,048,576 events per segment | 1.09 |

On SQLite, `StorageFootprintTest` (60,000 uniformly random block events, the worst case) measures 72
bytes per hot event and 4.4 archived (format 3; 4.7 with format 2), against 80 for CoreProtect's relational
layout. Re-encoding a sample of 20 segments of the replay database below in format 3 takes 1.07 bytes per event
against 1.19 in format 2 (-10%), and 4 segments of item-heavy history 12.9 against 15.1 (-14%)
(`SegmentRepackBenchmark`, docs/knowledge).

At full scale (`ReplayBenchmark`, 2026-11-16, archive format 2): every packed row of a real CoreProtect database of the
`ericlmao/CoreProtect` fork (1,398,675,414 rows over 59 days, 98% hopper, piston and block activity,
3.40 GB as that fork's SQLite file) replayed as the events Hawkeye would have captured, numbered by
`IdAssigner` and packed with the default settings:

| | Events | SQLite file | Bytes per event |
|---|---|---|---|
| CoreProtect fork | 1,398,675,414 packed + 181,684 waiting | 3,397,459,968 | 2.43 |
| Hawkeye | 1,398,675,414 | 1,517,871,104 | 1.09 |
| Hawkeye with the segment index | 1,398,675,414 | 1,563,283,456 | 1.12 |

Hawkeye's file is 5,337 segments (1.49 GB of bodies, 19 MB of headers) and 3 MB of dictionaries; the
segment index (below) adds 44.7 MB. By
period, against the fork's packed segments alone (its entity tables, 0.58 GB, come on top): days 1-16
0.93 against 1.76 bytes per event, days 17-27 0.87 against 1.74, days 28-60 (many kills) 1.39 against
1.92. A kill's entity is a stand-in in the replay (the fork's own stored entity, about 15 bytes
packed); Hawkeye's real snapshots measured 6.8 bytes per kill on a Paper server (docs/knowledge).
A running server adds the hot table on top: the events not yet packed and, on SQLite, the free pages kept as
the reserve below ("Space on SQLite").

Lookups on that database are measured under "Segment index" below: with the index a block that was never
touched inside a chunk active in every segment takes under a millisecond instead of 3.9 s, and a
player who is in one or two segments 3 ms instead of 150-225.

### Segment index

A segment's header settles most lookups about a place without reading the segment, but a chunk that
is active all the time (a hopper line, a farm) is in every segment, and a block inside it would cost
one unit read per segment. The segment index (`core.storage.index.SegmentIndex`, the one entry point
`Archive` uses) remembers which segments hold which place, so such a lookup reads only the segments
that can hold the block, and which segments hold which actor, so a lookup by a player without a
place reads only that player's segments instead of every segment's header. Its place part is
`core.storage.index.PlaceIndex` (rows in `core.storage.index.place`), its actor part
`core.storage.index.ActorIndex`; `SegmentIndex` takes the state lock and calls both in the same transaction. Schema version 5 (version
4 had the place index under the names `place_region`, `place_chunk` and `place_state`; version 5
drops them and every segment is indexed again: an index format change takes new table names, so a
build that does not know the new formats fails on its first index statement instead of misreading
rows).

- **Keys.** A chunk key is a packed position without its 20 in-chunk bits (`pos >> 20`: chunk x above
  chunk z + 2^21); a region key drops 5 more bits of each chunk coordinate (32 x 32 chunks, the
  header's regions). Both order like packed positions.
- **`region_segment`.** One row per region that archived rows are in: per chunk (numbered
  `(x & 31) << 5 | (z & 31)`, delta-coded) the ids of the segments holding rows in it, placed and
  unplaced rows alike (a chat line said at a place is found there), as runs of consecutive ids
  (`IdRuns`: start coded against the previous chunk's first id, gaps and lengths as varints), and
  whether the chunk has a `block_segment` row. `newest` is the largest id in the row.
- **`block_segment`.** Only for a chunk in more than `BUSY_SEGMENTS` (16) segments: every position the
  archived rows touched (in-chunk key delta-coded), each with its newest `PlaceChunk.EXACT_SEGMENTS`
  (64) segment ids exactly and only the older ones as *buckets* (`segment id >> 4`, 16 consecutive
  segments). Most positions are in a handful of segments, so a block's lookup reads exactly the
  segments that hold it; a position touched in more segments stays bounded (the first six pages of a
  block lookup come from exact ids, only deep paging and exact counts read bucket candidates). With
  buckets alone, a block with little history in a busy chunk read every segment of its buckets
  (summed over the full replay database's blocks, 3.34 times the segments that hold them); 64 exact
  ids name 1.75 times at 1.6 times the bytes of buckets alone (a study on that database's rows; every
  id exact would be 2.8 times the bytes). The kept set depends only on the ids added, not their order
  (packing adds ascending, catching up descending). Per position: the key delta, a varint
  `(exact run count << 1) | hasOlder`, the exact runs coded against the previous position's first
  exact id, and when `hasOlder` the bucket run count and runs coded against the previous position's
  first bucket. When the row exists it covers every segment the region row lists for the chunk.
  Bodies are zstd level 9 (`LEVEL`): rows are rewritten on every pack, where level 19 costs more time
  than it saves bytes.
- **`actor_segment`.** One row per actor id (the dictionary id) that archived rows have: the ids of the
  segments holding rows of that actor, as `IdRuns` bytes against 0 without a compression frame (rows
  are a few bytes to a few hundred), and `newest`, the largest id. What a segment contributes to the
  index travels as one value (`SegmentContent`: its places, its sorted distinct actor ids and its item
  texts).
- **`text_segment`** (schema version 8, `core.storage.index.TextIndex`). For item searches (`name:`,
  `lore:`): one row per *trigram* (three characters) of the item names and lore lines in the archive,
  normalized as searches compare them (`util.text.SearchText`: plain text of the component, legacy `§` codes
  dropped, lower case; a name trigram and a lore trigram of the same letters are different keys, bit 48). A row
  (`TextRow`) holds the ids of the segments whose items hold the trigram as `IdRuns` and, for each segment of
  more than `TextRow.MASKED_UNITS` (4) units where the trigram is in at most 4 units, a 63-bit unit mask
  (`TextGrams.unitBit`: bit `min(unit, 62)`), so a rare name is read from the one or two units that hold it
  and not from all 16 of a full segment. A trigram in more units keeps no masks and stays a run or two; one in a
  few units of most segments (items a few players move all day) keeps a mask in each, and its row grows by about
  three bytes with every segment. The texts are
  read from every item a payload holds (`PayloadCodec.forEachItem`: an item, an inventory's or a snapshot's
  slots, a virtual container item; `ItemTexts`: the custom name, the item name component and the lore lines,
  and the items inside `minecraft:container`, `minecraft:bundle_contents` and `minecraft:charged_projectiles`)
  while the segment is encoded, before its transaction (`TextGrams`; the encoder reports each row's unit,
  `PackedSegment.rowUnits`). The text part has its own `indexed_from` (row 2 of `segment_index`): version 8 sets
  it above every existing segment, and catching up needs each segment's payloads decoded, so it runs only once
  the place and actor parts are complete, at most `TextIndex.CATCH_UP_BATCH` (8) segments per call, each batch
  read and decoded on a connection of its own and then written in a short transaction that checks no other
  catch-up moved `indexed_from` meanwhile. A rewritten segment's old id stays in the text rows (finding its
  trigrams would mean decoding it): readers ignore ids that no longer exist, and trimming drops them.
- **Writing.** Storing a new segment (`Archive.store` for compaction and bulk imports, `Archive.purge`'s
  rewrite) updates the index in the transaction that inserts the segment; compaction and imports encode
  the segment before that transaction begins, and so does a purge rewrite. Every writer first locks the `segment_index` row (`FOR UPDATE`
  on MySQL and PostgreSQL), so two writers never rewrite a row from the same old version. The region
  rows of the segment's chunks get its id, and so do the actor rows of every actor it holds (the
  distinct actors of the packed rows; the header's actor list when catching up: the same set); a chunk that now crosses `BUSY_SEGMENTS` gets a
  `block_segment` row built from all its segments (their units for the chunk are read and only the
  positions decoded) plus the new rows; an existing row gets the new segment at its positions (the
  smallest exact id of a position that already has 64 moves into its bucket).
  Rows are read and written in batches (one `IN` list or multi-row upsert for many keys; busy rows 500
  at a time; text rows `TextIndex.MERGE_BATCH` (1,000) read and `TextIndexRepository.WRITE_BATCH` (200) or
  `WRITE_BYTES` (1 MiB) in a statement, so a pass holds one batch of rows and not all of them). A pack adds its
  segment to a text row's stored bytes without decoding them (`TextRow.append`), and drops the ids below the oldest
  stored segment in the same pass over the bytes; rows are decoded only for several segments at once (catching up)
  or when a row does not end below the new segment. A row is still read and written whole, so a pass costs as much
  as the rows of the new segment's trigrams are large. While rewriting a row, ids
  below the oldest stored segment,
  buckets below its bucket and chunks or positions left with nothing are dropped.
- **Deleting.** A purge that deletes whole segments leaves the rows alone (readers ignore ids that no
  longer exist) and then deletes the rows whose `newest` is below the oldest stored segment, so the
  index shrinks with the data; rows of places still active are trimmed by the next pack that touches
  them; actor rows likewise (`newest` below the oldest stored segment). A rewrite (straddling or world
  purge) removes the old id from the rows of every region and every actor its header lists and adds
  the new segment like any pack; the busy rows read for the new segment also
  drop the old id from their exact ids (a bucket cannot drop one id; the region row no longer lists
  it, which keeps it out of lookups).
- **Catching up.** `indexed_from`: every segment at or above it is indexed, places and actors alike
  (one pass and one transaction per batch fills both). Version 5 sets it to one
  more than the largest existing segment id. After its packing passes the archiver spends up to
  `Archiver.CATCH_UP_TIME` (20 s) per run, under its lease, indexing the newest missing segments in
  transactions of `CATCH_UP_BATCH` (64; positions only are decoded) and lowering `indexed_from` in the
  same transaction (`Archive.catchUpIndex`). Each batch is read and decoded on a connection of its own
  first; its transaction only checks that `indexed_from` and the batch's segment ids are unchanged (else
  the batch is read again) and writes the rows. Emptying the index tables and resetting `indexed_from`
  (`SegmentIndexRepository.reset`) rebuilds the index the same way; the rows equal the ones packing
  wrote.
- **Reading.** `SegmentIndex.plan` combines two optional plans. The place plan: a filter with an area
  of at most `MAX_AREA_CHUNKS` (1,024 chunks, one region's worth: at most a few region rows and a
  bounded number of busy rows, against a cached header test per segment for larger areas) reads the
  region rows of the area's chunks and, for busy chunks the area covers only partly, their
  `block_segment` rows (`IN` lists on the primary keys). A chunk without a busy row contributes all its
  segment ids; a busy one, of the ids its region row lists, those the accepted positions
  (`EventFilter.inPositions`) name exactly and those in their older buckets; no accepted position, no
  segment. The actor plan: a filter listing 1 to `ActorIndex.MAX_ACTORS` (64) actors reads their rows
  (one `IN` list) and takes the union; an actor without a row contributes nothing, and excluded actors
  never narrow. Both present: their intersection; one: that one; none: the keyset path below.
  `indexed_from` is read before the rows, and every segment below it is added to the plan. The text plan
  (`SegmentIndex.readPlan`): an item search whose every needle has at least three characters reads the rows
  of all its trigrams (one `IN` list); per needle the segments holding all of them (in each, the units every
  masked row allows), any needle of a kind, names and lore intersected; every segment below the text
  part's own `indexed_from` is added. It is intersected with the place or actor plan, and its unit masks
  narrow the units the header selects (`SegmentReader.match`). A shorter needle has no trigram: it is not
  narrowed and reads every unit with payloads.
- **Candidate ranges.** How the planned segments are put in reading order depends on how many there
  are. A plan of at most 16 runs and 64 ids reads their id ranges by primary-key ranges
  (`id = ? OR id BETWEEN ? AND ?`), filters them by the filter's id range and the cursor, and sorts
  them. A larger plan (a place active for a long time, an actor seen all the time) read newest first
  walks the covering index on `(last_id, id, first_id)` in its own order, 64 ranges with the first
  statement and four times as many with each later one up to 4,096
  (`last_id >= ? AND first_id <= ? ... ORDER BY last_id DESC, id DESC LIMIT ?`, the candidate keyset
  without headers, about 20 bytes a segment), and keeps the ids the plan names: a lookup that fills
  its page from the newest segments stops after the first statement instead of reading every
  segment's id range (about 3 ms through JDBC for 5,337 segments, and growing with history), and a
  count or a rollback walks them all in a few statements. Read oldest first, a larger plan reads every
  range overlapping the filter's id range from the same index in one statement and sorts them (no
  index holds `first_id` order with `last_id`). Headers and flags are then fetched page by page (4, 8,
  16, then 32 ids), with the same early stop as the keyset path. Larger areas and filters the index
  does not narrow keep the keyset path over `last_id`/`first_id`.

Measured on the 1.40 billion event replay database (5,337 segments, 2026-11-17, SQLite, 4 KB pages):
catching the whole database up takes 583 s (about 9 segments a second; only positions are decoded).
The index is 29,353 region rows (5.0 MB of bodies, 7.2 MB of pages), 14,699 busy-chunk rows (29.6 MB,
37.0 MB of pages; 2.0 KB on average, 128 KB at most) and 7,573 actor rows (0.19 MB, 0.5 MB of pages):
44.7 MB, 2.9% of the 1.56 GB file. With buckets alone the busy-chunk rows were 17.3 MB of bodies and
the index 29.8 MB; as `WITHOUT ROWID` tables those rows took 37.9 MB, because such a row keeps only
about a quarter page on its b-tree page and most busy rows spill to an overflow page.

Lookups over the whole history, warm, in ms: the page of 10, opening the lookup (the page, then the
count of at most 16 segments, one after the other; the plugin runs them side by side) and the exact
count that only `#count` and the API ask for. "Before" is the build without the index for places
(page only, measured at a higher load) and without the actor index for players (measured in
alternating runs with the indexed build).

| Lookup | Before | Page / open / exact count |
|---|---|---|
| A block never touched in the busiest chunk | 3,900 (14,000 cold) | 0.5 / 1.0 / 0.4 |
| A block busy until a month before the end (6,101,539 events) | 686 | 8.4 / 36 / 2,394 |
| A block with 328 events in a chunk active in 488 segments | 270-320 | 11.6 / 31 / 92 |
| A block with 195 events in the busiest chunk (3,668 segments) | 270-320 | 18.3 / 38 / 557 |
| Radius 5 around the busy block (16,111,922 events) | 133 | 18.6 / 64 / 5,860 |
| A player in 1 segment (10 events) | 225 / 475 / 213 | 3.3 / 4.6 / 1.0 |
| A player in 2 segments, the median player (50 events) | 147 / 350 / 201 | 3.2 / 4.6 / 1.3 |
| A player in 3,324 segments (31,629,010 events) | 6.4 / 35 / 7,097 | 5.9 / 29 / 7,313 |

Exact ids against buckets alone, measured the same way: the 195-event block 18 ms a page instead of
44 and 557 ms an exact count instead of 879 (9 body reads a page instead of 40; the block is in 165
segments, the plan names 784 where buckets named 1,196, since its 101 segments older than the newest
64 are still buckets); the 328-event block 12 instead of 22 and 92 instead of 179 (3 body reads
instead of 20); radius 5 19 instead of 33; the busy block 8 instead of 15.

A plan costs 0.2-0.4 ms for a place and under 0.1 ms for an actor. What is left is reading the
segments it names, about 1-2 ms each (one statement for the units, one for the shared frames when a
row matched and they are not cached), and for a lookup by actor matching the actor column of every
unit the header selects.

Item searches, measured with `ItemTextBenchmark` (2026-12-08, SQLite, this shared host at load 4-8, warm):
10,000,000 events, 7,000,317 of them item events with 7,766,124 named items (a skewed pool of 1,500 names, one
in ten a per-letter gradient, lore with per-player lines, shulker boxes of named items), 38 segments and 100,000
hot events. With the text index against without it, in ms:

| Search | Page of 10 | Exact count |
|---|---|---|
| A rare name (3 segments and the hot table) | 479 against 14,634 | 573 against 12,259 |
| A gradient name in 5 segments | 639 against 13,425 | 897 against 15,677 |
| Lore inside a shulker box, 1 segment | 366 against 18,917 | 463 against 13,353 |
| A name nowhere (only the hot table is read) | 321 against 14,478 | 312 against 12,767 |
| A name in 653,424 events | 5 either way | 13,358 (every segment) |

The hot table costs about 3 us a row for an item search (JDBC and the payload); a segment fully searched about
350 ms. The text index of that history is 1,215 rows and 56 KB of pages; rebuilding it took 0.85 s a segment.

### Indexes and query shapes

| Query | Plan |
|---|---|
| Inspector (one block) | `world = ? AND pos = ?` on `(world, pos)`, newest first; a right-click on a double chest one such term per half, OR-ed |
| Radius / rollback area | one `(world = ? AND pos BETWEEN ? AND ?)` term per chunk column, OR-ed; rows outside the exact radius are filtered in Java |
| User | `actor IN (...)` on `(actor)` plus the id range |
| Time only | primary key range |
| Purge | primary key range delete, in batches (by world: `id >= ? AND id < ? AND world IN (...)`, each from where the last one ended and limited as well; on SQLite by the ids read before); archive segments by `first_id`, deleted or rewritten whole |
| Segment index | `world = ? AND region IN (...)` / `world = ? AND chunk IN (...)` / `actor IN (...)` on the primary keys; trimming `newest < ?` on `(newest)` of all three tables; candidates `id = ? OR id BETWEEN ? AND ? ...` on the segment primary key, or, for a set of more than 16 runs or 64 ids, `last_id >= ? AND first_id <= ?` answered by the covering index alone (newest first: in index order with `ORDER BY last_id DESC, id DESC LIMIT ?`, page by page), then `id IN (...)` on the primary key |
| Item search | Hot: the rest of the filter plus `data IS NOT NULL`, the search applied in Java to pages of 1,000 rows (up to 16,000 of an area); archive: `gram IN (...)` on the `text_segment` primary key, then the planned segments and units |
| Archive candidates | `last_id >= ? AND first_id <= ?` on `(last_id)` (newest first) or `(first_id)` (oldest first); a later page adds `last_id <= ?` so it seeks to where the previous one ended; the flag row by its primary key; the body by `substr` byte ranges |

InnoDB and SQLite append the primary key to secondary indexes, so `(world, pos)` and `(actor)` are
already ordered by id within a key; PostgreSQL declares `id` explicitly.

pgJDBC prepares a statement for good after five runs on a connection, and PostgreSQL then soon uses one plan for all
values. Pages need that plan. The count of an area, or of a time or action without players, is planned for its values
every time instead (`Sql.planForValues`), because the general plan reads the whole table for a small area. An operator
who sets `prepareThreshold` in the storage `parameters`, to any value, keeps the driver's behavior everywhere.

### Imports

`/hawkeye import coreprotect` copies a CoreProtect database (SQLite, MySQL/MariaDB, DuckDB or
ClickHouse, opened read-only) into the home shard. It only adds: archive segments, dictionary rows,
one `server` row and one `import_state` row per source.

- **Import node.** Imported events are numbered under their own node, a `server` row named
  `<server.name>-coreprotect` (then `-coreprotect-2`, `-3`, ... for further sources) with the server's
  world scope and `last_seen = 0` (`ServerNode.imported()`), so their ids never collide with the ones
  the live writer issued for the same seconds. An import node never runs: `/hawkeye network` and network
  job destinations leave it out. Lookups filter by world scope, so imported events appear in ordinary
  lookups and rollbacks. The row is a plain insert (`ServerRepository.registerImport`): a taken name is
  rejected by the unique key on every engine and the next suffix is tried. A live registration refuses
  an import node's name. Event IDs and `StoredEvent.server()` retain the original recorder, including for
  item recovery. `EventLocations` resolves the displayed location and teleport destination separately so
  ownership can change without renumbering events or invalidating a checkpoint.
- **Reading the source.** `core.repository.coreprotect` (`source`, `schema`, `driver`, `reader`):
  `CoreProtectSources` finds the database from a
  folder (its `config.yml`, else `database.db`, else `database.duckdb`), a config or a database file, and
  opens one read-only connection (`CoreProtectSource`). SQLite, MySQL and DuckDB tables are walked by rowid
  in windows of row ids (`WHERE rowid > ? AND rowid <= ?`; an empty window is jumped with `MIN(rowid)`),
  ClickHouse by `(time, rowid)` keyset pages bounded to a month above the cursor (rowids are reserved in
  blocks per writer there). A page ends early at 16 MiB of blobs, but a server engine sends all that was asked for, so
  the table is then asked for about as many rows as fitted, and for twice as many again while pages stay below half of
  that (`PageWindow`). Columns and optional tables an older CoreProtect lacks read as NULL or absent.
  Whether a table exists comes from the engine's catalog (`sqlite_master`; `information_schema.tables` of
  the current database on MySQL and ClickHouse, where CoreProtect's tables are views, and of schema `main`
  on DuckDB); any other failed query is an error, never a missing table. A source without `block`, `user`
  and `world` is refused when it is opened ("not a CoreProtect database"), before the import registers
  anything.
  SQLite and MySQL/MariaDB use the drivers Hawkeye loads anyway; DuckDB and ClickHouse drivers are fetched
  on first use into `<plugin data folder>/drivers` from Maven Central, checked against a pinned SHA-256 and
  loaded in their own class loader (`SourceDrivers`, `DriverResolver`).
- **Segments.** Events go straight into the archive (`EventStore.writeImported`, one segment of
  `archive.segment-events` per transaction), numbered by a private `IdAssigner` fed in time order.
- **Checkpoint.** Schema version 6 adds `import_state`: per source (`coreprotect:<scope>:<fingerprint>`)
  the per-table cursors, counters, node name and newest slot written, as `key=value` text
  (`util.codec.ImportStateCodec`, versioned, unknown keys ignored). Each segment's transaction ends with
  `UPDATE ... SET revision = revision + 1 ... WHERE source = ? AND revision = ?`
  (`core.storage.importer.ImportStore`); when no row matches, another run moved the checkpoint and the
  segment rolls back with it. A crash, a cancel or a restart resumes from the last commit and imports
  nothing twice.
- **The run** (`core.service.importer`: `ImportService`, the run in `pipeline`, the row mapping in
  `mapping`). One import runs per server, on its own `Hawkeye-Import` thread. It locates and opens the
  source, refuses a DuckDB file while a plugin named CoreProtect is enabled (one process cannot open a
  DuckDB file twice) and a source whose CoreProtect migration is incomplete, takes the checkpoint
  (`ImportStore.begin`) and refuses one taken in another scan order (the database moved to or from
  ClickHouse).
- **Merge order.** `SourceMerge` reads every event table in pages of 4,096 rows from its cursor, in the
  table's own scan order, and always consumes the row with the smallest `time` among the tables' next
  rows, ties in `SourceTable` order (block, sign, container, entity container, item, entity
  interaction, chat, command, session). Rows are therefore only as time-ordered as each table is;
  the assigner absorbs small disorder.
- **Horizon** (`RunHorizon`). A run imports rows stamped up to its start minus the source's settle time:
  120 s on MySQL and ClickHouse, where CoreProtect writes while the import reads and a row can become
  visible after the reader passed its place (a transaction still open, a ClickHouse batch published late
  or retried, rows stamped when queued); 0 on SQLite and DuckDB, files nothing else can write to in a way
  the reader could miss (`SourceDialect.settleSeconds`). When the next row in merge order is stamped
  later, the merge stops (`SourceMerge.held`), the run is complete and the row stays unread: every table
  stops at the same time, so the next run's rows are all newer than what is stored and none has to be
  displaced. The final progress then keeps the estimate of the rows left, and the command says how many
  the next run imports. In rowid order a row stamped more than a week past the horizon is a wrong clock,
  not a new row: the merge returns it first and the mapper skips it, so it cannot hold back the rows
  behind it in its table. In time order (ClickHouse) no row past the horizon is ever consumed: such rows
  sort last and stay unread, where consuming one would move the table's keyset cursor past every later
  row. The mapper's upper bound is the same horizon.
- **Mapping.** `RowMapper` turns each row into one event stamped at its second, or a skip counted by
  reason (older than 2025-01-01 or stamped in the far future, no equivalent action, folded into
  another event, unknown world/material/entity/position). When a row names an id missing from its
  snapshot of the source's dictionaries, the snapshot is re-read, at most once per batch (`NameRefresh`). CoreProtect
  can write a name at any time while the import reads, so every batch looks for missing ids again, however old its
  rows are. A killed player is a user id in the row's `data` and is looked for like the one who logged the row. Ids
  that were missing from the last snapshot are first asked for by id, all in one query per dictionary, and the whole
  snapshot is only re-read when one of them has a name now. The newest 1,000 missing ids are remembered
  (`SourceNameResolver.MAX_MISSED`); one that was forgotten has the snapshot re-read like a new one. Block states
  are rebuilt from `blockdata_map` tokens and normalised through `Bukkit.createBlockData` (cached), so
  imported and captured events share `type` rows. Sign rows carry no material: the mapper remembers
  each sign block's state per position, folds the "before" snapshot into the next edit and a broken
  sign's text into its block break. Item blobs are read with `BukkitObjectInputStream` behind an
  `ObjectInputFilter` that allows the stream's own objects only `java.lang`, `java.util`, Guava collections
  and `org.bukkit` classes, at most 4 MB; what `ConfigurationSerialization` rebuilds from a wrapped map (a
  head's profile is Paper's `CraftPlayerProfile`) passes when its class is `ConfigurationSerializable` and
  not `Serializable`, which the stream cannot construct itself. `ItemMetaStream` reads the constants of the `Attribute`
  enum that servers had before 1.21.3. `ItemExtras` puts back what CoreProtect
  lists beside the meta (colours, effects, patterns, modifiers, firework explosions, and the items inside a
  bundle or crossbow, each rebuilt the same way). One that does not decode leaves the event without a
  payload. The last 256 blobs an import decoded are kept with their items (each up to 16 KiB): a hopper line writes the
  same item again and again. One that failed is not kept, so every row it costs an item is counted.
- **Block data** (`mapping.block`). A break or placement of a spawner, head, banner, shulker box or command block gets
  the payload the live recorder would have stored ([Block data](#block-data)). `BlockReferences` reads what
  CoreProtect keeps elsewhere next to each page of `block` rows, batched by id: a head's row in `skull` (owner and
  skin) and a spawned entity's UUID in `entity_spawn`. A spawner's `data` is the id of its mob in the entity
  dictionary; everything else is in the `meta` column, as a serialized list of maps or, from CoreProtect 25 on DuckDB
  and ClickHouse, in its own binary form (`CompactBlockMeta`, starts with `CB`). `ServerBlockDataDecoder` builds the
  block's item from it through the Bukkit API (`BlockStateMeta`, `BannerMeta`), behind the same `ObjectInputFilter` and
  4 MB limit as item blobs; a shulker box keeps at most 27 items and 8 MiB. A head's item is written as NBT
  (`HeadItem`), because a `SkullMeta` asks Mojang for every owner without a skin. A part that does not decode is left
  out, the rest is kept and the block is counted once in the final log line. A shulker box's items are written as the
  contents of the break or placement, not as block data. Rows of one second have no order between the tables, and what
  went into or out of a box in its last second has to come before its break: a break that carries contents, and later
  block rows at that place in that second, are therefore stamped one place later (`RowBase.later`).
- **Batching.** Mapped events collect into a batch that closes when it holds `archive.segment-events`
  events, when a million rows were consumed without filling one, when every table is read to its end,
  or on cancel. It also closes when its payloads reach 24 MiB (`ImportService.BATCH_BYTES`, half of what one archive
  segment may hold), which only shulker boxes and long texts do. Except at the end it closes only between two seconds
  of the source (it never splits a second; twice the events, rows or bytes close it regardless), so a cancelled and
  resumed import numbers every event exactly as an uninterrupted one.
- **Checkpoint and resume floor.** Closing a batch adds it to the run's private `IdAssigner` and takes
  it whole, then writes the segment and the next checkpoint (per table the last row consumed, the
  newest slot written, the counters) in one transaction; a batch that mapped to no event writes the
  checkpoint alone. A resumed run raises the assigner's floor to the slot after the newest one
  written, so no id is issued twice. An event older than the floor (a row out of order by more than
  the assigner's 120 retained seconds, or one that arrives after its second was written by an
  earlier run) is stored in the floor's second and counted as displaced. When every table is read to
  its end the checkpoint is marked complete; a later run continues from the cursors and imports only
  newer rows.
- **After a CoreProtect purge.** Before the merge starts, every stored rowid-order cursor is checked
  (`CoreProtectSource.anchor`): CoreProtect's `/co purge` on SQLite rebuilds every table but `block` with
  `INSERT ... SELECT`, renumbering its rows from 1 in the same order. When the cursor's row is there with
  another time, or missing from a SQLite table other than `block`, the table was renumbered and the run
  continues after `MAX(rowid)` of the rows stamped at or before the cursor's time (a WARN names the table
  and both rowids). A missing row anywhere else (MySQL, DuckDB, SQLite `block`) was deleted by a purge that
  keeps row ids, and reading continues after it. So the import continues by time after a purge, exact
  except for rows of the cursor's own second that were stored out of order. Time-order cursors
  (ClickHouse) do not depend on row ids alone and are kept.
- **Cancel and shutdown.** `/hawkeye import cancel` closes the current batch at the next second and
  writes it; shutdown cancels and waits up to 10 s. While the source is opened there is no progress yet, and
  `/hawkeye import status` says so; after a cancel it says that the import is stopping. Progress is published as a
  snapshot after every checkpoint and every 4,096 rows, and sent to the command about every 30 s, with an estimate of
  the rows left (`RowEstimate`): those counted last (`CoreProtectSource.remaining`), less those read since. In rowid
  order they are counted for every report, on ClickHouse, where it is a full count that can time out, every 10 minutes
  at most, a failed count included, and once more at the end of a run that leaves rows past its horizon, to say how
  many. A cancelled run counts nothing more, and is reported as cancelled even when nothing was left to import. A failed
  count keeps the estimate and is logged once at DEBUG, never failing the import.

### Dev mode

`config.yml: dev-mode.enabled` (off by default, applied on reload) is for developing Hawkeye: experimenting
with storage and trying lookups, rollbacks and the archive at scale. It is never meant for a real server.
While it is on, `core.service.dev` generates fake history into the home shard; it only adds archive
segments, dictionary rows and one `server` row per run.

- **Dev node.** Every run numbers its events under a fresh node, a `server` row named `<server.name>-dev`
  (then `-dev-2`, `-dev-3`, ...) with the server's world scope and `last_seen = 0`, registered like an import
  node (`ServerRepository.registerImport`, `core.storage.dev.DevDataStore`). Ranks restart at 0 in every
  second of every node, so a second run over the same seconds under one node would issue the same ids; a node
  per run never does. A run takes one of the 1,023 node ids; when the registry already holds id 1023, nothing
  is registered and the run is refused. A dev node never runs: like an import node, `/hawkeye network` and job
  destinations leave it out. Lookups filter by world scope, so fake events appear in ordinary lookups, and their
  lines use `lookup.remote-location` (the event's server is not this one): `(x/y/z/world@<server.name>-dev)`.
  `s:` selects world scopes, not nodes, so it cannot pick out fake data.
- **The generator** (`core.service.dev.fake`, pure Java). `FakeServer` is seeded with the run's node id, so
  runs in one database differ and a fresh database repeats them. Fake players (`count / 2000`, 8 to 8,000) have
  stable names and version 3 UUIDs; they join and quit, build around homes near the world's centre (the spawn,
  or the sender's position in their own world, which comes first), use containers, fight, trade, chat, teleport
  and die, and the world grows, flows and explodes around them. A run of at least 35 events holds every action
  and every payload kind. Items and entities are raw NBT with `DataVersion` 3955 (Minecraft 1.21.1) in 1.21.1
  component shapes, so every supported server's data fixers upgrade them; entities are the minimal
  `{id, DataVersion}` compound `/summon` loads, and a painting or an item frame also names the block it hangs
  at (`Pos`, `TileX`/`TileY`/`TileZ` and its facing), as a real snapshot does.
- **Time window.** Events end `archive.settle-seconds` before the run began and reach back the asked-for days
  (30 by default, never before 2025-01-01), in non-decreasing order.
- **Segments.** Batches of `archive.segment-events` go straight into the archive (`EventStore.writeArchived`),
  one segment per transaction, numbered by a private `IdAssigner`. A batch closes only between two seconds
  (twice the events close it regardless). A failed batch is never retried: a segment write is not idempotent.
  Dev segments overlap the id ranges of live ones, which the archive supports.
- **Progress, cancel and shutdown.** One run at a time per server, on its own `Hawkeye-Dev` thread. A
  fixed-delay task on the `Hawkeye-Maintenance` thread, which exists only while a run is running, sends the
  progress line every 10 seconds; it is cancelled before the outcome is published, so no progress line follows
  it. `/hawkeye dev cancel`, or turning dev mode off and reloading, stops the run after its current batch;
  shutdown cancels and waits up to 10 s. What a run wrote stays.
- **Limits.** Fake data is permanent history: it is removed only by a purge (by time or world) or with the
  database. Block events are independent picks with no consistent block history, so a rollback over them runs
  but builds a world that never existed. Entity snapshots are about a tenth the size of real ones, so storage
  figures from fake data are indicative only.

## Block data

A block entity holds more than items and text: a spawner's mob, a head's owner, a banner's patterns, a name, the loot
table of a chest nobody has opened yet, a plugin's persistent data. `util.serialize.TileItems` copies it onto the item that places the block (`BlockStateMeta`,
`SkullMeta`, `BannerMeta`), which `DeferredPayload` serializes like any other item, so the data is stored in Paper's
version-safe form and never touches server internals. `BlockContents` reads it before a break and right after a
player's placement; `WorldWriter` writes it back after the block state and before the sign text and the items. Left
out on purpose: the items a block holds (recorded slot by slot), and hives, campfires and jukeboxes, whose bees, food
and record leave the block when it breaks. A block that has nothing of its own (a plain chest, a mob's head) has no
data stored. A head's custom name is not among it (`Skull` has no accessor for it before 1.21.8).

A sign's text, style and plugin data are fields of the sign payload instead: `Payload.Sign` holds the style after the
two texts and the plugin data (`PersistentDataContainer` bytes) after the style. An older build stops reading at the
field it knows, so nothing before it changes.

Breaking a container someone has open ends their session first (`core.service.capture.container.OpenContainers`):
what they moved is recorded before the break takes its picture of the contents, and what then drops is nobody's
withdrawal. The same holds for a minecart, boat or animal that dies with its items.

## WorldEdit edits

WorldEdit and FastAsyncWorldEdit change blocks without Bukkit events. `integration.worldedit.WorldEditEdits` listens
on WorldEdit's own event bus, where both post an `EditSessionEvent` per edit, undo and redo included, and joins below
masks and limits, so what those refuse is not recorded: plain WorldEdit at the stage next to the world
(`BEFORE_CHANGE`), FastAsyncWorldEdit at `BEFORE_HISTORY`, after its limits joined. It exists only when one of them is installed (`@ConditionalOnApi`;
`paper-plugin.yml` joins their class path), and feeds one `core.service.capture.edit.EditLog` per edit:

- **WorldEdit** sets blocks one by one through a chain of extents. `RecordingExtent` reads the block before, stamps
  the events, lets the block be set and queues them only when it changed. Stamping first keeps what the change sets
  off (a torch that pops off) after it. WorldEdit strips block data from what a player without
  `worldedit.anyblock.default-nbt` sets, so such a block is recorded without it; and it empties a container before it
  sets the same block again, which it reports as no change, so there the contents decide.
- **FastAsyncWorldEdit** hands whole chunks to processors on its own threads, while it holds the chunk's lock, for
  which the server thread may be waiting. `ChunkEdits` runs last of them and only copies: the state numbers and block
  entities of the blocks that change, before and after (`ChunkCopy`, about six bytes per plain block). That copy is
  queued as one entry (`QueuedEdit`) under one stamp, and the writer makes the events from it, a chunk section at a
  time. It never touches the world.

Before plain WorldEdit changes a container, what its viewers did so far is recorded, as before a rollback.
FastAsyncWorldEdit changes chunks on threads that must not touch an inventory, so what a player moves in a container
in the very tick an edit replaces its contents can be recorded for both.

A block that held something becomes two events, a break with its contents and a place, because one event carries one
payload; anything else is classified like every other change (`BlockChanges`). Setting the same state again is an
event only when the contents differ. Contents come as block entity NBT, which `TileNbt` turns into the payload
`BlockContents` would record: slots as items, a sign's text and style, and the block's own data as the item that
places it. The server restores a name, lock, loot table, sherds, bees and campfire food only from item components, so
`TileNbt` writes those too. A replaced block drops nothing, so bees and food are kept here, unlike for a broken one.

A mask keeps a block out of a FastAsyncWorldEdit edit but not the block entity data that was to go with it, which the
edit loads into the block that stays. `ChunkCopy` therefore also records the untouched places that have data both
before and after.

An edit can produce events faster than any database takes them. `EventQueue.awaitRoom` holds FastAsyncWorldEdit's
threads while edited blocks fill more than half of `writer.queue-capacity`, asked before each chunk (`processGet`) and
at the end of the edit (`flush`). Two things never hold an edit up. Single events do not count: with a writer that
hoppers keep busy, every edit on the server would wait for good, and with it FastAsyncWorldEdit's shared threads. And an
edit that has queued no block itself does not wait: FastAsyncWorldEdit asks for a chunk it only reads in the same way,
so `//copy` would wait for blocks others changed. A small edit sets its chunks only as it ends, so it waits there, or
many in a row would outrun the writer. FastAsyncWorldEdit tells the end only for parallel edits and only since 2.12.3;
elsewhere (`ChunkEdits.tellsEnd`) every edit waits before its first chunk, `//copy` too, but still only for edited
blocks. A thread that is
setting a chunk holds its lock and can still get there, when a mask looks at a block of the next chunk; `ChunkEdits`
sees that on the stack and does not wait. It never waits on a thread that runs the game, for an edit started on one
(that thread may be waiting for the edit), or for a writer that neither took nor stored anything for five seconds. A
source that waits for room wakes a writer that waits for a full batch. Edited blocks are counted apart from single
events, so an edit never takes the queue's room from what players do. An edit that may wait goes over the capacity by
the chunks it gathers before its first wait (`queue.target-size`) and those its threads are working on, instead of
losing them; one that may not is dropped, chunk by chunk, once as
many blocks wait as the queue holds events. What an edit still sets after the last write of a shutdown is not
recorded; the log says so once.

## Rollbacks

A rollback, restore, applied preview or undo changes the world and the events' `flags` together. What keeps them in
step, in `core.service.rollback`:

- **One operation at a time per server** (`RollbackTurns`, in the order they were asked for), from flushing the
  write queue until every flag is stored. Two at once would both read an event as not rolled back and both put its
  items back. Previews do not wait. Servers need no lock between them: each changes only its own worlds or zones.
- **Nothing runs on a gap.** A rollback, restore, undo, applied preview, new preview and a network job first ask the
  writer to store everything captured so far (`EventWriter.save`) and stop with `RollbackOutcome.Unsaved` when it
  cannot, or when spool files are not stored yet: planned without an event, they would return items
  that were already returned. With nothing to write, the writer proves with a heartbeat that the database takes
  writes, since a full disk still answers every read. It does the same for a question that comes after the last write
  it made: that write says nothing about the database of now. A preview that cannot be applied stays with its player. Lookups
  only need `flush`, and read what is stored when it fails. Events dropped from a full queue are gone and hold nothing
  back. `/hawkeye status` shows the same failure (`WriterStats.failure`), also for a write that has not been answered
  for five seconds; a rollback waits 15 seconds for one.
- **What a client shows of a preview is known** (`PreviewView`, one per player). One task per tick on the player's
  thread sends at most `rollback.blocks-per-tick` blocks (2,000 at most; the limit is per player, nothing limits all
  previews together): first the planned ones, then the real ones
  wherever something is left of a preview that ended or was replaced. It remembers the blocks it sent (`ShownBlocks`, a
  bit each), so nothing is taken back that was never shown, and a new preview is not hidden by the end of the one before.
  Applying a preview stops all of it, and it goes on afterwards. Chunks that are not loaded are passed over: the client
  gets the real blocks with the chunk. Real blocks are read on the thread that owns the chunk; on Paper, and mostly on
  Folia, that is the player's, so they are read and sent in one go. Those read in another region follow a tick later:
  they count towards the limit of the tick they arrive in, are dropped where a newer preview shows its own block by now,
  and are read again when a preview was applied meanwhile. A send or read that fails (a plugin that looks at packets, for
  example) is tried again in a later tick, after everything else and one chunk at a time, never in one packet with
  planned blocks. Planned blocks that did not get through hide nothing of an earlier preview: where the client may still
  show a block of one, the real block stays owed (`PreviewView.uncover`). After three ticks in a row in
  which nothing got through, first the rest of the preview is given up and then what is left to take back, with a
  warning in the log; the preview can still be applied or cancelled.
- **A preview is a picture.** Applying it reads its events again and drops those that another operation dealt with
  since. Undo works the same way on the ids the issuer's last operation flagged, never on its query alone, and within
  `UndoLimits`: items that were already gone from a container the operation replaced are not created again, what went
  with a container it removed comes back with that container, every container it replaced comes back as it was found
  (`UndoLimits.Displaced`: its state, name, lock and loot table, also when no event tells of it), what it dropped for
  lack of room is taken away again as far as it still lies there, and an entity's event is only ever reversed by a
  rollback. An event that someone else's operation has changed since leaves the undo (`UndoLimits.supersede`), and a
  block that operation set is left alone altogether. The events are read by their ids: whatever else the server recorded
  in the same time is read past and not kept in memory. `rollback.max-events` counts for an operation and, with the
  value it has by then, for what is left of a preview when it is applied; never for an undo. An operation asked for
  before an issuer's latest network job cannot be undone, whichever ends first (`RollbackService.sendingJob`); it can
  again when no server takes the job.
- **Every planned change carries its events** (`PlannedChange.events`), and the change answers for each of them:
  settled, or left alone with a reason (`Unapplied`). Only settled events are flagged.
- **Flags follow the world by about a second** (`RollbackFlags`): region threads hand over settled ids, the query
  executor stores them, a failed write is repeated until the database answers. On shutdown the running operation is
  stopped, with a log line that says to run it again for the rest, and its flags are stored before `onDisable`
  returns, which is before the server saves the worlds; a compaction of a SQLite database that holds them up is ended
  first. A server that is killed can still lose that last second, on either side. So does one whose database does not
  answer: `onDisable` waits up to 30 seconds for the last flags, then
  logs an error with the operation and gives up. Those events count as not rolled back, although the world has them.
- **An item event is made in full or not at all** (`ItemSelection`): with 57 diamonds in the only free slot, a
  returned 5 goes in and a returned 10 stays for later. Per container, items are taken out before others go in.
- **Containers are told apart** (`ContainerHistory`). A broken and replaced barrel is two containers: the changes
  inside the new one are reversed in it, then the old one comes back with the contents recorded when it broke.
  What else is in the new one moves along; it drops at the block when there is no room. So does an item that was to
  return to the new one and found no room there (`RunState.carry`). A container that a rollback turns into another kind
  of block (a placed chest into air) goes with what is in it. A deposit someone already took out of the replaced
  container is settled, not looked for in the one that comes back, and a withdrawal is returned only as far as the
  deposits next to it do not account for it. Of a container that came and went in between, what others had in it goes
  into the one that comes back: its contents when it broke, with what the player moved in it reversed and without what
  the player had placed it with (`LooseItems.reversed`). A restore takes out the same amount again. Where the rollback
  ends with a block that holds nothing, because the player's first change there came before that container, its contents
  drop. One that broke with exactly the contents of an earlier one of its type, without a placement in between, is that
  earlier one, put back by a rollback. What was put into a frame, a stand or a chest minecart that comes back is not a
  container block's, though one stood in the same place before or after it.
- **Contents have a time** (`ContainerSwap.Span`). Everything a run puts into a container is remembered with the time
  it was in one before (`RunState`), and an item event takes only from what was there at its own time. An old deposit
  that is missing is not taken from the contents of a later container; it is settled, since the next run could not tell
  the two apart. What an event takes is struck off (`RunState.taken`), and what moved along from half of a double chest
  can have been put in through either half. The ids of one second follow time at one position only, so between the halves of a double chest that
  second counts as unknown: such an event stays as it is and is reported.
- **Double chests** (`ChestHalves`). Blocks are set without physics, so the half next to a removed or returned one is
  split or joined here, as the server would, also across a chunk border: the neighbouring chunk is loaded when this
  region owns it. Items missing from one half are looked for in the other, but never among what the same operation put
  back there (`RunState.returned`). When both halves go, nothing is moved into the second for safety: it goes with
  what is in it, and an undo finds the contents of each half with its own block.
- **Order within a chunk:** items of containers about to be replaced, blocks, respawned entities, items taken out,
  containers that go for good, items put in, items of entities, removals. A placed half of a double chest so stays
  until the deposits in it are taken out, and is gone before anything is returned to the other half. A restore puts a
  deposit back before a chest beside it breaks again, for it may have been among the contents of that one: containers
  that come back where none stands, items, the other blocks, containers that go.
- **Room.** What does not fit into the half that is set goes into the other half of its double chest, and drops only
  when that is full, too.
- **Viewers.** Before a container changes, `OpenContainers` records what its viewers did so far and takes the change
  out of their session, so nobody is recorded as depositing what a rollback returned. For a double chest that means
  both halves: one of them may have been opened as a chest of its own. The same goes for a minecart or boat with a
  chest that a rollback removes.

## Threading

| Work | Thread |
|---|---|
| Capturing an event (block state strings, sign text, block data, entity bytes, copies of items) | The event's own thread (the owning region on Folia); never blocks |
| Capturing a FastAsyncWorldEdit edit | FastAsyncWorldEdit's threads, which wait while edited blocks fill more than half of the queue's capacity ([WorldEdit edits](#worldedit-edits)) |
| Queueing | Lock-free `EventQueue` of single events, the two ends of a transfer as one entry (`QueuedPair`) and whole edited chunks (bounded; overflow is counted, never blocks the game, and the writer warns once when it begins and tells the sum once nothing was dropped for 30 seconds: `DropNotice`) |
| Writing | One `Hawkeye-Writer` thread: drains the queue every `flush-interval` or at `batch-size`, serializes the copied items (`QueuedEvent.resolve`) that no `Hawkeye-Encoder` thread has yet, makes the events of edited chunks (`QueuedEdit.take`), resolves dictionaries, writes one transaction per batch (on SQLite up to 10,000 events while more wait), retries with back-off. While the database is not ready or during a back-off it sleeps (a full queue does not wake it; a flush request, the database becoming ready and shutdown do) and moves waiting events to spool files once a second ([Database outages](#database-outages)). At shutdown up to two `Hawkeye-Spool` threads write the files for it ([The shutdown spool](#the-shutdown-spool)) |
| The writer's statements (`core.queue.event.DatabaseCalls`) | One `Hawkeye-Database` thread, one statement at a time. The writer waits for the answer, but not forever |
| Serializing items ahead of the writer (`core.queue.event.AheadEncoder`) | `Hawkeye-Encoder` threads (one or two), only while at least 1,000 events with items wait; they end after 30 s without work. The events stay in the queue: the writer takes them in order and waits for one that is being serialized |
| Lookups, rollback planning, purge, jobs | The bounded `Hawkeye-Query` executor. A lookup past `lookup.timeout-seconds` interrupts its tasks; a read stops before its next segment or its next page of the hot table (`core.sql.Interruption`), never inside a statement |
| Sending a preview or the real blocks after it | The player's thread, a bounded number of blocks per tick and player; real blocks of a chunk in another region are read there |
| Applying a rollback/restore/preview | The region that owns each chunk (`core.service.thread.ServerThreads`), a bounded number of blocks and about 20 ms per tick (`ChunkApplier.TICK_NANOS`, shared equally by the workers of one operation that still have a chunk when a task is queued; each task makes at least one change); a chunk that is not loaded is loaded by the server's own threads first, and ahead of its turn. The changes for a world that is gone are counted on a thread of the JVM's own |
| `/hawkeye reload` (`core.service.settings.ConfigReloadService`) | One `Hawkeye-Config` thread, which ends after 30 seconds without work. Requests run in order, each reads the files after it was asked for; 16 wait at most, more are refused. When the server stops, waiting ones end as failed and the running one is given 30 seconds, but publishes nothing any more. At startup the files are read on the server's thread |
| A CoreProtect import | One `Hawkeye-Import` thread per run (reading, mapping, writing) and a `Hawkeye-Import-Pack` pool of 3 that compresses segment frames; both end with the run |
| Generating fake data (dev mode) | One `Hawkeye-Dev` thread per run (generating, numbering, writing) and a `Hawkeye-Dev-Pack` pool of 3 that compresses segment frames; both end with the run. The progress line is a fixed-delay task on the `Hawkeye-Maintenance` thread that exists only while a run is running |
| Leases, server heartbeat, network jobs, global settings | The `Hawkeye-Maintenance` thread; on a server engine a statement gives up after 60 seconds without an answer, and the server ends it before that (`Database.housekeeping`) |
| Starting the next write of rollback flags, ending a preview that ran out | One `Hawkeye-Timer` thread that never waits for anything, so a silent database that holds up maintenance does not delay them. The flags are written on `Hawkeye-Query`: while a silent database holds up all four of those threads they wait for one, until the server stops |
| The last flags, leases and job results when the server stops | A `Hawkeye-Last-Flags`, `Hawkeye-Lease` and `Hawkeye-Last-Results` daemon thread; the server waits 30 seconds at most for the flags, 3 for each lease and 3 for the results. A lease that was not given back expires; a job without a result is reported as failed after the next start |
| Automatic updates (`core.service.update.AutoUpdater`) | One `Hawkeye-Update` thread, which looks at the settings every minute and only downloads when `auto-update` is on ([Automatic updates](#automatic-updates)) |
| Replies to a command sender | The sender's own thread |
| Hawkeye's warnings, errors and crashes (`core.diagnostic`) | Sorted on the logging thread by a log4j filter on the root logger (no I/O, never blocks); one `Hawkeye-ErrorLog` thread writes `errors/` and `crash/`; one `Hawkeye-Webhook` thread posts first times to Discord (50 waiting at most) |
| The disk monitor (`core.service.disk`) | Timed on the `Hawkeye-Maintenance` thread, measured on the `Hawkeye-Query` executor (at most 10 s an answer), told to each player on the player's own thread, posted to Discord on one `Hawkeye-Disk-Webhook` thread that starts with the first message |
| Files waiting for review (`/he errors`, the notice on join) | Listed (and for `/he errors` read) on the `Hawkeye-Query` executor; the join notice only counts the folder listings. Marked reviewed (moved) on the `Hawkeye-ErrorLog` thread between two writes, or on `Hawkeye-Query` when the error log is not running; replies on the receiver's thread |

Capture inflates Paper's gzip item and entity NBT on the event's thread with one `Inflater` per thread
(`util.nbt.NbtGzip`), kept for the thread's life. Items are the exception: a moved item (a hopper or dropper
transfer, a container click, a drop or pickup, a virtual container move), a broken container's contents and a
player's inventory snapshot are copied on the event's thread (`core.service.capture.DeferredPayload`; Paper copies
a stack's components on write, so a copy is cheap) and serialized by the writer when it drains the event
(`DeferredEvent`) or by a thread ahead of it, once for both ends of a transfer. `ItemEncoder` remembers up to 4,096
items (8 MiB of bytes at most) and reuses their bytes for a similar stack of the same amount (hopper chains move the
same items again and again, many of them at the same time). A new item goes through `util.serialize.RawItemNbt`: the
server's own item codec, found by name, without the gzip that `ItemStack#serializeAsBytes` adds and Hawkeye would undo
(it took more than half of the time). The bytes are the same. The API serializes instead when a name is missing, when
the codec refuses an item, and for good once one of the first 64 items differs between the two.
A stack that cannot be serialized there is left out (a container slot, a snapshot slot and its items) or the event
is written without the item's data; the writer goes on. While the writer can neither write nor keep events on disk it
serializes queued copies ahead (`EventQueue.prepare`), so an outage holds bytes, not copies, and the shutdown spool
has little left to serialize. It does not walk the queue again before more was queued. When the time for the [shutdown
spool](#the-shutdown-spool) runs out, events are spooled without the items still unserialized (a snapshot keeps its
detail; a broken container's contents are lost, so its rollback places it empty) and a warning counts them. A full
queue drops
the whole event before anything is copied or an entity is serialized (`EventQueue.dropWhenFull`, for a transfer with
two recorded ends `dropPairWhenFull`), both ends of a transfer counted. What a broken container holds is copied first:
its viewers have to be settled in any case. A transfer whose
two ends are recorded is one entry (`QueuedPair`) that counts as two events: a queue with one free place drops both
ends, and no other thread's event comes between them, so the merger always sees them as one transfer. Whether a moved
stack has components at all is asked with
`ItemStack#isSimilar` against a plain stack of its type (`ItemTypes`): Paper's `hasItemMeta()` builds and drops the
whole `ItemMeta`. A copy is as deep as the server makes it: a plugin that changes a stack's custom data in place
through the server's internals (not the API) would race with the writer. Hopper transfers and pickups name their
containers from the inventory's own location (`ContainerLocations.of(Inventory)`: a block container's inventory
sits at whole coordinates), so Paper never builds a block state for them; an entity's inventory, and a decorated
pot's, chiseled bookshelf's or jukebox's (not `Container`s, not recorded), go through the holder.

Every executor is owned by a bean with a `Disableable` shutdown path, except the error log: `HawkeyePlugin`
opens it before the Spring context (so a context that fails to start is a crash file) and closes it last in
`onDisable`, after the context. Shutdown flushes the queue
(bounded by `shutdown-timeout`, counted from `onDisable` and checked between batches) and spools what could not be
written. A spool file still being written back stops there too and is stored at the next start.

### The shutdown spool

`onDisable` waits for the writer until five seconds after `writer.shutdown-timeout-seconds`, never longer: a host that
kills a server after a time of its own must find the events on disk. `ShutdownSpool` makes the most of it:

- **A file at a time.** The writer takes about 50,000 events from the queue (`EventQueue.drainLast`), merges and numbers
  them, and hands them to one of two `Hawkeye-Spool` threads, which turn them into bytes and sync the file. At most two
  files are being written. An edit of four million blocks is never in memory as events, and what is in a file is safe
  whatever happens next. Only the writer's thread numbers events, so ids and order are those of a normal batch.
- **Begin in time.** The writer stops writing to the database when the timeout is over, or sooner when so much waits that
  the seconds left would not do at 2 µs an event. The files are stored at the next start in any case.
- **Edits make way.** Before each event and each part of an edit it looks at the time that the single events still
  waiting (players, hoppers, everything that is no edited chunk) need, with the files that are being written before them
  and as long as the last few files took. When only that is left, the rest of the edits is left out, and an error says
  how many blocks are not logged. They also count as dropped. Then no item is encoded ahead any more either, since the
  writer would wait for it.
- **An edit that goes on** is recorded until the timeout is over or nothing waits any more. Then the queue is closed, and
  what the edit changes after that is not recorded; it counts as dropped.
- **A file that cannot be written** (a full disk) costs nothing by itself. The other file is finished, the events of the
  failed one go back to the head of the numbered ones with the ids they have, and the database gets everything until the
  timeout: the spool may have begun long before that. What is left then is tried once more in files. Only when that fails
  too it is lost; an error says how many events, and they count as dropped.

## Automatic updates

`auto-update` (off by default) polls; nothing calls a server. GitHub allows 20 webhooks for an event and only an admin of
the repository can add one, Jenkins keeps no list of subscribers, and most servers have no open HTTP port.

- **What is published.** The Gradle build puts `hawkeye-build.json` into the jar (`version`, `committed`: when the last
  commit on the first-parent line of `main` was made up to which it holds everything, in epoch seconds, `minecraft` and `java`: the oldest it runs on). `updateManifest` writes the same keys and the
  jar's `sha256` to `hawkeye-update.json` next to the jar. Jenkins archives both, `release.yml` attaches both to the
  release. `core.update.PublicSources` holds the two addresses: GitHub's `releases/latest/download/` and Jenkins's
  `lastStableBuild` of `main`. The jar is `Hawkeye-<version>.jar` in the same place. These names, keys and addresses are
  a contract with every released version: change one and older servers stop updating.
- **What is newer** (`entity.update.BuildInfo.isNewerThan`). Two releases compare by version. Otherwise `committed`
  decides, because a development build carries the quarter of its commit and a release the quarter it is made for. A
  hotfix released from an old tag keeps the tag's time, merged back or not, so it does not replace a later development build, whose database
  it could refuse. The same commit is never newer.
- **What is installed.** The jar is downloaded to `plugins/Hawkeye/update.part`, checked (SHA-256, and its own
  `hawkeye-build.json` must equal the published one) and moved into the server's update folder. Hawkeye jars already
  there are deleted first: Paper installs the first file whose plugin has the same name and leaves another one for the
  start after. Paper renames the installed jar to the name of the update.
- **When.** At startup, every 30 minutes, and within a minute after `/hawkeye reload` turned updates on or changed the
  type. Turning them off or changing the type also removes the jar this run put into the update folder (at the latest when
  the plugin stops), because Paper installs what lies there whatever the settings say; a jar somebody else put there
  under another name stays. A failure is logged once until something else happens; it is no error file.

## Database outages

Events go to the database, to files when it takes none, and to memory when the files cannot take any either:

1. **Database.** `EventWriter` numbers events and stores them in batches that ignore ids already present, so any batch
   can be sent again.
2. **Spool files** (`core.queue.spool`, `plugins/Hawkeye/spool/`). After a failed or unanswered write, or when the
   database was not reached five seconds after the start, the writer moves waiting events to disk about once a second.
   They are numbered first, so a file is stored as it is. `SpoolBacklog` writes the newest file anew (temporary file,
   `fsync`, atomic move) until it holds 2,000 events or 1 MiB, or the database is tried with it. So a file is always
   whole, and a quiet server adds about one per attempt (some 2,000 a day), not one per second. A
   crash loses what was not moved yet, the events of the second still open and what `MoveMerger` holds. At the start
   of an outage that is more: the first write fails only after `storage.connection-timeout-millis` (10 s) when the server
   is gone, and is given up after 15 s when it is silent.
3. **Memory.** Beyond `writer.max-spool-megabytes`, with less than 512 MB of disk space left, or when a file cannot be
   written, events stay in the queue up to `writer.queue-capacity`; more are dropped and counted. The spool a shutdown
   writes ignores both limits, because there is nowhere else to go.

Coming back:

- During an outage every attempt stores one spool file, always the one tried least: a file the database refuses for
  what is in it cannot hide that the database works again. Once it works, files are stored in turns with new events,
  and a refused file is tried again every 30 seconds.
- The numbering starts past the newest slot in the home database and the spool. If the database was never reached, its
  newest slot is not known; the numbering then starts after the second in which this run began. Only a clock that was
  set back since the last run can make ids collide there, and the later event is then ignored.
- A file is deleted after its events are committed; of a larger one the writer remembers what is stored until it stops.
  After a crash or a stop in between, or when the file cannot be deleted, all of it is stored again at the next start, and
  the ids that are there already are ignored.
- Events that were sent before (every spool file, and a batch whose attempt failed or was not answered) may also have been
  archived since, where the event table does not know them. `EventStore.writeAgain` stores those: it inserts first and
  asks the archive for the ids afterwards, in the same transaction, and takes out again what a segment holds. A row that
  is being packed makes the insert wait on every engine, so its segment is seen (`Database.lockingTransaction`). Other
  batches do not pay for this. A look at the archive before that transaction saves decoding segments inside it; on
  PostgreSQL it is a short transaction of its own, so that the server ends it when the archive is locked. An event that
  was on its way into a spool file at a shutdown and comes back because the file could not be written counts as sent
  before, whether it was or not.
- Builds up to 26.4 did not look into the archive, so a database may hold an event in both. A read shows it once, a
  count adds both. `setRolledBack` marks every copy it finds, also when the segment with one of them was replaced before
  it could be looked at, and sending the events again removes the one in the event table, whose mark goes to the
  archive. Copies that differ already (only one is marked, from a rollback of an older build) are not searched for:
  nothing tells which of them is right.
- `/hawkeye status` tells of the outage until the first events are stored, then how many still wait on disk.

A statement without an answer is the hard case, because nobody knows whether it will be committed. The writer goes on
after 15 seconds (`EventWriter.PATIENCE_MILLIS`; one second once an outage is known). The batch of that statement gets
a spool file of its own, which is deleted if the statement succeeds after all. Nothing else is asked until it is over.
An answer that comes late is accounted for once: for a part of a spool file the writer remembers that this part is stored,
and events that could not get a file (`max-spool-megabytes` 0 or reached, or a disk that refuses) leave memory. Until they
have one, nothing behind them goes to the disk either. A batch, and what one file takes at once, is limited by the bytes
of its payloads too (16 MiB and 1 MiB; a single larger event goes alone), because a file is encoded in memory.
On MySQL, MariaDB and PostgreSQL the connection is given up after 60 seconds without an answer
(`Database.answeringWithin`); one that dies while a batch is being sent lasts until the system gives it up. PostgreSQL
ends a statement of the writer's transactions itself after 45 seconds, and MySQL and MariaDB end each of the writer's
waits for a lock after as long, or the server would wait for the lock without a client and keep the connection. A SQLite
file reports a lock by itself. Only a write ends an outage: a full disk still answers reads.

There is no second database to fall back to. SQLite as the fallback would need the same replay, resolve every
dictionary twice, and stored about a fifth as many events per second (`docs/knowledge/storage-and-archive.md`). What is
in the spool cannot be looked up until it is stored.

## Disk monitor

`DiskMonitor` measures the disk of the home database every `disk-monitor.interval-minutes` (it checks every minute whether
it is time to or the settings changed). Remote shards are the home of
other servers, which watch them. `DiskProbe` measures, and the first of these that answers counts:

1. SQLite: the file system of the file.
2. `storage.disk-query`, when set. Nothing else is tried then. It belongs to `storage`, so it is neither shared nor
   editable in game: `hawkeye.settings` must not be a way to run SQL.
3. What the engine tells: MariaDB's `information_schema.DISKS`, or `pg_sys_disk_info()` of PostgreSQL's `system_stats`
   extension. The mount with the longest path that leads to the data folder is the one.
4. The data folder on this machine, when the server demonstrably runs here: MySQL and MariaDB have the same host name, a
   local address and a folder that exists here; PostgreSQL has a local address at both ends, a backend process that exists
   here and the folder. A tunnel or a container behind a local port fails one of these.

Otherwise the disk is not known, and the status and one INFO line say why. Hawkeye never runs a program on the database
host itself, even where its user could (`COPY ... FROM PROGRAM`).

The percentage is that of `df`: used of used plus free, without the blocks reserved for root.

**Trend.** `DiskTrends` takes the median of the slopes between all pairs of measurements (Theil-Sen) over the last hour, six
hours, day and week, each thinned to 24 points, so a dump that comes and goes hardly moves it. A forecast warns only up to
three times as far ahead as the history behind it, and only when the newer half of the stretch, its newest step and the
stretch without its largest step each forecast the same: a dump that is on the disk already is a step, not growth. One that
is written for a quarter of an hour or longer looks like growth, and is told when the disk would be full that soon at its
rate. The price is that growth in rare bursts may be told only at `warn-percent`. The shortest stretch that is backed so far
wins. `DiskHistoryFile`
keeps a week in `plugins/Hawkeye/disk-history.txt`, written every 15 minutes and at shutdown, under a hash of engine,
address and place: the history of another database is not continued.

**Alerts.** `DiskAlerts` is a pure state machine: HIGH at `warn-percent`, again for every further 2 percent and every
`reminder-hours`; FILLING when the disk will be full within `forecast-hours`, at most once per reminder period; RECOVERED
2 percent below the limit. While the disk is not known nobody is told on join, and what was told already still counts.
`DiskNotices` tells players with `hawkeye.disk`, `DiskNoticeListener` those who join while it
lasts, and the console gets one line that the error log does not file.

**Webhook.** Every server tells its own staff; the holder of the lease `disk-webhook` posts (`DiskPosts`; an SQLite file
has one server and needs no lease). Renewing the lease is a write,
which a full disk refuses: then the last answer counts, and a server that never had one posts, because two messages are
better than none. A server that takes the lease over catches up on the last alert it left to the holder, unless that is
older than `reminder-hours`, because the holder may have been gone already. So it does when the webhook is set after the
alert. Discord is tried five times, a minute apart, when the failure is a temporary one.

## Multi-server and sharding

- **One database, many servers.** Point every server at the same MySQL/MariaDB/PostgreSQL. Each
  registers its `server.name` and gets a node id; ids, dictionaries and worlds never collide. Every
  server sees every other server's events within one flush interval (what hoppers move: up to
  `logging.hopper-merge-seconds` later). Concurrent starts serialize schema
  migrations with a MySQL/MariaDB session lock or a PostgreSQL transaction advisory lock before reading
  the version. This prevents a late starter replaying early DDL. Dictionary resolution can retry a
  deadlock up to twice before handing the failure back to the writer. The same limit applies to the
  database-only flag transaction of a rollback, which also repeats when the archiver replaced a segment it was
  about to flag, and when MariaDB 11.6.2 or later finds that another server changed its flags first. InnoDB uses locking
  reads of both the segment and its flags to pick up other owners' recently committed changes. A flag change locks a
  segment, then its flag row, and takes several segments in the order of their first event id; a purge deletes them in
  the same order, all segments before the first flag row, so the two wait for each other and never end in a deadlock.
  Server and network settings stay fixed across reloads so the writer, job runner and renderer share one identity.
- **Shards.** A large network splits servers over several databases. A server writes only to its
  home shard (`storage`) and lists the other shards under `network.shards` (read access plus job writes for remote rollbacks). Lookups
  with `s:<server>` or `s:#network` run on every shard that holds those servers, in parallel, and
  the newest-first pages are merged by descending id, then ascending recorder name. A command or dialog
  page cursor stores both. Each shard may have one row tied with the previous page's last id, so it reads
  that row too and only keeps it if its recorder sorts later. The existing API's numeric cursor still
  excludes every tie. A named lookup resolves each shard's registry inside that shard's read, isolating
  failures. A finite archive count budget is split between a shard's disjoint filters.
- **Zone ownership.** `network.zones` maps disjoint, inclusive world rectangles in a scope to server names.
  `ZoneQueries` intersects the query with owned areas before counting, reading and planning. Unfiltered
  local reads still see the entire scope. Named reads use the selected owners. Unassigned locations
  remain visible in scope and network reads. `EventLocations` uses the server dictionary populated during
  the read. For imports an unzoned scope is a definite destination only when its sole live registration
  has that name. Otherwise the label is the scope and a router requiring `{server}` gets no click.
- **Teleport.** With `lookup.teleport-command`, `TeleportLinks` strips nested click events from the rendered
  location and gives a player with `hawkeye.teleport` one Adventure run-command event. Only the router
  acts on click. X and Z are centred and Y is unchanged. With the option blank, message templates retain
  their clicks. See [network deployment](multi-instance.md).
- **Network jobs.** A server can only change its own worlds. `rollback`/`restore` with a server
  filter becomes one `job` row per selected zone owner in its shard. Unzoned replicas share a single job
  per scope and shard, preferring the issuer then the most recent heartbeat. Import and dev nodes cannot
  claim jobs. Query version 3 carries a sorted representation of the scope's ownership map. A target
  with a different map refuses it, as do older builds. A zoned server also refuses a pending unguarded
  job. Scopes without zones retain versions 1 and 2. A query with `ench:`, `data:`, `custom:`, `text:` or
  `ct:` is version 4, zoned (with the map) or not, so a build before those filters refuses it instead of
  rolling back more. Action exclusions, coordinates, chunk radii and selections arrive as an action set and
  a box and need no version. The target claims the row
  atomically (`UPDATE ... WHERE status = PENDING`), applies it, and writes the result (on the
  `Hawkeye-Maintenance` thread, never on the region thread that finished applying it); the issuer
  reports progress and the result to the sender.
  The jobs of one issuer are inserted in the order of their commands (`IssuerQueue`): the target applies them by id, so
  an insert that overtakes another one would swap a rollback and its restore. The next dispatch of an issuer begins when
  the one before it is over, stored or failed. Dispatches take two of the four `Hawkeye-Query` threads at most, however
  many issuers there are and however slow a shard is: lookups and rollback marks need the others. Issuers without a
  thread take turns, one dispatch each. Those that wait hold no thread and no place in the pool; above 256 of them, or
  with a full pool, the sender is told "busy". Each statement gives up after 60 seconds without an answer, since others
  may wait for it. A write can go through although its answer is
  lost, so a claim carries a random id of the server's run in `result`, which is unused until the job ends. A poll
  starts the pending jobs it can claim, and a running one only when it has this id and was not started yet. When a claim
  fails without telling whether it was taken, the poll ends there: a restore must not overtake the rollback that was
  asked for before it. A job that another run claimed is left alone and the next one is started. The jobs of one issuer
  are applied one after another, in the order they were asked for: while one is applied, the later ones are not claimed,
  and the poll that starts the next begins as soon as it is over, whether its result could be written or not. The jobs
  of others do not wait. A stopping server claims nothing, although the polls go on until its threads end and
  the job that the stop cuts short wakes one: the plugin calls `NetworkJobService.stopClaiming` before its first bean
  stops, because the event writer may drain for many seconds before the rollbacks stop, and every claim also asks
  `JobRunner.accepting`, which is false once the server has disabled the plugin or the rollbacks have stopped. What was
  not claimed runs after the next start. A claim that was on its way to the database already can still go through; that
  job is reported as failed. The end is written only while the job runs under this id, so repeating it
  is harmless, and it is repeated (after 1 second, doubling up to 60) until the database has it. Until then the job
  counts as running and the issuer hears nothing. A running job of this server with any other id was claimed by an
  earlier run, because two live servers never share a name. It is never started, as the world may have changed for it. A
  poll that reads one marks it as failed, whatever time is on it: a claim can arrive after the restart, and a clock can
  be set back. The poll reads the server's open jobs anyway, so looking for them costs no statement.
- **Bus.** `network.bus` delivers "job queued" and "job finished" notifications instantly over Redis
  pub/sub. The database stays the source of truth: every server also polls its pending jobs every
  `network.poll-interval-seconds`, so a lost message only costs latency (wake-ups that arrive before a poll begins share it), and `bus: none` works with polling
  alone. `core.bus.RedisLink` owns everything a connection needs (Lettuce's client and Netty threads, one connection
  that listens and one that publishes) and closes all of it when any step of opening fails, also with a `LinkageError`.
  Closing waits 2 seconds for the client and 2 for the threads. A thread that is still in a host name lookup then ends
  by itself after it. `SyncBus.connected()` is true only while the server has confirmed the channel of every handler on
  the connection that is open now, so not between connecting, or connecting again, and the answer to the subscriptions.
  `SyncBus` retries every 30 seconds, except after a `LinkageError`: the server's Netty wins over the one Lettuce
  brings, so that means a client that does not fit this server, and it is reported once.
- **Credentials.** `storage`, each shard's `storage` and `network.redis-uri` may read their secrets
  from environment variables (`${NAME}`, `config.env.EnvReferences`); the configuration object keeps
  the text as written and resolves it only where a connection opens (`StorageSettings.login`,
  `NetworkSettings.redisUri`). MySQL/MariaDB and PostgreSQL pools get a `core.sql.RedactingDataSource`:
  the user, password and parameters are its driver properties only, and every driver exception passes
  through `util.redact.Redactor` (`util.redact.RedactedErrors` rebuilds a graph that names a credential).
- **Mixed builds.** Every server sharing a database must run a build that reads what the others write. A
  build refuses a database whose schema version is newer than its own (`MigrationResult.DatabaseAhead`: it logs
  an error and writes nothing until it is updated), and a change to what is stored that an older build cannot
  read takes a new schema version for that reason, even without a table change. Schema version 9 is such a
  version: archive format 3 segments and rolled-back ordinals stored as runs. A server already running an older
  build checks the version only when it starts: until it is updated, its reads of newer segments fail with an
  error (nothing is misread or overwritten).
- **Global settings.** With `global-settings.enabled` on a server database, the shared sections of `config.yml`
  and all of `commands.yml` are rows of `setting` (`config.provider.GlobalSettingsCodec`: the configuration is
  written by ConfigLib, the shared keys are read from that text, and rows go back in the same way, so every
  value goes through the files' own reading and validation). `core.service.settings.GlobalSettingsService` polls
  the table every `global-settings.poll-seconds` on the maintenance thread, adds the keys it lacks from its own
  files (insert ignoring duplicates, so the first server wins) and hands the rows to
  `HawkeyeConfigProvider.applyGlobal`, which publishes the files with the rows in place, or refuses them whole and
  keeps the previous snapshot. The last applied rows are cached in `global-settings-cache.yml` and applied in
  `@PostConstruct`, before the command registry reads the aliases. `/hawkeye settings` (`ui.settings`) writes
  only changed keys, after `HawkeyeConfigProvider.checkGlobal` validated them over the table as last read. A key
  the save leaves alone that is broken in the table is checked at its active value instead, so each section of a
  table with several broken keys can be saved and repaired on its own; the editor finds a section's broken keys
  from the problems (`GlobalSettingsCodec.names`) and writes their shown values.
- **Leases.** Maintenance that must run once per shard (auto-purge, archiving) takes the `lease`
  row; the holder renews it, and another server takes over when it expires. A stopping server gives its leases back,
  but waits only 3 seconds for each (`LeaseRepository.RELEASE_LIMIT`). A lease that the database grants only after that
  goes back as well, and nothing is purged or packed under it (`HeldLease`). A lease is given back only with the
  `expires` it was taken with, so a statement that arrives late does not delete the lease of the same server after its
  restart.
