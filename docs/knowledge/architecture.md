# Hawkeye Architecture, Capture & Concurrency

## Hawkeye facts (verified 2026-11-16)

- The design contract (storage format, threading, multi-server protocol) is `docs/architecture.md`;
  change it in the same commit as the code.
- ConfigLib 4.8.1 fills a record component that is missing from the file with `null`/`0`, not with
  the record's no-argument defaults, so a key added in a later version would break every existing
  file. Settings are `@Configuration` classes with field initializers, read through Lombok
  `@Getter @Accessors(fluent = true)` (`config.storage().type()`), plus `@EqualsAndHashCode` so a
  reload can tell which restart-only sections changed.
- PostgreSQL identities and InnoDB auto-increments consume an id even for an insert that conflicts
  (`ON CONFLICT DO NOTHING`, `ON DUPLICATE KEY UPDATE`). Dictionary interning and server registration
  therefore select first and insert only what is missing: node ids end at 1023.
- MySQL's `>>` is a logical 64-bit shift and SQLite/PostgreSQL's is arithmetic, so SQL on packed
  positions only extracts low bits (`(pos >> n) & mask`), which agree on all three.
- SQLite creates its database file but not missing folders; `DatabaseFactory` creates them.
- SQLite query plans for the lookup shapes are asserted in `EventSqlPlanTest` (area: index range scans
  on `(world, pos)`; one block: one seek; whole worlds: the primary key, because `(world + 0)` keeps
  the position index out).
- Storage footprint on SQLite (`StorageFootprintTest`, 60,000 random block events numbered by
  `IdAssigner`), verified 2026-11-16 with archive format 2: hot rows about 73 bytes per event, archived
  about 6.2 (one segment), CoreProtect's relational `co_block` layout about 80. Random positions and
  types are the worst case; the codec stores replayed real history in about 1.2 bytes per event. Since 2026-12-08 the test
  subtracts each side's empty schema (every table and index holds pages before its first row, so schema version
  8's `text_segment` alone added 0.14 bytes per event to the whole-file figure): hot 71.7, archived 4.7,
  CoreProtect 79.9. With archive format 3 (2026-12-10): archived 4.4.
- Full-scale footprint (`StorageBenchmark`, opt-in: `HAWKEYE_BENCH_EVENTS`, `HAWKEYE_BENCH_DIR` on disk,
  optional `HAWKEYE_BENCH_DAYS`; set `SQLITE_TMPDIR` off `/tmp`). It numbers ids through `IdAssigner`
  and archives with the default settings once a simulated minute. The 100M-event figures measured with
  the per-region format 1 no longer apply; re-run it for format 2.
- Replay benchmark (`ReplayBenchmark`, opt-in; `scripts/bench/reference-export` turns a packed database
  of the `ericlmao/CoreProtect` fork into the row files it reads). Verified 2026-11-16 on the owner's
  reference database (1,398,675,414 packed rows over 59 days, 3,397,459,968 bytes, 2.43 B/row): Hawkeye
  stores the same events in 1,517,871,104 bytes (1.085 B/event, 5,337 segments, bodies 1,490,269,827,
  headers 19,135,618). Bulk mode packs about 270,000 events a second with 5 threads (about 85 minutes
  in all); live mode (hot table plus archiver) about 18,000 and gives the same segments. The run is
  split by `HAWKEYE_REPLAY_DAYS` with `HAWKEYE_REPLAY_RESUME=1` (20714-20729, 20730-20740, 20741-20773)
  because a background command on this host ends after two hours. Lookups on the full database, warm,
  host at load 6, before the place index: a player's newest 10 events 18 ms, radius 5 at a busy block
  133 ms, the last hour 106 ms, a block with little history 270-320 ms, a block never touched in the
  busiest chunk 3.9 s (14 s cold: one unit per segment).
- Segment index on that database (schema version 5, verified 2026-11-17; `lookupsOnAKeptDatabase`
  catches the index up first): catch-up 583 s for 5,337 segments. 29,353 region rows (5.0 MB of
  bodies, 7.2 MB of pages), 14,699 busy-chunk rows (29.6 MB, 37.0 MB of pages; 2.0 KB on average, 128 KB
  at most) and 7,573 actor rows (0.19 MB, 0.5 MB of pages): 44.7 MB of pages, 2.9% of the file, which
  is 1,563,283,456 bytes with it (1.12 B/event; the reference is 3,397,459,968). SQLite rowid tables:
  as `WITHOUT ROWID` tables the version-4 rows took 37.9 MB against 29.8, since an index b-tree row
  keeps only about 1 KB of a 4 KB page before overflowing.
- Lookups on that database, version 5 against version 4 (buckets only, no actor index), each build three
  times in alternating runs at load 1.4-1.8, warm, median of 15 repeats per run, in ms as page of 10 /
  open (page then the 16-segment count) / exact count. A block never touched in the busiest chunk
  0.5 / 1.0 / 0.4 (unchanged; 3.9 s without any index). The busy block (6,101,539 events) 8.4 / 36 /
  2,394 (was 14.7 / 44 / 2,602). A block with 328 events in a chunk of 488 segments 11.6 / 31 / 92 (was
  22.2 / 40 / 179; 3 body reads a page instead of 20). A block with 195 events in the busiest chunk
  18.3 / 38 / 557 (was 44.4 / 65 / 879; 9 body reads instead of 40; it is in 165 segments, the plan
  names 784 where buckets named 1,196, so its exact count still reads bucket candidates for the 101
  segments older than its newest 64). Radius 5 at the busy block (16,111,922 events) 18.6 / 64 / 5,860
  (was 32.6 / 82 / 6,666). A player in 1 segment 3.3 / 4.6 / 1.0 (was 225 / 475 / 213: every header was
  tested); a player in 2 segments, the median of the 7,452 players, 3.2 / 4.6 / 1.3 (was 147 / 350 /
  201); a player in 3,324 segments (31,629,010 events) 5.9 / 29 / 7,313 (was 6.4 / 35 / 7,097). A plan
  costs 0.2-0.4 ms for a place and under 0.1 ms for an actor. In the plugin the page and the count run
  side by side on the query pool, so a reply waits for the slower of the two, not their sum.
- Timing on this shared host: one run's median of three repeats moved by 2-3x between runs (a lookup of
  a few milliseconds is drowned by one collector pause after the multi-second exact counts), which
  once looked like a 40 ms regression that was not there. `ReplayBenchmark` now takes the median of 15
  repeats for lookups under 300 ms; compare two builds by alternating them (a `git worktree` of the
  old commit with the same benchmark code) and taking the median of three runs each.
- Benchmark copies: `~/.cache/hawkeye-bench/replay-v5` is migrated to version 5 and indexed;
  `~/.cache/hawkeye-bench/replay-index` stays at version 4 (indexed, buckets only) for comparisons with
  commit `282c7fd`; `~/.cache/hawkeye-bench/replay-full` is the version-3 file without an index.
- An index format change takes new table names on purpose (version 5 renamed all four and dropped the
  version-4 ones): an older build then fails on its first index statement instead of misreading rows,
  and the migration needs no "empty and reset" step. The archiver's catch-up indexes a migrated
  archive again; lookups stay correct meanwhile.
- Deferred to the next index schema revision (2026-12-10 compression audit, not done with archive format 3 because
  an index row format change needs new table names and a catch-up): splitting `PlaceChunk` and `PlaceRegion`
  bodies into one stream per field (keys, flags, exact firsts, gaps, lengths, older runs) before zstd 9 measured
  -18% of `block_segment` bodies on the 10 million item-event database (7.3 MB of 40.1), -3.3% on the replay
  database's, and `region_segment` -7.3%, with 1.2-1.7x faster compression. Coarser splits (4 streams) were worse
  on the replay database (+2%).
- `PlaceChunk.EXACT_SEGMENTS` (64) trades bytes for read precision: per busy-chunk position, the newest
  64 segment ids are exact and older ones are buckets of 16. Measured on the full replay database's
  27,082,679 busy-chunk positions (126,965,244 position-segment pairs; study with zstd 9, later
  confirmed by the real index: 29.6 MB): buckets alone 18.1 MB and 3.34 times the segments holding a
  block; newest 16 exact 27.0 MB and 1.94; 64 exact 29.8 MB and 1.75; 256 exact 34.7 MB and 1.57;
  every id exact 50.9 MB (largest row 769 KB). The raw size is about the same for every choice, so
  decoding costs the same. 21.0 million of the positions are in one segment and 99.5% in at most 64.
  Coding positions by their rank among the chunk's own segments, or as bucket runs plus bit masks,
  saved nothing over exact runs (46-49 MB for every id): the cost is the flicker of a few positions
  touched in thousands of segments.
- Reading 5,337 rows of three longs through sqlite-jdbc costs about 3 ms (every column is a JNI call),
  as much as the rest of a short lookup: a read that names many segments therefore walks the covering
  index in reading order page by page (`SegmentPages.WalkedPages`, 64 ranges first) instead of reading every
  segment's id range up front. The first statements of a lookup by an active player cost 0.5 ms either
  way (state row 0.07, actor row 0.09, 64 ranges 0.16, 4 headers 0.2; the keyset page of 32 headers
  0.5 plus 1.6 to parse them when they are not cached).
- `ReplayBenchmark.lookupsOnAKeptDatabase` reports: `placeIndexCatchUp`, `placeTables` (rows, body bytes
  and `dbstat` bytes of the four index tables), `lookups` (per "open ..." entry also `page`, `bounded
  count` and `exact count` apart; three players chosen from the headers: the fewest, the median and the
  most segments) and `placeProfile` (plan time, candidate count, body reads of one page).
- Embedded servers for `ServerDatabaseIntegrationTest` live in `~/.cache/hawkeye-ref/dbs`: MariaDB
  (`mariadb/bin/mariadbd --no-defaults --datadir=$PWD/mdata --basedir=$PWD/mariadb --port=33069
  --bind-address=127.0.0.1 --socket=$PWD/mariadb.sock`,
  `HAWKEYE_TEST_MYSQL=mariadb://root:@127.0.0.1:33069/hawkeye`) and PostgreSQL
  (`pg/bin/pg_ctl -D pgdata -l pg.log -o "-p 54329 -k $PWD" start`: the port is not in `pgdata`, a plain
  `start` listens on 5432 with its socket in `/tmp`; trust auth, role `hawkeye`, database `postgres`:
  `HAWKEYE_TEST_POSTGRES=postgresql://hawkeye:@127.0.0.1:54329/postgres`).
- That reference database was copied while its server ran: the file is one page shorter than its header
  says (the last page was in the write-ahead log) and SQLite calls it malformed. Appending one page of
  zeros (8,192 bytes) to a copy makes every packed row readable.
- Archive: SQLite, MySQL/MariaDB and PostgreSQL all slice a blob with 1-based `substr(body, from, len)`;
  `LENGTH` of a blob is its byte count on all three. `ROWS` is a reserved word in MySQL 8, so the flag
  column is `ordinals`. SQLite's `segment.id` is `AUTOINCREMENT` so a deleted segment's id is never
  reused (the header and shared-frame caches rely on it). Two databases
  hold byte-identical segments only when they interned dictionaries in the same order: `writeArchived` and hot+compact give
  equal bytes only for the same input order (type ids are interned in batch order).
- Archive lookups on the replay database (`ReplayBenchmark`, 26.0 million real events in 100 segments,
  SQLite, warm "againMillis", measured 2026-11-16 on the shared build host at load 5-7, so a run varies
  by up to 2x; before = full-unit decode, after = column matching first plus the unplaced-region list):
  busy block newest 10: 14 -> 8-22 ms; its next page: 8 -> 5-20; a block touched once in a quiet chunk:
  846 -> 16-37; the same in the busiest chunk: 893 -> 105-204 (usually about 105-130); radius 5: 4 ->
  3-12; count of a day at the busy block (616,596 events): 879 -> 106-134. The region list added 15,956
  header bytes (296,593 -> 312,549, about 160 per segment); the body bytes are unchanged (30,158,764).
- Per segment, for the busiest-chunk block lookup (about one placed unit per segment): the SQL fetch of
  the unit by `substr` is about 0.5 ms through JDBC, zstd on the scalar frame 0.15 ms, column decoding
  and matching about 0.45 ms before stopping at the area's last key (placed rows are sorted). Decoding a
  segment's shared frames (ids) costs about 7 ms, which a read now pays only when a row matched.
  SQLite materializes the whole body (about 300 KB) for `substr`: 0.10 ms per call whether it takes
  20 bytes or 20 KB, against 0.016 ms for the header and 0.15 ms for the whole body (Python's sqlite3
  on the same file), so about a fifth of the SQL fetch and under a tenth of a per-segment read.
- `./gradlew test` with only environment variables changed is up to date and does not run again; time
  benchmarks with `--rerun`.
- ConfigLib (through the engine's `Configuration.config`) writes the file back on load: a removed key
  (`archive.batch-events`) is dropped and new keys are added with their defaults.
- Every key `config.yml`, `messages.yml` and `commands.yml` write, in written order, is pinned in
  `src/test/resources/gg/moonrise/hawkeye/config/provider/written-keys.txt`
  (`HawkeyeConfigProviderTest.writtenKeysAreTheOperatorContract`): a new key gets a line there in the same change, and
  a renamed, removed or moved one fails the test. `HawkeyeConfigProviderTest` runs the provider on a bare
  `MockBukkit.createMockPlugin` (it only reads `getDataPath()`), not on a full plugin load.
- Paper 26.3's `UnsafeValues#serializeEntity` rejects an entity that is no longer valid unless it is
  passed `EntitySerializationFlag.FORCE`, and a mob in its `EntityDeathEvent` is no longer valid.
  `ForcedEntitySerializer` passes it (before, `/kill`ed zombies, villagers, cows and skeletons were
  stored without entity bytes; armour stands worked). The flags exist from Paper 1.21.4; before,
  `PlainEntitySerializer` calls `serializeEntity(entity)`, which on 1.21.1 (`CraftMagicNumbers`, server
  bytecode) checks nothing but the type and saves the entity as it is, a dying mob included.
- Item and entity payloads (verified 2026-11-16): `ItemStack#serializeAsBytes` and `serializeEntity`
  return gzip NBT (`1f 8b`), and `deserializeBytes`/`deserializeEntity` read only gzip. Hawkeye stores
  raw NBT (`0a`) and gzips it again on read (`util.nbt.NbtGzip`); gzip rows from earlier builds read
  as they are. MockBukkit's `serializeAsBytes` returns Java serialization (`ac ed`), which passes
  through unchanged.
- Paper writes some entity keys with a dot in the key itself at the top level (`Paper.Origin`,
  `Paper.OriginWorld`, `Paper.SpawnReason`, `Spigot.ticksLived`, `Bukkit.updateLevel`), not as nested
  compounds, and writes `attributes` in hash order (it differs between identical mobs).
- Entity normalization rule (`util.serialize.EntitySnapshots`): strip only what a respawn resets, re-rolls or
  gets from the event row: UUID, motion, fall distance, fire, air, on-ground, portal cooldown, hurt and
  death timers, spawn bookkeeping (`Paper.Origin*`, `Spigot.ticksLived`, world UUIDs), the knockback
  timer, combat memory (`last_hurt_by_*`, anger), `EggLayTime`, the villager
  `golem_detected_recently` memory, `random_spawn_bonus` modifiers; `Health` of a dying entity; `Pos`
  and `Rotation` of a `Mob` only. Attributes are sorted by id. Minecraft loads every stripped tag as
  absent: a respawned kill has full health, no fire, zero fall distance (checked with vanilla
  `/execute if entity ... nbt=` in `scripts/smoke/kill-rollback.txt`). Kept on purpose: variants, sound
  variants, `LeftHanded`, baby state, names, equipment and drop chances, villager data and gossip,
  the zombie `spawn_reinforcements` base (rolled at spawn, but gameplay state), persistence, AI flags,
  tags. `random_spawn_bonus` did not appear on `/summon`ed mobs in 26.3.
- Measured 2026-11-16 on Paper 26.3 build 253 (`kill-rollback.txt`, 401 kills of 11 farm types plus
  babies, named and equipped mobs and an armour stand; zstd level 19 over the concatenated payloads):
  about 500 bytes raw per kill and 6.8 bytes per kill compressed together. Compressed per type alone:
  spider 9.3, enderman 9.8, iron golem 10.0, cow 10.5, creeper 10.6, sheep 11.4, skeleton 12.1,
  chicken 14.3, pig 14.6, villager 14.6, zombie 18.4 (babies, named and equipped ones, the random
  reinforcement chance). The same normalized snapshots gzipped one by one cost 49 bytes per kill
  compressed together. Items: 108 hopper moves of identical named, enchanted swords are 193 bytes raw
  and 1.4 bytes each compressed together; a broken chest of 27 of them is one 5.3 KB payload that
  compresses to 229 bytes (8.5 per item).
- Real-server smoke runs wait several commands after `forceload` before cleaning up (entities load
  after the chunks), and select the whole force-loaded area: mobs walk to its edge in a minute. Iron
  golems kill zombies and zombies hunt villagers within about 60 blocks, so `kill-rollback.txt` keeps
  them 200 blocks apart. 26.3 prints `Count: N` (capital C) for `/execute if entity`.
- This Linux build host has no JDK 25 and no Docker. `settings.gradle.kts` applies the foojay toolchain
  resolver, which downloaded Temurin 25 into `~/.gradle/jdks`. SQLite runs for real in every storage
  test.
- `ServerDatabaseIntegrationTest` (and `ArchivingServerDatabaseIntegrationTest` for what an archiving pass reads and
  deletes) runs the storage scenarios on real servers when
  `HAWKEYE_TEST_MYSQL` / `HAWKEYE_TEST_MARIADB` / `HAWKEYE_TEST_POSTGRES` hold
  `scheme://user:password@host:port/database`; otherwise it is skipped. The first also takes a MariaDB. A change to a
  transaction is run with MariaDB before and after 11.6.2, which differ ([multi-instance](multi-instance.md)). Without
  Docker, real servers come from Maven Central binaries: PostgreSQL from
  `io.zonky.test.postgres:embedded-postgres-binaries-linux-amd64` (a `.txz` with `initdb` and
  `pg_ctl`) and MariaDB from `ch.vorburger.mariaDB4j:mariaDB4j-db-linux64` (`scripts/mariadb-install-db`
  and `bin/mariadbd`), unpacked under `~/.cache` and started on local ports. Verified 2026-11-16 on
  MariaDB 11.4.5 and PostgreSQL 18.6.
- Player-side real-server check (2026-12-19): `scripts/smoke/give-player.js` joins a mineflayer bot (npm
  `mineflayer` 4, installed in a scratch folder; it speaks 1.21.1 to 26.1, not 26.3) to an offline-mode Paper
  server and plays `/hawkeye give` through: it passed on Paper 1.21.1 (drop, lookup, the button's `run_command`,
  the sword back with `custom_name` and `sharpness` 5, refusals for an unknown id, the console and a player
  without `hawkeye.give`). The bot logs a `PartialReadError` while it reads registries; that is the client's.
  The button and the command carry the event's server because an event id is unique in its shard only (two
  shards both have a node 1); `ItemGiveService` reads this server's scope first, so a give of a local or
  imported event never waits on another shard. On 26.3 only the console side ran (`hawkeye give 5` answers
  "Only players can do that."). Server folder `~/.cache/hawkeye-ref/give-e2e` (may be cleared).
- Lookup filters on a real server (2026-12-21): `scripts/smoke/search-player.js` (same bot, plus WorldEdit
  7.3.9) plays `text:`, `ench:`/`data:`/`custom:`, `ct:`, `at:`/`box:`/`cr:`/`#worldedit`, `a:!`, `#oldest`,
  the console's `w:` rule and a `ct:chest` rollback that leaves the barrel alone; 34 checks passed on Paper
  1.21.1. Lessons: mineflayer's `withdraw` sometimes takes the whole stack and puts the rest back (a removal of
  16 and a deposit of 11), so count items net; the lookup command is itself logged, so a `text:` check needs
  `a:chat`; `setblock` refuses a block that is already there, so clear it first in a reused world.
- `scripts/smoke/worldedit.txt` needs WorldEdit or FastAsyncWorldEdit in `plugins/`; see
  [rollback.md](rollback.md#worldedit-edits).
- `scripts/smoke/rollback-player.js` (same bot, 1.21.1 with FastAsyncWorldEdit) places and breaks a shulker box and
  a head, replaces a named barrel, breaks half a double chest and uses the other half, looks into a minecart that is
  destroyed, edits as a player (allowed, refused by a region, refused by a limit), and stops the server in the middle
  of a rollback of 49 withdrawals. It changes Hawkeye's and FastAsyncWorldEdit's `config.yml` and puts both back.
  Lessons: a bot does in one second what the event ids of two positions cannot order; the bot
  must not be an operator, since operators have `fawe.limit.unlimited` and skip FastAsyncWorldEdit's limits; without
  operator rights `region-restrictions` refuses every edit, and block entities need
  `worldedit.anyblock.default-nbt`; mineflayer reports a dug block before the server broke
  it, so ask the server; slimes kill a survival bot in a flat world, so set `difficulty peaceful`.
- `scripts/smoke/run.py <server-dir> <scenario> [java]` boots a real Paper server from the console, runs a
  scenario (`command => expected output`) and fails on a missing reply or a Hawkeye error in the log. The next
  command follows after 3 s, or once the expected text has come, for which it waits up to 60 s (a rollback, a
  batch of generated data). Paper 1.21.x needs Java 21 here (`/usr/lib/jvm/java-21-openjdk-amd64/bin/java`); the
  default is the Temurin 25 Gradle downloaded.
  `scripts/smoke/tnt-rollback.txt` records TNT damage, then looks it up, rolls it back, restores and
  undoes it, checking the world with vanilla `/execute if block`; it needs a flat overworld. The
  server folder holds `paper.jar` (from `https://fill.papermc.io/v3/projects/paper/versions/26.3/builds`),
  `eula.txt` and `plugins/Hawkeye.jar`. Verified 2026-11-16 on Paper 26.3 build 253: the loader
  resolved every library, Cloud registered all command groups through Brigadier, and the scenario
  passed.
- `scripts/smoke/world-filter.txt` sets off TNT in the overworld and the nether, then checks `w:` counts, narrowing
  errors, a per-world rollback (no confirmation; the other world untouched) and a per-world purge. Verified
  2026-12-19 on Paper 26.3 build 253 (Java 25) and 1.21.1 build 133 (Java 21): the per-world counts add up to the
  unfiltered count. In the nether the newest TNT lines are `netherrack`, not the filled stone.
- MariaDB Connector/J reports matched rows, not inserted rows, for `ON DUPLICATE KEY UPDATE`, so an
  insert's update count is not "rows inserted" on MySQL; nothing relies on it.
- Heavy builds on this host go through `ai-brief ./gradlew ...` (shared build slots).
- Cloud 2.0.0 recurses until `StackOverflowError` on an empty greedy `@Default("")`. Optional greedy
  parameter lists are `[parameters]` with a `@Nullable` argument read as `""`; an optional `[arg]`
  without `@Default` arrives as `null`.
- Cloud resolves a named suggestion provider while it parses each command that references it, so the
  bean declaring `@Suggestions(QueryInput.SUGGESTIONS)` (`LookupCommand`) is registered first
  (`@Order(Ordered.HIGHEST_PRECEDENCE)`). A `@Suggestions` method can take a `CommandInput`, whose
  `remainingInput()` is the whole greedy argument.
- Cloud filters what a suggestion provider returns against the whole greedy argument, also with `contains`: for
  `t:1h i:stone` it dropped `t:1h i:blackstone`. `HawkeyeCommandRegistry` filters with `Completions.completes`, which
  matches one part alone: the value, or what follows a comma or an `@` in it. Only `QueryInput` knows which of them the
  parameter means (the last value of a list, the whole of `at:`, one corner of `box:`), so the filter takes any. A
  provider that limits its answer (50 in `QueryInput`) ranks first and limits after:
  names that begin with the typed text come first, or the alphabet decides and `stone` is never offered.
- Cloud annotations 2.0.0 runs every annotation string (command, description, permission, argument and
  suggestion names) through the parser's `StringProcessor`, before it parses a command string, so
  `command.registry.CommandAliasProcessor` rewrites only strings whose first word is `Permissions.ROOT`
  (`hawkeye`); annotations name the root and subcommands without aliases, which come from
  `commands.yml`.
- Cloud Brigadier 2.0.1 (the newest release, checked 2026-12-08) builds a non-root literal as
  `literal(component.name())` and drops its aliases; only the root's aliases reach Paper. So
  `hawkeye restore|rs` answers `rs` in the in-process `TestCommandManager` but a player gets
  "Incorrect argument". `command.registry.LiteralAliasExtractor` splits every non-root literal alias
  into a command of its own; `HawkeyeCommandTest` asserts no literal below the root keeps an alias.
- `Placeholder.parsed` values work inside MiniMessage tag arguments (click commands);
  `Placeholder.unparsed` values do not.
- CompletableFuture runs a dependent stage's `execute` on the thread that completes the source; an
  executor that rejects throws there. `EventWriter` completes flush requests one by one inside a
  guard so a caller's stage can never stop the writer thread. It answers a flush once the events queued before it are
  stored (`EventQueue.taken`), not at the end of a pass: under a steady load a pass goes on for minutes.
- MockBukkit 4.120: `Entity#teleportAsync` throws `UnimplementedOperationException`;
  `PlayerMock#sendBlockChange` does nothing (subclass it to record what was sent);
  `BlockMock#setBlockData` does not replace the block's state object, so restored container contents
  and sign text cannot be checked there; region and entity tasks run on `performOneTick`. Its data
  folder is predictable (`<tmp>/TestHawkeyePlugin-0.0.0`), so tests write a `config.yml` before
  loading for start-only settings.
- `PlayerInteractEvent#isCancelled` is deprecated in Paper 26.3; use `useInteractedBlock()`.
- Denying `useInteractedBlock` makes the server return from `ServerPlayerGameMode#useItemOn` before the item
  in hand is used on the block, so a block item is not placed and no `BlockPlaceEvent` follows (verified in
  Paper's source, 2026-11-27). MockBukkit does not model the chain: tests fire the two events separately.
- More shared handler lists: `PlayerSignCommandPreprocessEvent` arrives on the command handler (so it
  is handled inside the command listener, never twice), and arrow pickups and projectile launches
  share their parents' lists.
- Paper's `spawnAt` re-attaches a hanging entity to the block containing the spawn point, so a rollback
  respawns paintings at their recorded position and rotation (even-sized paintings anchor one block
  off); `HangingBreakByEntityEvent#getRemover` is the direct entity; the item-frame PLACE event carries
  the whole hand stack; `EntityConstructEvent` fires before the built entity is added.
- `InventoryPickupItemEvent` fires before a hopper takes the item and the take may be partial, so only
  what fits is recorded.
- `InventoryMoveItemEvent` also fires for a try that moves nothing, so a transfer counts only what fits in the
  destination. Seen on a production server on Paper 26.3 (2026-12-27): a full hopper minecart, stopped under a double
  chest of 54 bundles, made about 1,700 events a second at that one spot, roughly two per slot per tick, of about 43 KB
  each. In 75 minutes they filled 280 GB of SQLite before the server went down. Nothing had moved: the saved
  chunk still held the full chest and the full minecart. A minecart pulls every tick without checking that it is
  full, and the event fires for each slot it tries. Bundles stack to one, so `MoveMerger` could not add the moves up.
- The push side of `InventoryMoveItemEvent` has the same trap: hoppers, droppers (26.4 moved theirs to
  `InsertIntoContainerDispenseBehavior`) and crafters raise it before `canPlaceItem`, `canPlaceItemThroughFace` and
  `getSlotsForFace` are asked. `TransferSpace` holds those rules. Slots and sides
  are the same in every version from 1.21.1 to 26.4.1. What counts as fuel is not: brewing fuel became an item tag in
  1.21.3, and 26.3 reads fuel, compostables and brewing fuel from item components and brewing from recipes.
  `FurnaceInventory#isFuel` and `Material#isCompostable` follow that. No API tells
  what a brewing stand takes as an ingredient, or what a potion mix or datapack adds to its bottles and fuel. Such an
  item is recorded only if, a tick later, the stand holds more of it in the slots that side reaches (brewing takes 400
  ticks by default). Once the slot holds one, more of it is certain, except for the glass bottle or bucket that a used
  up ingredient or fuel leaves there. Known limits: a datapack's fuel that an unfuelled stand burns in the tick it
  arrives, a custom input when as much of it leaves the stand's bottles in that tick (a hopper below, a finished brew),
  and a stack made compostable by its own component are not recorded.
- Events raised for something that does not follow, or twice for one change (read in the server code of every version
  from 1.21.1 to 26.4.1, 2026-12-28):
  - `PlayerBucketEmptyEvent` for water in the nether, which evaporates.
  - `BlockFromToEvent` for lava above water: `LavaFluid#spreadTo` only forms stone, with its own `BlockFormEvent`, and
    over a bubble column nothing. For water into a dry waterloggable block it means waterlogging, and only a source
    does that.
  - `PlayerBucketEmptyEvent` for a bucket with a mob and no fluid (the sulfur cube's), raised since 26.3.
  - `EntityChangeBlockEvent` and then `TNTPrimeEvent` (cause `PROJECTILE`) for TNT hit by a burning projectile. The
    second can still be cancelled, so it is the one recorded while `explosions` is on.
    Before 1.21.5 Paper's older `TNTPrimeEvent` follows that one: TNT kept by cancelling only the older one is still
    recorded as broken.
  - 1.21.1 and 1.21.3: `EntityChangeBlockEvent` and then `BlockFadeEvent` for trampled farmland. 1.21.4 skips the fade.
  - 26.4 and later: `EntityChangeBlockEvent` and then `BlockFadeEvent` with the same new state for ice that cracks under
    an entity (`CrackingIceBlock#slightlyMelt`). Ice that cracks on its own raises only the second. For ice and farmland
    alike, a plugin that cancels only the fade leaves the entity's change recorded.
- A furnace, brewing stand, crafter or dispenser changes its contents without an event for each step, so
  `ContainerListener` counts only what changed between a viewer's click (or recipe book pick, which is no click) and its
  comparison. Chests are still compared at the close, because plugins that cancel a click and move the items themselves
  are found that way; in the containers above such moves are no longer recorded. So copper golems (1.21.9), and 26.4's jukebox that swaps discs with the container above it, still
  count for whoever has that chest open: a golem raises no event for the move, the jukebox only 26.4.1's
  `JukeboxPlaylistAdvanceEvent`.
- `ContainerListener` keeps no snapshot up to date for a viewer while hoppers move items (`automatic`): nothing reads it
  before the viewer's next click, which takes a new one. A hopper settles all viewers of a chest several times a second,
  so whatever it does per viewer must not look at the other viewers: it expands each view once. Snapshots are never
  changed, so viewers of the same slots share one. A double chest is a new `Inventory` for everyone who opens it, not
  equal to the others' (`CraftInventory#equals` compares the server's container); its halves are equal, so they are what
  to compare. Measured with 50 viewers in MockBukkit: 978 µs a move before, 9 µs after.
- The first move after viewers opened a container or clicked in it has their changes to record (`release`). Nothing
  changes while it does, so one comparison per view is enough: whoever shares a slot with someone compared has no change
  left. Leaving out more than that loses changes, since viewers of the two halves alone share none. 50 viewers of a
  double chest in MockBukkit: 32 to 57 ms before, 0.5 ms after. To check a change here, run random clicks, moves and
  closes against both versions with `-XX:+UnlockExperimentalVMOptions -XX:hashCode=2`: who comes first among the viewers
  of a place depends on identity hashes otherwise.
- `World#isUltraWarm()` is deprecated since 1.21.11 with no replacement; fast lava is detected as the
  NETHER environment.
- More MockBukkit 4.120 gaps: `getPistonMoveReaction`, entity serialization, item default data, the
  jukebox inventory, `BookMeta#pages()` and `AbstractArrow#getItemStack` are unimplemented; it fires no
  `EntitySpawnEvent` for primed TNT; `PlayerMock#kick` fires no quit event; its decorated-pot and
  lectern states count as `Container`; the state of a block set with `setBlockData` reads as air (set
  the data on the state in tests); `getState()` is live and `getState(false)` a copy (the reverse of
  Paper); nearby entities are found by position, not bounding box.
- Click callbacks (checked 2026-11-26, Adventure 5.2.0): `ClickEvent.callback` asks the
  `ClickCallback.Provider` service. Paper 26.3's server jar registers `ClickCallbackProviderImpl` (a
  `paper:click_callback` custom click event holding a UUID, kept for the options' uses and lifetime);
  MockBukkit 4.120 registers none, so it silently returns Adventure's fallback, a `suggest_command` of
  "Callbacks are not supported on this platform!". `EventLines` therefore takes a `BookOpener`
  (`EventLines.CALLBACK_BOOKS` on a server, a recording fake in tests).
- What the lines of a result page cost the viewer's thread (2026-12-29, ten lines, medians): 2 ms for block breaks,
  the same when each holds a chest of 41 stacks (its payload is decoded and not shown), 3.7 ms for items with a name and
  enchantments, 10 ms for inventory snapshots of 41 stacks. Nearly all of it is MiniMessage: a snapshot parses
  `lookup.snapshot-item` once a stack, and reading the 410 stacks' materials takes 0.9 ms of the 10. Accepted: a template
  parsed once and filled in by other means would not treat its tags as MiniMessage does. With `lookup.page-size: 100` a
  page of nothing but snapshots takes about 100 ms. The books of a page stay in memory for `EventLines.BOOK_LIFETIME`
  (an hour), so that a line still opens its book while the page is read.
- Text components inside item NBT (1.21.5+ shapes, read by `util.serialize.ItemDetails`): a string tag is
  plain text, a list is the first element with siblings, a compound has the JSON keys with booleans as
  bytes. Converting to Gson must turn bytes 0/1 into JSON booleans (`JsonPrimitive#getAsBoolean` of a
  number reads its string, so `1` is false). Heterogeneous NBT lists wrap non-compound elements as
  `{"": value}`. Book pages and titles are "filterable": bare or `{raw: ..., filtered: ...}`. Strings
  are tried as JSON only with a strict parse: Gson's lenient parse reads `[Chapter]` as an array. The
  shapes come from the vanilla codecs; Paper 26.3's `serializeAsBytes` of a real written book has not
  been compared on a live server.
- MockBukkit 4.120 `InventoryMock#getHolder(boolean)` throws `UnimplementedOperationException` for every
  inventory it builds, `getEnderChest()` and `createInventory` included; tests open `listener.HeldInventories`
  (`chest`, `hopper`, `dropper`, `typed(holder, type)`, `chest(holder, title)`) instead. A view's title is the
  inventory's `getTitle()` (its custom title, else the type's default title), and `InventoryView#title()` is
  Paper's default (the legacy title deserialized).
- MockBukkit 4.122 `InventoryMock#addItem` fills every slot of a player inventory, armour and off hand included
  (a server's `addItem` uses the 36 storage slots), so `GiveCommandTest` fills all 41 slots but two before it
  checks what `/hawkeye give` drops.
- `Recorded.events()` in listener tests includes the JOIN and the (empty) SNAPSHOT_JOIN that
  `server.addPlayer` records; tests that count every event turn `sessions` and `join-snapshots` off.
- A plugin boot is the cost of a listener or command test (verified 2026-12-10), so a test class runs
  its cases as steps of one or a few tests: each case at its own x, read back with `Recorded.at`/`onlyAt`,
  logging switches and cancelled events checked as steps after a reload. A check that no reply arrives
  uses `AwaitReplies.quiet` (waits until Hawkeye's query pool stays idle across two ticks), never a
  fixed sleep. `CommandPermissionsTest` holds the permission of every `@Command`; a new command needs a row.
- MockBukkit 4.120 `PlayerMock#teleport` fires `PlayerTeleportEvent` (cause `PLUGIN` unless given) and,
  for another world, `PlayerChangedWorldEvent` after the move; `setLocation` fires nothing. It never fires
  `PlayerPortalEvent`. `setItemOnCursor`/`getItemOnCursor` work and `getContents()` has 41 slots.
- Paper 26.3 event behaviour verified in the server jar's bytecode (2026-11-16; the jar is
  `versions/26.3/paper-26.3.jar` after a first start; grep class files for an event's internal name,
  and for `CraftEventFactory` helpers such as `handleBlockGrowEvent`, to find where it fires):
  - `BlockPistonExtendEvent`/`BlockPistonRetractEvent#getBlocks()` is the moved blocks plus the blocks
    the piston destroys (CraftBukkit concatenates `toPush` and `toDestroy`).
  - `BlockDestroyEvent` fires only from `Level.destroyBlock`: physics pops after `updateShape` turns a
    block to air, pistons destroying, entity changes, `/setblock ... destroy`; never for player breaks.
  - `EntityChangeBlockEvent` already covers cake eating, composters, ender eyes in portal frames,
    honeycomb waxing, brushing suspicious blocks, cave-vine harvesting, farmland trampling, endermen,
    ravagers, silverfish, withers, falling blocks and lily pads broken by boats.
  - `BlockGrowEvent` fires for crops, cactus, sugar cane, stem fruit, cocoa, nether wart, pitcher
    crops, sweet berries, turtle and sniffer eggs, vines, chorus, budding amethyst and dried ghasts;
    bamboo, kelp and twisting vines grow through `BlockSpreadEvent`.
  - A turtle egg cracked by an entity (`TurtleEggBlock.destroyEgg`, after its random roll) raises only
    `PlayerInteractEvent` (`Action.PHYSICAL`) for a player or `EntityInteractEvent` for a mob, then
    removes one egg with `setBlock` or the last with `Level.destroyBlock` (so a `BlockDestroyEvent`); no
    `EntityChangeBlockEvent`.
  - RCON commands raise only `RemoteServerCommandEvent` (`DedicatedServer.runCommand`), which declares its
    own handler list, so a `ServerCommandEvent` handler never sees them; the sender is a
    `RemoteConsoleCommandSender`, which is not a `ConsoleCommandSender`.
  - `LiquidBlock` raises `BlockFormEvent` (`handleBlockFormEvent`) for obsidian and cobblestone from lava
    meeting water and for basalt from lava over soul soil next to blue ice.
  - `io.papermc.paper.event.entity.EntityBreakEvent` (and `EntityBreakByEntityEvent`, which shares its
    handler list) is constructed only in `BlockAttachedEntity` (`tick` for PHYSICS/OBSTRUCTION,
    `hurtServer` for ENTITY/EXPLOSION/DEFAULT), never for vehicles. Its subclasses are `HangingEntity`,
    `LeashFenceKnotEntity` and `Cushion`; for a hanging one it fires right after `HangingBreakEvent`,
    pre-cancelled when that was cancelled, so only non-hanging entities (cushions) are recorded from it.
    Cushions are placed through `EntityPlaceEvent` (`CushionItem`).
  - `ServerPlayer#die` (checked 2026-11-24) collects the drops, calls `CraftEventFactory.callPlayerDeathEvent`
    (which fires `PlayerDeathEvent`, then spawns the drops with `dropAllItems`), and only afterwards, when
    `getKeepInventory()` is false, empties every inventory and equipment slot not in `getItemsToKeep()`. A
    `MONITOR` death handler therefore still reads the whole inventory the player died with.
  - Portal travel (checked 2026-11-24): `NetherPortalBlock` and `EndPortalBlock` fire `PlayerPortalEvent`
    (`CraftEventFactory.handlePortalEvents`) while working out the destination; the move itself goes
    through `ServerPlayer#teleport(TeleportTransition)`, which fires a `PlayerTeleportEvent` with the
    transition's cause (`NETHER_PORTAL`, `END_PORTAL`) for every teleport, or a
    `PlayerTeleportEndGatewayEvent` for an end gateway (it shares `PlayerTeleportEvent`'s handler list).
    `PlayerPortalEvent` declares its own handler list, so a `PlayerTeleportEvent` handler sees each portal
    trip exactly once; handling both would record it twice. A respawn in another world fires no teleport
    event, only `PlayerChangedWorldEvent`.
  - Ender chests and container drops (checked 2026-11-24): `CraftInventory#getType()` is `ENDER_CHEST` for a
    `PlayerEnderChestContainer` (a plugin inventory with its own holder is checked first and keeps its own
    type), and `getHolder(false)` of any inventory that is not a block entity returns the container's
    `getOwner()`, which for an ender chest is its owner player (not the ender chest block; its `getLocation()`
    is the block only while one is open). `CraftInventory#equals` compares the underlying container, so two
    viewers' views of one plugin inventory compare equal. The drop key on a slot (`ContainerInput.THROW` in
    `AbstractContainerMenu#doClick`, after the `InventoryClickEvent`) takes the stack with `Slot.safeTake` and
    calls `Player#drop(stack, true, PREDICTED)`, and so does dropping the cursor stack outside the window; that
    reaches `LivingEntity#drop(..., callEvent = true, ...)`, which fires `PlayerDropItemEvent` once the item
    entity exists. A cancelled drop goes back into the main hand or the inventory. The item never passes
    through the player's inventory, which is why `VirtualContainerListener` counts drops as still held.
  - Handler lists are per event class: `BlockSpreadEvent`, `BlockFertilizeEvent`, `BlockGrowEvent`,
    `EntityPlaceEvent` and `BlockDestroyEvent` have their own and never reach a parent's handler;
    `EntityBlockFormEvent`, `BlockMultiPlaceEvent`, `EntityBreakDoorEvent`, `PlayerDeathEvent` and
    `HangingBreakByEntityEvent` share their parent's.

## Capture cost on the server thread (verified 2026-12-10)

- `CaptureBenchmark` (opt-in: `HAWKEYE_BENCH_CAPTURE=<report file>`) times capture and rollback work on MockBukkit
  with the plugin loaded and prints one `capture-bench` line per scenario (median ns per operation over 11 rounds,
  5 warm-up rounds). It fires events through each `HandlerList` itself: MockBukkit's `callEvent` appends every
  event to a copy-on-write list, so a round of 20,000 events became quadratic (1.2 ms per hopper move). It times
  only the break events and counts the next-tick rechecks (`tasksPerOp`): MockBukkit's scheduler copies every
  pending task on each tick, which made a break look like 440 us. `WorldMock#getBlockAt` is also far slower than
  Paper's `getRelative`, so the figures rank changes; they are not Paper's costs.
- Measured against commit `3104049` (three alternating runs per side, load 5-17, median of the run medians):
  block break in a stone cube 86.0 -> 7.6 us and 1.12 -> 0 recheck tasks per break; explosion 26.4 -> 4.1 us per
  block; hopper move with 50 chests open (hoppers not logged) 1,686 -> 122 ns; recorded hopper move of an item with
  meta 67.0 -> 35.0 us; rolled-back block 7.4 -> 1.0 us; kill payload after Paper's serializer 65 -> 56 us; chest
  break payload (27 items) 469 -> 323 us. The payload CRCs are the same on both sides.
- Item copies, verified 2026-12-20 on Paper 1.21.1 build 133 (`scripts/bench/hopper-bench`: a plugin that fires
  `InventoryMoveItemEvent`s from a placed hopper into a placed chest, and `BlockBurnEvent`s at a chest of 27 named,
  enchanted swords, on the main thread; `/hopperbench <plain|sword|shulker|chest|all> [ops]`, 5 warm-up and 11
  measured rounds a second apart; built by `build.sh` against the cached paper-api jar, run through
  `scripts/smoke/run.py` with Java 21). Three alternating runs per side against `db95d9e`, load 1.7-5.6, median of
  the run medians in ns of server-thread time per operation: plain cobblestone move 1,155 -> 728; named, enchanted
  sword 35,775 -> 800; shulker box of 27 such swords 129,075 -> 656; chest of 27 swords burnt 961,582 -> 18,918.
  Both sides stored the same events with byte-identical payloads (sha-256 of each subject's distinct payloads).
  `ItemStack#serializeAsBytes` alone costs 11-23 us for a sword and 100-125 us for the shulker box.
  `CaptureBenchmark` (MockBukkit) recorded hopper move 11,962 / 11,345 -> 4,471 / 4,438 ns over two pairs. One
  run of the jar after review fixes (`b8de498`): 684, 878, 652 and 16,511 ns, the same digests, 0 dropped.
- The writer under more hopper moves than it can store, measured 2026-12-27 on Paper 26.3 (60,000 moves a second of
  bundles that hold eight named papers, `hopper-merge-seconds: 0`, a new SQLite database, six cores, a 1.8 GB heap;
  the median of three alternating rounds of 14 s). Events written per second, `faaa296` -> the writer with
  `AheadEncoder`, `RawItemNbt`, 4,096 remembered items, a 16 MiB page cache, checkpoints at 32 MiB and transactions of
  up to 10,000 events: 200 different bundles 13,300 -> 58,100; 3,000 9,900 -> 64,700 (13,400 before in three earlier
  rounds); 20,000, which never hit the cache, 12,500 -> 25,500, of which 21,700 without `RawItemNbt`. The same rounds
  are the evidence that the transfers stay whole: as many withdrawals as deposits and one payload for each bundle, the
  same bytes from both builds. In a client's profile the writer spent 68% of its time serializing single items, mostly
  bundles, and never slept. Runs differ by up to a third with what else the host does.
- Serializing such a bundle, on the same server, each one new, in items per second: `serializeAsBytes` plus unpacking
  its gzip 4,700-6,400 on one thread, 10,000-10,500 on two, 9,700-15,000 on three, 7,700-10,200 on four; the server's
  codec without gzip (`RawItemNbt`) 13,000-16,100 on one, 12,800-18,500 on two, less on three and four. The server's
  item codecs share one `EncoderCache` (a Guava cache of 512 entries with `concurrencyLevel(1)`) for names, lore and
  contents, so threads that encode new items mostly wait for its lock. Unwrapping those codecs was left alone: Paper
  26.3 keys the cache by the item obfuscation level as well. `RawItemNbt`'s bytes equalled the API's for every item
  type, plain and named, and for 13 items with much data (a filled shulker box, a bundle, a head, a book, potions,
  removed components) on Paper 1.21.1, 1.21.11, 26.2, 26.3 and 26.4: 2,677 to 3,383 items each.
- MockBukkit 4.120's decorated pot state extends `ContainerStateMock`; on Paper `DecoratedPot`, `ChiseledBookshelf`
  and `Jukebox` are `TileStateInventoryHolder`s, not `Container`s. Test a non-container holder with a `Proxy` of
  Paper's interface (`ContainerLocationsTest`).
- Paper 1.21.1's `CraftItemStack#hasItemMeta()` checks the component patch and then builds the whole `ItemMeta`
  (`CraftItemFactory.equals(getItemMeta(), null)`) for any stack with components; `isSimilar` between two server
  stacks is `ItemStack.isSameItemSameComponents` and allocates nothing (`ItemTypes`). `CraftInventory#getHolder(false)`
  of a block container builds a new block state after two chunk lookups; `Inventory#getLocation()` of a block
  container reads the block entity's position (`ContainerLocations.of(Inventory)`). MockBukkit 4.120's
  `InventoryMock#getLocation()` answers the world spawn for a block holder, so `HeldInventories` answers Paper's.
- `CauseTracker` writes one entry per removed block and `recentCause` probes 31 keys (the block's own remember,
  the removal at the block, beside it, above it and up to `COLUMN` below it), newest write wins.
  `CauseTrackerTest` replays random removals against the earlier 30-entry form.
- No occluding block (`Material#isOccluding` is the default state's `isRedstoneConductor` on 1.21.1 and 26.3)
  is removed without an event when a neighbour goes. Checked by bootstrapping both server jars, listing the
  occluding blocks by class (371 of 1,060 on 1.21.1, 397 of 1,286 on 26.3) and scanning those classes' bytecode
  for `removeBlock`/`destroyBlock`/`setBlock`: only falling blocks turn to air, two ticks later through
  `FallingBlockEntity.fall`, which calls `callEntityChangeBlockEvent` on both. The silent removals (rails,
  redstone wire, repeaters, comparators) and TNT are not occluding.
- `BlockData#createBlockState()` (1.21.1 API, Paper and MockBukkit) builds a detached default state whose type
  depends only on the material; `BlockContents.canHoldContents` uses it to skip `getState` for blocks that can
  hold nothing.
- `Location#hashCode` of whole block coordinates collides badly (the doubles' low bits are zero), so maps keyed
  by block locations use a record of world UUID and block ints.
- `NbtGzip.gunzip` keeps one raw `Inflater` per thread (a `ThreadLocal`, never closed; its native memory is
  freed when the thread ends) and falls back to `GZIPInputStream` for anything but one plain member.

## Concurrency facts (verified 2026-12-10)

- The writer reads every spool file once before it stores anything, for the newest slot and the count; captured events
  wait in the queue meanwhile. A million small events (500 files, 83 MB) take 0.25 to 0.6 s, 500 MB of events with
  large items the time to read them. Most of the first is decoding, which is also what finds a damaged file, so a
  shorter scan would have to repeat its checks. Left as it is (2026-12-29).
- A flush that meets the end of a failed attempt gets that attempt's answer, without another try. A test that needs one
  event stored after a failure asks again until it is.
- `EventQueue.prepare` runs once or twice a second while events can go nowhere, too seldom to be compiled for a short
  queue: a pattern switch over the entries then costs 0.2 ms more per 2,000 of them than `instanceof` (2026-12-29:
  0.7 against 0.3 ms with new events, 0.01 with none). Whether a walk met everything is known from `accepted` and `size`,
  read in that order. A count of deferred events kept by `offer` was tried and dropped: it cost every event about 2 ns
  on its game thread.
- The writer's two sleeps are different waits on `EventQueue`: `awaitWork` (ends at a full batch, a wake or the
  flush interval) and `pause` (ends at a wake or the delay only). A pause must never end on a full batch: the
  queue is not drained while the database is unreachable, so it stays full and the old code (back-off through
  `awaitWork`) spun. `WriterOutageBenchmark` (opt-in, `HAWKEYE_BENCH_WRITER=<report file>`), three alternating runs
  per side at load 6-11, medians: not ready 909 -> 0.5 ms writer CPU per second; inserts failing 927 -> 0.8 ms
  CPU per second and 14,233 -> 0.5 attempts per second; `offer` while not ready 258 -> 62 ns (contended lock).
  `EventWriterOutageTest` guards both. Since events of an outage are kept on disk (2026-12-28) a pause lasts a second at
  most. Two alternating runs a side at load 2, build before -> now: not ready 1.5 and 1.4 -> 2.1 and 2.0 ms CPU per
  second, inserts failing 1.1 and 1.6 -> 3.9 and 3.4 (without the `Hawkeye-Database` thread), 0.5 attempts per second
  on both.
- Adding up what hoppers move (`MoveMerger`, 2026-12-24) has rules that simpler versions broke. (1) The two ends of a
  transfer are one sum. Held per block, another event at one end closed that end's sum only, and a `t:` limit between
  the two closings took 250 items at one end and 175 at the other. (2) Sums that share a block are released together
  with one stamp, and so on along the line. Released one by one, the sums into and out of a hopper end at different
  moments: a limit between them returned a whole sum to the first chest while the hopper, asked for items it had long
  passed on, kept its event, and 31 items were created (chest, hopper, chest, a player taking from the last one; a model
  of `ItemSelection`). `MoveMergerTest.assertInStep` holds every block to it. (3) A sum stops at what one slot holds of
  the item (`StackSizes`), because `ItemSelection` makes an event whole or not at all: 64 totems in one event fit no
  chest. (4) An event beside a held block releases it unless it is a container transaction: the break of the other half
  of a double chest is stored at its own block. (5) Held moves are in `WriterStats.queued` and in what a shutdown
  spools, but `EventWriter.storing()` is false for them, so `StatusService` tries a write of its own, which writes them
  too. (6) The writer takes a withdrawal's deposit along when its room ends between the two (`EventIntake.take`): a
  queue longer than the room, as after an outage, was cut there in every other batch, and each cut made two sums of one
  transfer. (7) The stamps a block's sums are written with never go back, which is what lets a time limit cut a block's
  history at one moment. An edit (`EditLog`, `ChunkCopy`) is stamped before it is queued, so a move made during the copy
  is queued in front of the edit's break with a newer stamp. With the line's own stamp the whole line, a minute of
  moves, sorted behind the break: `ContainerHistory` gave the deposits to a new container, the rollback wrote them off
  and restored the chest with recorded contents that already held them, and the first chest got them back as well (ten
  diamonds doubled in a model with the real planner). A cap for every line at the stamp before the releasing event's is
  wrong the other way: a line released by age during the copy has a newer stamp, and the capped one would go back behind
  it. So the cap applies only when every sum of the line began before the event's stamp (`Sum.began`). Left over, each
  up to a slot per sum where it is one item without adding up: a line with a sum that began during the copy sorts behind
  the break; a move into the edited container after its contents were read is part of a sum the restored container is
  short of; and a line that leaves before the writer takes the break keeps its own stamp and sorts behind it (by age, a
  full slot or `MoveMerger.MAX_HELD`; by another event at or beside one of its blocks that was stamped after the edit
  and queued in front of its break, such as a player's transaction or the break of another chunk of the same edit, which
  FastAsyncWorldEdit copies in parallel; or by a flush when the move falls into a later second than the edit's stamp).
  Taking the stamp when the copy is done (`ChunkCopy.of`) would close all but the second; it moves every edit against
  the events of its copy and was only modelled, not run. (8) A release visits each block once: a sorting chest that a
  thousand kinds of item pass has a thousand sums, and joining its set once per sum was quadratic. Still open: a
  transfer whose two ends were parted in the queue (the writer emptied it between the two offers, or another thread's
  event came between them on Folia) is two sums, in step only while another sum joins their blocks. A test that records
  hopper moves reads them after `flush()` or with `logging.hopper-merge-seconds: 0`; nothing else releases them before
  the minute is over. A late sum can land behind ids that are already packed when `archive.settle-seconds` is not above
  the window: segments then overlap in their id ranges, which the format allows.
- Lettuce 6.9: a `RedisClient` runs on Netty threads (`lettuce-nioEventLoop-*`, `lettuce-epollEventLoop-*`,
  `lettuce-timer-*`) that its `ClientResources` own; a client whose `connectPubSub` threw keeps them until they are shut
  down. `RedisLink` makes the resources itself, because `RedisClient.create(uri)` that throws halfway leaves resources
  nobody can reach, and gives each shutdown no quiet period and at most 2 s. That limit is Netty's own and not enough:
  `RedisClient.shutdown(…)` is `shutdownAsync(…).get()` and a connection's `close()` is `closeAsync().join()`, both
  without a limit, and the future is done only when the event loop has closed the channel. The JVM's name lookup runs on
  that loop and can take minutes. So `RedisLink.close` waits for the futures itself, 2 s each. A message listener that
  blocks holds the loop up in the same way, which is how `SyncBusReconnectTest` shows it. That test also connects to
  port 1 and counts those threads (2 left per failed attempt before the fix, 0 after).
- An open Lettuce connection hears nothing before Redis answers `SUBSCRIBE`, neither at first nor after a reconnect, and
  a message published until then is lost. `RedisLink.hears` counts the answers (`RedisPubSubListener.subscribed`) and
  forgets them when the connection drops (`onRedisDisconnected`, which Lettuce calls before its watchdog reconnects).
- Netty on the plugin's class path (verified 2026-12-29): Paper's own Netty wins over the one that comes with Lettuce,
  while `netty-resolver-dns` and `netty-codec-dns`, which Paper does not have, come from Lettuce's version. Lettuce 7
  asks for Netty 4.2 classes (`EpollIoHandler`, `IoHandlerFactory`), so it threw `NoClassDefFoundError` on Paper 1.21.1
  (Netty 4.1.97) to 1.21.10 (4.1.118), with NIO as well as epoll: no system property helps. Lettuce 6.9.0 with the real
  library lists of all 16 supported Paper versions (1.21.1 to 26.4.1, Netty 4.1.97 to 4.2) connected, reconnected and
  shut down everywhere, with and without TLS. A test on the normal class path cannot show such a clash, as it has the
  Netty Lettuce asks for: `ServerNettyTest` runs `RedisLink` below class loaders arranged as on a server. Lettuce looks
  some classes up through the thread's context class loader (its JFR events), so the test sets that to the server's.
- `RedisLink` uses the JVM's name lookup (`DefaultAddressResolverGroup`) and not Lettuce's default, Netty's DNS client:
  `netty-resolver-dns` 4.1.125 has open advisories about poisoned caches (GHSA-5pvg-856g-cp85, GHSA-676x-f7gg-47vc,
  GHSA-xmv7-r254-6q78), and runs against a Netty of another version. The jar is still downloaded and Lettuce loads some
  of its classes, but it asks no name server.
- `ArchiveLockBenchmark` (opt-in, `HAWKEYE_BENCH_LOCKS=<folder on disk>`; builds a template of 64 segments of
  65,536 synthetic events once, then a writer thread writes 100 hot events every 10 ms during each pass), three
  alternating runs per side at load 4-19, medians. Index catch-up from empty: the writer's longest write 4,404 ->
  1,464 ms (what is left is `PlaceIndex.apply` re-encoding index rows inside the transaction), its 99th
  percentile = longest -> 85 ms, the catch-up 5.9 -> 7.3 s (the writer gets about 3x as many writes in). Purging
  one of three worlds from all 64 segments: longest write 15,464 -> 508 ms, 99th percentile 15,464 -> 134 ms,
  writes failing with `SQLITE_BUSY` 2-8 a run -> 0, the purge 84 -> 86 s. The SHA-256 of every archive and index
  row after each pass is the same before and after. `ArchiveWriteLockTest` probes the write lock (busy timeout 0)
  from another connection at every segment read of a purge and a catch-up.
  Storing one new segment pays for the same encoding (2026-12-29, 65,536 synthetic breaks spread over 1,600 chunks,
  encode and transaction together): 0.3 s while no chunk is in more than `PlaceIndex.BUSY_SEGMENTS` segments, 3.9 s for
  the segment with which all of them cross it, 1.4-3.4 s for those after it. A profile puts it evenly on zstd, the
  sorted maps of `PlaceChunk` and reading rows. Only the asynchronous writer waits for it, and only on SQLite. Encoding
  before the transaction would need the segment's id, which the insert inside it assigns.
- SQLite pool size: `DatabaseFactory.SQLITE_MAX_POOL` (8) caps `storage.pool-size` (default 6), which gives the
  writer, the four `Hawkeye-Query` threads and `Hawkeye-Maintenance` a connection each; WAL readers do not block
  each other or the writer. The cap was 4, so four query tasks (two lookups: page and count each) held every
  connection and the writer waited in HikariCP although SQLite's write lock was free. `ArchiveLockBenchmark`'s
  `lookups` pass (four exact counts side by side for 8 s, `HAWKEYE_BENCH_LOCKS_PASSES=lookups`), three alternating
  runs per side at load 5-16, medians: the writer's longest write 3,990 -> 247 ms, writes done 10 -> 223.
- Background exact counts (2026-12-20, `LookupPager.install`): a `LookupService` future cancelled by
  its caller now cancels its reads, but `Interruption.check` notices the interrupt only between segments and between
  pages of the hot table, and a single SQL statement runs to its end (cancelling it from another thread could hit the
  next user of the pooled connection), so a cancelled count frees its slot slightly before its thread. A
  multi-target `Run` holds one query thread per shard (one target is read inline), hence the per-shard slot
  weight. Never interrupt a task merely because `result.isDone()`: the task that completed the result may still
  be running its callbacks (page replies, kill-victim lookups); `Run` uses a `cancelled` flag instead.
  `sessions.put` must stay inside the lock that swaps the count: with it outside, a lookup that paused between the
  two cancelled the count of a lookup opened meanwhile, which then kept its `+`. `LookupPager.beforeInstall`
  (package-private, tests only) pauses a lookup just before it is installed; `LookupPagerTest` uses it with
  latches.
- To see a lower bound end to end without billions of events: `archive.segment-events: 16384`, `settle-seconds: 5`,
  `logging.hoppers: true`, `logging.hopper-merge-seconds: 0` (or the moves are added up) and
  `scripts/bench/hopper-bench` (`hopperbench plain 5000` and `sword 5000` write 320,000 hopper events in seconds; the
  next archive run packs 19 segments). Then `/hawkeye lookup u:#hopper` shows `page 1 of 33857+` and, with background
  counts, `page 2 of 40000`. A `PlayerMock` joining records events too, so a test that adds a player after counting sees
  a larger total.

## Item searches (verified 2026-12-08)

- `name:`/`lore:` cost is reading item payloads, not SQL: on this host (6 cores, load 4-8) a payload costs about
  1.2-1.5 us once a read's string cache is warm (`ItemTexts` remembers each string component's plain text), 4 us
  before it. Gson's strict parse of a 1.21.1 JSON name was about 0.8 us of that per line, hence `JsonText` (Gson
  stays the fallback). A full 262,144-event segment of ~180,000 item payloads takes about 350 ms to search, so
  the index (and its unit masks) is what makes rare names fast. JFR with `JAVA_TOOL_OPTIONS` through `t3-build`
  records the Gradle client and the test worker into one file and the result is unreadable; time pieces by hand.
- `ItemTextBenchmark` (opt-in: `HAWKEYE_BENCH_ITEM_EVENTS`, `HAWKEYE_BENCH_DIR`, `HAWKEYE_BENCH_REUSE=1` measures a
  kept database again). Never delete `build/test-results` while a test task runs: Gradle then fails the task with
  `NoSuchFileException ... in-progress-results-generic.bin` after the test passed. 10,000,000 events (7,000,317
  item events, 7,766,124 items with a name, 9,900,000 archived in 38 segments, 100,000 hot), SQLite, warm medians,
  with the text index against without it (every segment read):
  - a rare name (4 events in 3 segments and the hot table): page 479 ms against 14,634; exact count 573 against
    12,259. A gradient name in 5 segments: page 639 against 13,425. Lore inside a shulker box in 1 segment: 366
    against 18,917. A name nowhere: 321 against 14,478, all of it the 100,000-row hot table (about 3 us a row:
    JDBC plus the payload).
  - a name in 653,424 events: page 5 ms either way; exact count 13.4 s (every segment's payloads). Opening it
    counted 16 segments, 5.6 s, so an item search's open count reads `LookupPager.ITEM_COUNT_SEGMENTS` (4).
  - a needle of two characters (no trigram): page 12.2 s, every segment read.
  - the text index of that synthetic history: 1,215 rows, 5 KB of bodies, 56 KB of pages (its vocabulary is a few
    thousand names and lore lines; real servers have more). Rebuilding it for all 38 segments (`TextIndex.catchUp`,
    every payload decoded): 32 s, 0.85 s a segment.
  - that vocabulary hides what packing costs on a real one (`TextIndexPackBenchmark`, opt-in,
    `HAWKEYE_BENCH_TEXT_PACK=<folder>`; verified 2026-12-24, SQLite, 6 shared cores, test heap 512 MiB): a trigram
    in one unit of most segments keeps a mask in each, about 3 bytes stored and 90 decoded. With such trigrams in
    77% of 5,500 segments (12.7 MiB of rows per 1,000 trigrams), decoding the rows of a pack allocated 0.376 GiB
    per 1,000 trigrams, nearly all of it live at once, and ended in `OutOfMemoryError` from 1,500.
    Appending to the stored bytes, 1,000 rows at a time (`TextRow.append`): 0.038 GiB per 1,000, and with 10,000
    trigrams (127 MiB of rows) 0.378 GiB, 1.6 to 2.3 s in `apply`, 1.8 to 2.6 s holding the write lock, at most
    117 MiB of heap left after a collection, no row decoded. Both write the same bytes (SHA-256 over all rows).
    The first version of `append` gave up when ids had to be dropped, so the first pack after a purge had taken
    the oldest segment decoded every row that still named it again (77% of them here: 2.98 GiB, 8.7 s); it now
    drops them in the bytes (0.378 GiB). Not
    measured: MySQL, a heap below 512 MiB. A row is still read and written whole, so the cost of a pass grows
    with the archive; what would end that is a row split by segment range, a format change.
  - what else a pack allocates is not measured. Read from the code, the largest part left is `PlaceIndex`:
    every `block_segment` row of a busy chunk the segment touches is decoded whole (`PlaceChunk.fromBody`) and
    encoded again, and those rows grow with the archive too. Measure a pass before changing it.
  - writing (`writeArchived`, 3 pack threads) ran at about 5,000 events a second: zstd level 19 over about 50 MB
    of raw item NBT per segment, not the trigrams (the catch-up above decodes and indexes a segment in 0.85 s).

## Searches beyond item names (verified 2026-12-21)

- Enchantments come in two NBT shapes: up to 1.21.4 `minecraft:enchantments` (and `stored_enchantments`) is
  `{levels:{id:level}, show_in_tooltip:0b}`, from 1.21.5 the flat `{id:level}`. `ItemTexts` reads both and skips
  `show_in_tooltip`. Only a detailed read (`new ItemTexts(true)`, used when `ItemSearch.needsDetail()`) reads
  enchantments and `minecraft:custom_data`; it also gives an entry for every item, a plain one included, so
  `custom:no` can match. The text index only helps `name:`/`lore:` needles; `ench:`/`data:`/`custom:` alone read
  every payload of the candidate segments.
- `ct:` uses `secondary` of container actions 10/11, written since 2026-12 only; CoreProtect imports and older
  rows have 0 there. MockBukkit's chest state is a `TileState`, so `ContainerTypes` works in plugin tests.
- `text:` patterns run on RE2/J (`util.text.BoundedPattern`), never `java.util.regex`: a budget on `charAt` calls
  does not bound backtracking, because paths through empty alternatives and anchors read no character
  (`(|)` x22 then `(?!)` took 2.1 s on an 11-character line, x4 per two more groups; verified 2026-12-21).
- A search value that normalizes to nothing (`data:§c`) is refused at parse time: the search records drop empty
  needles, so it would otherwise become no filter at all (a wider rollback or purge).
- Floodgate puts a prefix in front of Bedrock names: `.` by default, any text by its `username-prefix`
  (`*Agadr_kral`, reported 2027-01-02). It is part of `Player#getName`, so it is stored and searched as it is; the
  whole name stays within 16 characters. In `u:` `QuerySyntax` refuses only what its own syntax uses. `e:` is stricter,
  because an excluded name nobody has is no filter and a rollback would reach what it was meant to spare: a name with
  signs must be signs and then a letter or digit, and must not end in a type (`*_ore`, `*ore`, `diamond-ore`). A
  mistyped word alone (`e:diamnd_ore`, `e:*ores`) still passes as a name. Names with spaces (`replace-spaces: false`)
  cannot be searched.
- Copy a `LookupQuery` with its `with*` methods: the short constructors default `text`, `containers` and `order`,
  so a copy through them silently drops `text:` and `ct:` (it happened in `ZoneQueries`, which rollbacks use).

## Single-thread read and write paths (verified 2026-12-10)

- Opt-in benchmarks that compare two builds (results are tab-separated median lines; digest lines must match
  between builds): `SegmentCodecBenchmark` (`HAWKEYE_BENCH_SEGMENT=<dir>`, in memory: numbering, encoding 262,144
  synthetic events with frames stored and with zstd, decoding, matching), `ArchiveReadBenchmark`
  (`HAWKEYE_BENCH_ARCHIVE=<dir>`, 8 archived segments plus 100,000 hot rows on SQLite, built once and kept,
  `HAWKEYE_BENCH_REUSE=1` measures it again; digests of every segment, flag, index and hot table),
  `RollbackPlanBenchmark` (same folder, run after it) and `ItemSearchBenchmark` (`HAWKEYE_BENCH_ITEM_DB=<folder of
  a kept ItemTextBenchmark hawkeye.db>`; opening writes the WAL, so use a copy). Compare builds with a `git
  worktree` of the old commit holding only these classes (`RollbackPlanBenchmark`'s copy pages `find` as the old
  `RollbackService.plan` did, since `EventStore.findAll` is new).
- Measured 2026-12-10 against the commit before the change (3104049), alternating builds, medians of three
  runs a side, host load 4-16 (other agents' builds; single runs moved up to 2x): encoding 262,144 events with
  frames stored 1,593 -> 1,104 ms (on three nodes, with the rank column, 1,668 -> 993), with zstd 9.7 -> 6.8 s;
  decoding a segment's shared frames (all ids) 12.6 -> 5.7 ms; numbering 262,144 events (`IdAssigner`) 243 ->
  187 ms. Byte-identical: the same digests for both builds' segments (stored, zstd, three nodes), numbered stamps
  and the whole archive-read database (segments, index tables, hot rows).
- Building only the rows a page can use (`BestIds`): an oldest-first page of 1,000 over every event 414 -> 44 ms,
  over block breaks 125 -> 43 ms; before, every match of each segment read was built (payload copied) and
  sorted to keep the page. Small lookups (a block with 32 events, 10-40 ms, mostly SQL and JDBC) did not move
  beyond the noise. Planning a rollback of two hours of a synthetic server (111,658 events)
  2,967 -> 1,098 ms, of a player's 3,358 events 210 -> 109 ms (the old loop read the same segments once per
  5,000 events).
- Item searches on the 10 million event `ItemTextBenchmark` database cost payload parsing (zstd and NBT
  walking), not copies: exact counts (25-38 s each at load 10-13) came out 0.75-1.01x of before, medians of three
  runs whose single runs varied up to 2x, so no claim beyond the noise. A payload cache keyed by a slice must not
  hash byte by byte: `Arrays.hashCode` of a copy is a vectorized intrinsic, and the scalar loop made the hot-table
  count 1.3-1.5x slower; `PayloadRule` hashes eight bytes a step. Testing a page's candidates best id first (to stop
  early) jumps between units and away from the cached answers of repeated payloads: a page that tests every
  candidate took 55 s in one run against 31 s before; in stored order, skipping rows that cannot make the page, it
  is 27 s (median of three, before 28 s).
