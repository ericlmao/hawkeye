# Knowledge base

Read this before working in this repository. It records the owner's preferences and verified,
project-specific know-how that the code does not make obvious. Keep entries short and factual, and
update them in the same change when you learn something durable or an entry stops being true.

## Source of truth

- `AGENTS.md` holds the rules; this file holds the facts behind them.
- The build files are the executable authority: `gradle/libs.versions.toml` for versions,
  `settings.gradle.kts` for repositories, `build.gradle.kts` for packaging and the jar check.
- `docs/testing.md` is the test policy (what earns a test, what was purged in December 2026, and how to prove a
  removal loses no signal); the `test-review` skill is its procedure and `scripts/tests/` holds the coverage,
  mutation and timing tools.
- `src/main/resources/paper-plugin.yml` is hand-written; `PaperPluginYmlTest` and `verifyPluginJar`
  keep it in step with the classes.

## Owner preferences

- A rollback or restore never requires `r:` (2026-12-15). Without it the area is every world of the server; the
  one exception is a player who gives neither `r:` nor `u:`, who gets `rollback.default-radius` around them and
  a notice naming `r:all`. The rule lives in `QueryBuilder` (the default radius applies only when no actor is
  named) and `RollbackCommand` only sends the notice. Do not bring back a "give an area" refusal.
- A whole-server rollback nobody spelled out is confirmed, not refused (2026-12-15): neither `r:` nor `u:` and
  an area of every world waits for `/hawkeye confirm` (`RollbackConfirmations`, one per issuer, dropped by the
  issuer's next rollback or restore, gone after `rollback.confirm-seconds`). `r:all`, a world, `u:` and
  `#preview` run at once, so scripts that name their area are never asked.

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
- `ServerDatabaseIntegrationTest` runs the storage scenarios on real servers when
  `HAWKEYE_TEST_MYSQL` / `HAWKEYE_TEST_POSTGRES` hold `scheme://user:password@host:port/database`;
  otherwise it is skipped. Without Docker, real servers come from Maven Central binaries: PostgreSQL
  from `io.zonky.test.postgres:embedded-postgres-binaries-linux-amd64` (a `.txz` with `initdb` and
  `pg_ctl`) and MariaDB from `ch.vorburger.mariaDB4j:mariaDB4j-db-linux64` (`scripts/mariadb-install-db`
  and `bin/mariadbd`), unpacked under `~/.cache` and started on local ports. Verified 2026-11-16 on
  MariaDB 11.4.5 and PostgreSQL 18.6.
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
- MariaDB Connector/J reports matched rows, not inserted rows, for `ON DUPLICATE KEY UPDATE`, so an
  insert's update count is not "rows inserted" on MySQL; nothing relies on it.
- Heavy builds on this host go through `rtk proxy t3-build ./gradlew ...` (shared build slots).
- Cloud 2.0.0 recurses until `StackOverflowError` on an empty greedy `@Default("")`. Optional greedy
  parameter lists are `[parameters]` with a `@Nullable` argument read as `""`; an optional `[arg]`
  without `@Default` arrives as `null`.
- Cloud resolves a named suggestion provider while it parses each command that references it, so the
  bean declaring `@Suggestions(QueryInput.SUGGESTIONS)` (`LookupCommand`) is registered first
  (`@Order(Ordered.HIGHEST_PRECEDENCE)`). A `@Suggestions` method can take a `CommandInput`, whose
  `remainingInput()` is the whole greedy argument.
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
  guard so a caller's stage can never stop the writer thread.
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

## Dev mode facts (verified 2026-11-27)

- Each `/hawkeye dev generate` run takes a fresh node (`<server.name>-dev`, `-dev-2`, ...; `DevDataStore`):
  ranks restart at 0 per (second, node) (`IdAssigner`), so a second run over the same seconds under one node
  would repeat ids, and there is no cheap per-node lookup of used ranks. It writes straight into the archive
  (`EventStore.writeArchived`, one segment per batch) like the CoreProtect import, not through the live queue
  and the hot table.
- Dev and import events render with `lookup.remote-location` (`EventLines.location` compares the event's server
  with `server.name`), and `s:` does not filter by node (`QueryTargets.named` maps names to world scopes).
- Fake items and entities carry `DataVersion` 3955 (Minecraft 1.21.1) in 1.21.1 component shapes
  (`FakeItems`, `FakeEntities`), and real servers load them. `scripts/smoke/dev-data.txt` (it needs
  `dev-mode.enabled: true`, a fresh database and world, a flat overworld) passed on this Linux host on Paper
  26.3 build 253 (Java 25) and Paper 1.21.1 build 133 (Java 21), SQLite: validation replies, 5,000 events
  generated and looked up, a rollback of everything in the overworld (3,688 events: 2,889 blocks, 162
  entities, 446 skipped, the same on both servers because the generator is pure Java; creepers stood where
  none were before), no file under `errors`, then a 20-million run that answered `dev generate` with "already
  being generated", sent its first progress line 10 s after the start and stopped on `dev cancel`.
  Run again on 26.3 after the merge that encodes segments outside their transaction: the same result. On this
  host the server folders are `~/.cache/hawkeye-ref/dev-smoke` (Paper 26.3) and
  `~/.cache/hawkeye-ref/dev-smoke-1.21.1` (Paper 1.21.1); both may be cleared.
- Folia (verified 2026-11-28, the first Hawkeye run on Folia): `scripts/smoke/dev-data.txt` passed on Folia 26.3
  build 28 (Java 25, SQLite, this host; server folder `~/.cache/hawkeye-ref/folia-smoke`, may be cleared). The
  plugin enabled and registered its 10 command groups, the console got every reply, the rollback ran on the
  region threads (251 chunks in 3.5 s), the 20-million run reported progress and stopped on `dev cancel`, the
  plugin disabled cleanly, and the log held no thread-check error and no `errors` folder was written. Vanilla
  `forceload` and `execute if entity` work from the Folia console. Not run on Folia: a player as the sender
  (replies through the entity scheduler, `DevCommand.worlds` on the player's region thread) and every other
  scenario.
- The scenario's rollback counts depend on the world seed, not on the server: the fake part was always 3,705
  events found (2,889 blocks, 162 entities, 446 skipped) until 2026-12-06, when fake player kills and handled
  animals got names (`Payload.EntityInfo`), which draws more from the random stream; re-measure before comparing. The Folia world had villages inside the forceloaded
  512x512 blocks; once those chunks ticked, the grass under their buildings faded to dirt (real `#nature` block
  changes at y -61), and the 40 of them stored before the rollback began were rolled back too (3,745 found,
  2,929 blocks). Set `level-seed` in `server.properties` to compare two runs number by number.
- Checked by hand on 26.3 (positions depend on the stream, so the scenario cannot name them): a chest a fake
  player had broken came back with its slots, the data fixers having upgraded them (`"minecraft:enchantments":
  {"minecraft:unbreaking": 2}` from the stored `{levels: {...}}`, `stored_enchantments`, `damage`), and a
  painting with `block_pos` from the stored `TileX`/`TileY`/`TileZ`.
- A hanging entity's snapshot needs its place. With only `{id, DataVersion}`, 26.3 logged `Block-attached entity
  at invalid position: null` (an ERROR of the server, not of Hawkeye, so no error file) for each fake painting
  or item frame a rollback loaded; with `Pos`, `TileX`/`TileY`/`TileZ` and the facing it logs nothing.
- Fake places ignore the terrain: a mob respawned inside the bedrock layer falls out of the world, and most
  fake paintings and item frames have no wall behind them and pop off as items.
- Speed on this shared host (SQLite, 3 pack threads, load 5 and more, measured before segments were encoded
  outside their transaction): about 25,000 to 65,000 events a second in
  262,144-event segments; 1,885,041 fake events were 12.2 MB in 8 segments by `/hawkeye status` (6.5 B/event).
  With the minimum of 8 players nearly every event of a 5,000-event run is in the first world; a larger run
  has 5 to 8% in the others (players reach them by teleporting and stay a while).
- Paper 1.21.1 generates a flat world with entities in it (15 in the 32x32 chunks around the spawn; 26.3 had
  none), and prints `Test passed, count: N` where 26.3 prints `Test passed. Count: N`: a scenario for both
  matches `Test passed` and counts a mob nothing spawns with nobody online.
- The dev generator (`core.service.dev.fake`, main) and the benchmark's `Synthetic*` (test sources) are separate
  on purpose: the benchmark's stream (random gzip-like payloads, a boat entity id 1.21.1 lacks) backs its
  published figures, the dev one must be real, decodable NBT.
- The "Dev mode is on" announcement is INFO because every WARN from a `gg.moonrise.hawkeye` logger is filed by the
  error log (and posted to the webhook). The test log4j root is `warn`: `HawkeyeConfigProviderTest` raises the
  provider's logger to INFO with `Configurator.setLevel` and reads it through `ConsoleLines` on the root.
- `DevDataService.tune` (package-private, tests only; `DevDataTuning` for other packages) lowers the batch size
  below `archive.segment-events`' minimum and the 10 s progress interval. Progress is a fixed-delay task on the
  maintenance executor scheduled before `started` is called, so a test that holds the run inside `started` still
  hears progress.
- MockBukkit 4.122 `WorldMock#getMinHeight`/`getMaxHeight` and `getSpawnLocation` are implemented, so
  `DevCommand` reads the real world bounds in tests.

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

## Concurrency facts (verified 2026-12-10)

- The writer's two sleeps are different waits on `EventQueue`: `awaitWork` (ends at a full batch, a wake or the
  flush interval) and `pause` (ends at a wake or the delay only). A pause must never end on a full batch: the
  queue is not drained while the database is unreachable, so it stays full and the old code (back-off through
  `awaitWork`) spun. `WriterOutageBenchmark` (opt-in, `HAWKEYE_BENCH_WRITER=<report file>`), three alternating runs
  per side at load 6-11, medians: not ready 909 -> 0.5 ms writer CPU per second; inserts failing 927 -> 0.8 ms
  CPU per second and 14,233 -> 0.5 attempts per second; `offer` while not ready 258 -> 62 ns (contended lock).
  `EventWriterOutageTest` guards both.
- Lettuce 7.9: every `RedisClient.create` owns its Netty threads (`lettuce-nioEventLoop-*`, `lettuce-timer-*`);
  a client whose `connectPubSub` threw keeps them until `shutdown()`. `shutdown()` is already `shutdown(0, 2,
  SECONDS)` (no quiet period, at most 2 s), so the bus's close needs no shorter bound. `SyncBusReconnectTest`
  connects to port 1 and counts those threads (2 left per failed attempt before the fix, 0 after).
- `ArchiveLockBenchmark` (opt-in, `HAWKEYE_BENCH_LOCKS=<folder on disk>`; builds a template of 64 segments of
  65,536 synthetic events once, then a writer thread writes 100 hot events every 10 ms during each pass), three
  alternating runs per side at load 4-19, medians. Index catch-up from empty: the writer's longest write 4,404 ->
  1,464 ms (what is left is `PlaceIndex.apply` re-encoding index rows inside the transaction), its 99th
  percentile = longest -> 85 ms, the catch-up 5.9 -> 7.3 s (the writer gets about 3x as many writes in). Purging
  one of three worlds from all 64 segments: longest write 15,464 -> 508 ms, 99th percentile 15,464 -> 134 ms,
  writes failing with `SQLITE_BUSY` 2-8 a run -> 0, the purge 84 -> 86 s. The SHA-256 of every archive and index
  row after each pass is the same before and after. `ArchiveWriteLockTest` probes the write lock (busy timeout 0)
  from another connection at every segment read of a purge and a catch-up.
- SQLite pool size: `DatabaseFactory.SQLITE_MAX_POOL` (8) caps `storage.pool-size` (default 6), which gives the
  writer, the four `Hawkeye-Query` threads and `Hawkeye-Maintenance` a connection each; WAL readers do not block
  each other or the writer. The cap was 4, so four query tasks (two lookups: page and count each) held every
  connection and the writer waited in HikariCP although SQLite's write lock was free. `ArchiveLockBenchmark`'s
  `lookups` pass (four exact counts side by side for 8 s, `HAWKEYE_BENCH_LOCKS_PASSES=lookups`), three alternating
  runs per side at load 5-16, medians: the writer's longest write 3,990 -> 247 ms, writes done 10 -> 223.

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
  - writing (`writeArchived`, 3 pack threads) ran at about 5,000 events a second: zstd level 19 over about 50 MB
    of raw item NBT per segment, not the trigrams (the catch-up above decodes and indexes a segment in 0.85 s).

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
  count 1.3-1.5x slower; `ItemRule` hashes eight bytes a step. Testing a page's candidates best id first (to stop
  early) jumps between units and away from the cached answers of repeated payloads: a page that tests every
  candidate took 55 s in one run against 31 s before; in stored order, skipping rows that cannot make the page, it
  is 27 s (median of three, before 28 s).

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
- Timing on this host: `VACUUM` of a 60 MB file with 6 MB live took 0.6 s; the tests' 25-40 MB files take
  0.1-0.3 s. `@TempDir` is under the RAM-backed `/tmp` here, so the space tests stay at tens of MB.

- Archiving used to fail the same way on every pass when one batch could not be encoded (each pass reads the
  same oldest rows again): a zstd exception, a payload frame above `Compression.MAX_RAW_BYTES` (16,384 rows of
  over 4 KB of `data`), a row failing `SegmentEncoder.validate`. `ArchiveResilienceTest` covers the payload budget
  and a row poisoned by SQL (`amount = -5`); `CompressionTest` the zstd fallback through the `Compression.zstd`
  seam. `LENGTH(data)` in the `due` check keeps a young batch that only the budget fills from waiting 24 h.

## Version support (verified 2026-11-25)

- One jar for Paper 1.21.1 to 26.3. `src/main` compiles against `paper-api:1.21.1-R0.1-SNAPSHOT`
  (`paperOldest`) with `--release 21`; `src/newerApi` against the newest paper-api, also `--release 21`. Its
  compile classpath asks Gradle for Java 25 variants (`TargetJvmVersion` 25), because paper-api 26.x's module
  metadata declares Java 25; javac 25 reads those class files under `--release 21` without a warning. The
  tests compile and run on Java 25 against 26.3 and MockBukkit `v26.3`; main's classes, linked against
  1.21.1, run there unchanged. MockBukkit publishes `v1.21` (one line, 4.116.3), `v26.1.2`, `v26.2` and
  `v26.3` only, so older servers are covered by `scripts/compat/api_links.py` and real-server smoke runs.
- What Hawkeye uses that 1.21.1 lacks, from the cached paper-api jars: `EntitySerializationFlag` and
  `SpawnReason.BUCKET` 1.21.4; `Registry#keyStream` 1.21.5; `org.bukkit.block.Shelf` and
  `Tag.WOODEN_SHELVES` 1.21.9; `ItemCraftedEvent` 1.21.11 (1.21.10 has shelves but not it);
  `VehicleDestroyEvent#getDamageSource` 26.1.2; `EntityConstructEvent` 26.2; `EntityBreakEvent`,
  `EntityBreakByEntityEvent` and `Cushion` 26.3. paper-api 26.x is Java 25 bytecode, 1.21.x Java 21.
- Paper 1.21.3 turned `Attribute` and `Art` from enums into interfaces (and renamed `GENERIC_MAX_HEALTH` to
  `MAX_HEALTH`; Minecraft 1.21.2 renamed the key `generic.max_health` to `max_health`). A call compiled
  against 1.21.1 is an `invokevirtual`, which fails with `IncompatibleClassChangeError` on an interface
  unless Paper's plugin bytecode rewriting fixes it, and MockBukkit rewrites nothing. Main therefore looks
  max health up by key in `Registry.ATTRIBUTE` (`WorldWriter`) and reads a painting's size through
  `MethodHandle`s (`RespawnLocations`). `Registry#stream`, `Registry#get(NamespacedKey)` and
  `Registry.ATTRIBUTE` have the same descriptors on 1.21.1 and 26.3.
- The 1.21.1 baseline covers the libraries Paper ships too, not only paper-api: its Adventure has no type
  parameter on `ClickEvent` (main declares it raw; tests on 26.3 may write `ClickEvent<?>`), and its Gson is
  2.10.1, without 2.11's `Strictness` (`JsonReader#setLenient(false)` instead). `api_links.py` checks only
  Paper's own packages, so a feature branch written against 26.3 breaks only at `compileJava` (verified
  2026-11-26 merging the item-details work with version support).
- `@ConditionalOnApi`/`@ConditionalOnMissingApi` are Spring `@Conditional`s. Moss scans with
  `AnnotationConfigApplicationContext.scan`, whose scanner evaluates conditions on ASM metadata before it
  loads a class, so a gated class is never loaded on a server without its API (otherwise Spring's and
  Bukkit's reflection over a listener's methods fails on a missing event type). A name can be
  `Class#method` for a method added to an older class.
- `api_links.py` on 2026-11-25, main and newerApi against paper-api 1.21.1, 1.21.3, 1.21.4, 1.21.5, 1.21.6,
  1.21.8, 1.21.9, 1.21.10, 1.21.11, 26.1.2, 26.2 and 26.3 (build 249): no problems, and the gated classes
  active per version are the ones the version table expects. Moss 1.2.3, checked the same way (`main` set to
  its unpacked classes), links on all of them. plugin-engine 1.10.2 links from 1.21.8 on; before, only its
  dialog classes (`paper.dialog`, Paper's dialog API) and `paper.item.ItemBuilder` (from 1.21.5) do not,
  and Hawkeye uses neither. `PaperPlugin#onEnable`/`onDisable` start and stop `DialogCanvasRuntime`, which
  links on 1.21.1 and ran without an error there. (Git Bash does not translate a comma-joined path list for a
  native program: pass each folder as its own argument.) Every runtime library
  the loaders download is Java 21 bytecode or older (engine and Moss 21, Spring 6.2, ConfigLib and MariaDB
  Connector/J 4.0 17, HikariCP and Caffeine 11, the rest 8).
- `verifyPluginJar` requires `api-version` to be the Minecraft version of `paperOldest`, so moving one
  without the other (a Dependabot bump of `paperOldest`) fails the build.
- MockBukkit 4.122 `SimpleInventoryViewMock#convertSlot` throws `UnimplementedOperationException`, and
  `InventoryClickEvent`'s constructor calls it; `CraftClickListenerTest` overrides it.
- Real servers, 2026-11-25 on Windows, one jar (Java 21 bytecode, `api-version: '1.21.1'`): Paper 1.21.1
  build 133, 1.21.4 build 232 and 1.21.11 build 132 on Java 21; 26.1.2 build 74 and 26.3 build 262 on Java 25.
  On every one the plugin enabled (libraries resolved, commands registered), and `tnt-rollback.txt`,
  `kill-rollback-basic.txt` and `coreprotect-import.txt` passed, the import from a SQLite database CoreProtect
  25.0 wrote on Paper 1.21.1 (`coreprotect-generate-1.21.txt`; 163 rows, so its first count was 163, not 19):
  both stair states, the named Sharpness V sword and the coloured potion came back on all five, upgraded to
  the server's component format on 26.x. Not run on 1.21.x: `kill-rollback.txt` and
  `growth-and-physics.txt` (26.x commands); none of these ran on Folia (only `dev-data.txt` did, see Dev mode
  facts).
- CoreProtect item metadata is rebuilt by the running server's `ConfigurationSerialization`, which knows only
  its own Minecraft version's ids and component format: a meta map carries no data version, so Paper runs no
  data fixer on it (only a contained item's `v` is upgraded, never downgraded). The newest rows of a
  production CoreProtect 25 database (2026-11-01 to 11-25, CoreProtect schema 2.24.1; 54,949 item blobs in
  60,000 container, 40,000 item and 81 entity-container rows, written by a 1.21.2-1.21.4 server) imported
  124,950 events on each version. Blobs that could not be rebuilt, before and after the head and
  contents fixes (verified 2026-11-25):
  - 1.21.4: 4,929 before, 0 after. All 4,929 were the filter rejecting the wrapped `PlayerProfile` (4,918
    heads, 11 bundles holding heads).
  - 1.21.11, 26.1.2, 26.3: 5,436 before, 774 after. Left: 372 metas (267 heads, 105 netherite armour and
    tools) whose `unhandled` NBT holds `minecraft:dyed_color {rgb, show_in_tooltip}`, which Paper's
    `CraftMetaItem(Map)` fails on with `NoSuchElementException` from an `Optional.get()`; 386 shulker boxes
    whose `internal` `block-entity-components` items use enchantment `levels`, `show_in_tooltip`, attribute
    `modifiers` lists and `hide_additional_tooltip` (all changed in 1.21.5); and 16 `minecraft:chain`, which
    1.21.9 renamed `iron_chain` (`Material.matchMaterial` knows only the new name). No item inside a bundle
    or crossbow was left out.
  - 1.21.1: 14,312 before, 9,394 after. Left: 9,041 blobs with a `CustomModelData` value (the 1.21.4 component;
    `Specified class does not exist ('CustomModelData')`), 342 metas with 1.21.2+ ids (attributes without
    `generic.`, `white_bundle`), 11 `cyan_bundle` (no such item); and 1,220 items inside bundles and crossbows
    left out ("Newer version! Server downgrades are not supported!", data version 4189).
  Nothing that fails is Hawkeye's check any more: it is the importing server not reading another version's
  format. Rolled back on 1.21.4 from that import (world renamed `mundo` for the run, `a:-container` by one
  user each), a head came back with its `minecraft:profile` textures, a crossbow with
  `charged_projectiles`, five bundles with `bundle_contents` (heads inside) and a firework star with its
  `firework_explosion`.
- Measuring why blobs fail on a real server: `ServerItemDecoder` and `ItemExtras` log each failure at DEBUG.
  Start the server with `-Dlog4j.configurationFile=<copy of the server jar's log4j2.xml>` plus a `File`
  appender and `<Logger name="gg.moonrise.hawkeye.core.service.importer.mapping.item" level="debug"
  additivity="false">`; take each version's own `log4j2.xml` from `versions/<v>/paper-<v>.jar` (1.21.x and
  26.x differ: 26.x has no rewrite appenders). Paper's own reason is the `Could not call method ... for
  deserialization` error in `latest.log`.
- Paper 1.21.1 (server bytecode): `MobBucketItem` spawns with `MobSpawnType.BUCKET`, and
  `EntityType#spawn` turns every type but `DISPENSER` into `SpawnReason.SPAWNER_EGG`, so a mob from a
  bucket arrives as from a spawn egg (still recorded, under the remembered bucket user else `#spawn_egg`).
- Smoke runs on this Windows host: `run.py` passes no JVM options, so `JAVA_TOOL_OPTIONS` carries
  `-Djdk.net.unixdomain.tmpdir=<plain folder> -Djava.io.tmpdir=<plain folder>` (otherwise Paper crashes in
  its tick loop on Git Bash's 8.3 `TEMP`). Paper colours console output here, so `run.py` strips ANSI codes
  before matching. Java writes a pipe in the platform encoding (cp1252 on Windows): before `run.py` asked for
  `-Dstdout.encoding=UTF-8` and decoded with `errors="replace"`, the first non-ASCII item name an import logged
  killed its reader thread, the pipe filled, and Log4j's console appender blocked every later log line (a
  thread dump showed the server ticking and the import running), which looked like a hung server. 1.21.x logs `ERROR: No key
  layers in MapLike[{}]` when it creates a flat world from `level-type=minecraft:flat` with no
  `generator-settings`; the world is the classic flat one all the same. CoreProtect 25.0 defaults to
  `database-type: duckdb` (`database.duckdb`); `sqlite` gives the `database.db` the import scenarios use.
- Dialogs (verified 2026-11-27): Paper's dialog API (`io.papermc.paper.dialog`,
  `io.papermc.paper.registry.data.dialog`) is in paper-api 1.21.8, 1.21.11 and 26.3 with the same classes,
  except that `DialogAction.staticAction` takes a raw `ClickEvent` on 1.21.x (Adventure 4) and a
  `ClickEvent<?>` on 26.3; `ui.dialog.PaperDialogScreens` (gated on `NewerApi.DIALOG`) therefore uses no
  `ClickEvent`, only server-side callbacks. `ClickCallback.Options` defaults to one use and 12 hours
  (Adventure 4.24 and 5.2). MockBukkit 4.122 registers no `DialogInstancesProvider` or
  `InlinedRegistryBuilderProvider` (so the dialog builders and `Dialog.create` throw `NoSuchElementException`),
  and `PlayerMock#showDialog` is Adventure's empty default. The tests register `support.dialog.FakeDialogProvider`
  for both through `META-INF/services` and read dialogs back through `support.dialog.DialogPlayer` and
  `ShownDialog` (`press` runs a button's callback with a `FakeDialogResponse`).
- Lookup dialog (`experimental.dialog-lookup`, `ui.lookup.LookupDialogs`): two screens. Results is a multi-action
  dialog (summary, the chat's own `EventLines` components, shard warnings; Previous/Next/Filters, exit Close);
  Filters is a confirmation dialog (the last reply as a notice, one text field per prefix, `servers` only with
  `hawkeye.network`, the `count` toggle; Search/Close). Every outcome that is not a page with events (nothing
  found, a count, a refused parameter from Search, no session, a failed lookup) is the form with the chat line
  above it. `after_action` is CLOSE, so a press closes the dialog and the server shows a fresh one; the one-use
  callbacks capture only the player, a `LookupFilters` and a page number, and every handler first hops with
  `ServerThreads.runFor` and re-checks `hawkeye.lookup`. A dialog that cannot be shown falls back to the chat
  lines. `LookupFilters` fields hold no whitespace, so a field cannot add a second parameter.
  Not yet checked on a real client (2026-11-27):
  - that click events inside a dialog's body text (teleport `run_command`, the book callback) fire, and close the
    dialog;
  - the layout order: body, inputs and action buttons scrolling together, the exit and confirmation buttons in
    the footer;
  - that 300 px body lines and 100 px buttons fit the screen;
  - how paging feels with a close and reopen per press;
  - which thread runs a dialog callback on Folia.

## Error log facts (verified 2026-11-25)

- Paper's `log4j2.xml` (1.21.1 and 26.3 server jars): the root logger is `info` with a `MarkerFilter` for
  `NETWORK_PACKETS` and one `Async` appender (1.21.1 routes it through two `Rewrite` appenders, 26.3 straight to the
  console and `latest.log`); `log4j2.component.properties` sets only `log4j.skipJansi`, so there are no async
  loggers. A filter on the root `LoggerConfig` therefore runs on the logging thread before any appender and can
  drop an event and log a replacement; `core.diagnostic.Log4jCapture` does that, and log4j combines it with the
  marker filter into a `CompositeFilter`. Loggers print as `[%logger]` (the class name for `@Slf4j`, `Hawkeye` for
  the plugin's own logger, which Paper uses for "Could not pass event ..." and task failures).
- log4j-core per server: 1.21.1 2.22.1, 1.21.4 2.24.1, 1.21.11 and 26.1.2 2.25.2, 26.3 2.26.0 (the
  `libraries` folders). Main compiles against 2.22.1 (`log4jCore`, `compileOnly`; Dependabot must not move it past
  the oldest server's), the tests use 2.26.0 with `log4j-slf4j2-impl`. log4j-core's class files carry SpotBugs
  and bnd annotations it does not ship, so `-Xlint:all` warned `[classfile]` until the build added `-classfile`.
- A reconfiguration of the `LoggerContext` (`reconfigure()`, a `monitorInterval` reload) builds a new
  `Configuration` with its own root `LoggerConfig`, without the filter. `LoggerContext.setConfiguration` stops the
  old configuration (which stops its filters) and then fires a `PropertyChangeEvent` named
  `LoggerContext.PROPERTY_CONFIG` (2.22.1 to 2.26.0), so `Log4jCapture` listens for it, restarts itself and moves to
  the new root logger.
- The error log groups by message template (the format string before `{}` is filled), so a log call's format
  string must be constant per problem: vary only the `{}` parameters, never build the template from data, and
  never log different problems through one bare `"{}"` template (each would hide the others after the first).
- A log4j event and its message may be reused once the logging call returns (`ReusableLogEventFactory`, thread
  locals on by default), so the filter copies strings and the throwable into a `Problem` before it returns.
- Paper 1.21.1 `ServerPluginProviderStorage` catches whatever `onLoad` throws, logs `Error initializing plugin
  '%s' in folder '%s' (Is it up to date?)` with the stack trace, and still enables the plugin. Moss's `onLoad`
  assigns `MossPaper.CONTEXT` before `refresh()`, so after a failed refresh `CONTEXT` is an inactive context
  and `getBeansOfType` throws: `HawkeyePlugin` catches the failure, skips Moss's enable and Disableable beans
  for an inactive context, and disables itself from `onEnable` instead. Moss logs a failing `Loadable`,
  `Enableable` or `Disableable` itself (`Failed to enable {}` under `gg.moonrise.moss.paper.MossPaper`) and
  goes on; the error log files those as crashes because they are logged on the thread running Hawkeye's start.
- The engine's own loggers are relocated with it (`gg.moonrise.hawkeye.libs.engine...`) and are Hawkeye's;
  Moss and Spring loggers are shared by every Moss plugin, so they are Hawkeye's only on the startup thread.
  Another plugin's logger (named after the plugin, or its `prefix`) is never Hawkeye's, not even there: Hawkeye's
  enable registers `HawkeyeApi` in the `ServicesManager`, which on Paper fires `ServiceRegisterEvent` to other
  plugins' listeners synchronously, and Paper logs their failures under their logger (MockBukkit fires no such
  event). HikariCP starts every line with the pool name, so its events about a `Hawkeye-<shard>` pool
  (`DatabaseFactory.POOL_PREFIX`) are Hawkeye's: with MariaDB at a closed port, Paper 1.21.1 and 26.3 printed
  `Hawkeye-home - Pool is empty, failed to create/setup connection` with a stack trace (from
  `com.zaxxer.hikari.pool.PoolBase`) once a minute or so, beside Hawkeye's own retry warning. Lettuce's
  reconnect lines carry nothing Hawkeye-specific and are left alone.
- Java 21 and 25 name the same zone differently with `Locale.ROOT` (`CST` against `GMT-06:00`), so the files print
  times with the UTC offset (`xxx`).
- Real servers, 2026-11-25 on Windows (Paper 1.21.1 build 133 on Java 21, 26.3 build 262 on Java 25), MariaDB
  configured at `127.0.0.1:1`: the console showed `Could not connect to the database (attempt 1) ... (details in
  plugins/Hawkeye/errors/Error-2026-11-25-21-26.txt)` once, and the file held the header (Minecraft version,
  `Server type: Paper`, `Paper 26.3-262-827eeeb (MC: 26.3)`, Java, the plugin list) and attempts 1 to 5;
  `latest.log` held no Hawkeye stack frame. A `config.yml` that is not YAML gave one ERROR line naming
  `crash/Crash-...txt` (the startup thread's ERROR) on both, and `tnt-rollback.txt` passed on both with no
  `errors` or `crash` folder written. Not run on Folia.
- Without an SLF4J provider on the test class path every `@Slf4j` call was a no-op; the tests now log into a
  real log4j (root `warn`, a `Null` appender), and every plugin load in a test writes error and crash files in
  MockBukkit's temporary data folder (MockBukkit cannot build Cloud's manager, which Hawkeye logs as an ERROR at
  enable: a crash file). `core.diagnostic.ConsoleLines` (tests) records what the console would print. The tests
  have no JUL-to-log4j bridge (no `log4j-jul`), so a MockBukkit plugin's `getLogger()` line goes to JUL's console
  handler (stderr) and never reaches the filter; a test stands in for Paper's bridge by logging to log4j under the
  plugin's name.

- Review and webhook (verified 2026-11-25): a file counts as reviewed once it is in `errors/reviewed/` or
  `crash/reviewed/` (`core.diagnostic.ReportFiles`). The move runs on the error log's writer thread, between two
  writes, and repoints the problems whose file moved: their repeats are appended to the reviewed file. Before that,
  a real server showed the gap: a database retry repeated two seconds after `/he errors reviewed` and recreated the
  waiting file with only a repeat line (`0 problem(s)`). A file deleted by hand gets its header again on the next
  write. The webhook is read from `config.yml` in `onLoad` through
  `HawkeyeConfigProvider.readConfig` (the same ConfigLib mapping, no second parser), so a context that fails to
  start still reaches it; `core.service.diagnostic.ErrorReportService` then hands the error log the reloadable
  configuration. `Diagnostics` is registered in the context from `HawkeyePlugin.loadInitialComponents`, as Moss
  registers the plugin.
- Real servers, 2026-11-25 (Paper 1.21.1 on Java 21, 26.3 on Java 25), MariaDB at a closed port and
  `webhook-url` pointing at a local relay standing in for Discord: the first retry warning was posted once per
  server (embed titled `Warning on <server.name>`, the report file attached), `/hawkeye errors` listed its file,
  `/hawkeye errors reviewed` moved it, the next retries went to `errors/reviewed/`, and `/hawkeye errors` then
  showed nothing waiting. The spool warning at shutdown was a new problem: a new waiting file and a second post,
  sent before the server stopped. The URL's token appeared in no log. The join notice needs a client and was
  checked on MockBukkit only.
- An unquoted `${NAME}` value in YAML (`webhook-url: ${HAWKEYE_WEBHOOK_URL}`) starts a flow mapping and ConfigLib
  reports the whole file as not valid YAML; it has to be quoted (`'${HAWKEYE_WEBHOOK_URL}'`), as SnakeYAML writes it.
- Discord webhook body: `multipart/form-data` with `payload_json` and `files[0]`; `allowed_mentions: {parse: []}`
  stops `@everyone` in game text from pinging. Gson's `JsonElement#toString` does not HTML-escape. A `429` carries
  `retry_after` in seconds (a decimal) in its JSON body. `HttpClient#shutdownNow` exists from Java 21.
- MockBukkit 4.122: `PlayerMock#setOp` before `ServerMock#addPlayer` throws `NullPointerException`; tests add the
  player, make it an operator and fire `PlayerJoinEvent` again. A player without an explicitly registered
  permission has it when it is an operator (Bukkit's default `op`). MockBukkit's library loader logs `Failed to get
  hostname, using 'localhost'` at WARN on the thread enabling the plugin, which the error log files (and posts) as
  a startup error in tests; a real server loads libraries before `onLoad`.

## Credential facts (verified 2026-11-21)

- ConfigLib 4.8.1 rejects a number or boolean for a `String` field (`password: 123456`) unless the
  `NUMBER_TO_STRING`/`BOOLEAN_TO_STRING` coercion is configured, with `Number '123456' cannot be
  deserialized to type String ...`. Every enclosing section wraps a failure in `Deserialization of value
  '<the section as a map>' with type ... for field '...HawkeyeConfig.storage' failed.`, and that outer
  message is what `getMessage()` returns: before `ConfigFailures`, any wrong type in `storage`
  (`pool-size: many`) printed the whole section, password included. A YAML syntax error's own message is
  only `The configuration file at <path> does not contain valid YAML.`; its SnakeYAML Engine cause
  quotes the broken line. The credential fields use `TextValueSerializer` (any scalar is text).
- SnakeYAML writes `${HAWKEYE_DB_USERNAME}` back single-quoted (`username: '${HAWKEYE_DB_USERNAME}'`) and
  reads it back unchanged.
- Bukkit's `YamlConfiguration` (CoreProtect's `config.yml`) throws `InvalidConfigurationException` whose
  message quotes the broken line (`mysql-password: "hunter2...`); `SourceLocator` reports line and column
  only (`MarkedYAMLException#getProblemMark`).
- Driver messages that quote credentials, from the embedded servers: MariaDB Connector/J 3.5.1 `(conn=12)
  Access denied for user 'name'@'localhost' (using password: YES)` (SQLState 28000); pgJDBC 42.7.13
  `FATAL: role "name" does not exist` under trust auth (`password authentication failed for user "name"`
  under password auth). Both quote a bad property value: `error parsing url : Optional parameter
  connectTimeout must be Integer, was '...'` and `connectTimeout parameter value must be an integer but
  was: ...`. Neither connection's `toString()` shows anything (plain `Object.toString`), and Hikari logs
  `Added connection` at INFO only when `initializationFailTimeout >= 0` (Hawkeye uses -1).
- Properties against URL parameters (driver sources): Connector/J 3.5 copies the URL's query into the
  `Properties` it is given (it writes into the caller's object, so `RedactingDataSource` passes a copy)
  and maps both the same way, URL last; pgJDBC's `Driver.parseURL` lets URL parameters override
  properties and percent-decodes URL values, while a property is taken as it is.
- HikariCP 7.0.2 with `jdbcUrl` builds a `DriverDataSource` and calls its `setLoginTimeout(max(1,
  (connectionTimeout + 500) / 1000))`, which sets the JVM-wide `DriverManager.setLoginTimeout`. Connector/J
  takes its default `connectTimeout` (ms, else 30 s) from it and pgJDBC its `loginTimeout` (s, default 0).
  With `setDataSource` Hikari calls `setLoginTimeout` on that data source instead, so `DatabaseFactory`
  sets `connectTimeout` (ms) and `loginTimeout` (s) to the same value unless `parameters` names the key.
  pgJDBC's own `connectTimeout` (socket connect, 10 s) is unchanged.
- Lettuce 6.5.1 `RedisClient.create(String)` goes through `URI.create`, whose `IllegalArgumentException`
  quotes the whole URI (password included) for a malformed one; `RedisURI#toString()` masks credentials,
  and connect failures read `Unable to connect to host:port`.
- Spring registers a singleton named `systemEnvironment` (the environment map) in every context, so the
  bean that reads environment variables is `config.env.ProcessEnvironment`, not `SystemEnvironment`.

## CoreProtect import facts (verified 2026-11-21)

- Real-server check (2026-11-21): `scripts/smoke/coreprotect-generate.txt` on Paper 26.2 build 135 with
  CoreProtect CE 24.1 (Modrinth; it refuses to enable on 26.3: "Minecraft 26.3 is not supported") wrote a
  SQLite database of 13 `block` rows (11 `#tnt` breaks, 2 `#kill` kills) and 6 `container` rows (`#hopper`,
  blobs of 497 and 451 bytes for the sword and the potion). `scripts/smoke/coreprotect-import.txt` on Paper
  26.3 build 253 imported its 19 rows, imported nothing the second time, and rolled back from it: the
  stairs came back as `oak_stairs[facing=east,half=top]` (stored with block data) and
  `oak_stairs[facing=north,half=bottom]` (stored without: the server's default), the chest got back the
  sword with `custom_name` and `sharpness` 5 and the potion with `custom_color`. So item metadata written by
  CoreProtect on 26.2 is rebuilt by `ConfigurationSerialization` on 26.3. The same rows copied into a
  DuckDB file (CoreProtect's column layout) and into ClickHouse tables shaped like CoreProtect's views
  passed the same scenario on that server with each driver downloaded by `DriverResolver` on first use
  (DuckDB about 4 s for 80 MB): both drivers load under Paper's plugin class loader. Not checked: a DuckDB
  or ClickHouse database written by CoreProtect 25 itself (no released build runs on 26.3 yet). On this
  host the two server folders are `~/.cache/hawkeye-ref/coreprotect-gen` (Paper 26.2, CoreProtect) and
  `~/.cache/hawkeye-ref/import-smoke` (Paper 26.3, Hawkeye); both may be cleared. Re-run after cursor
  anchoring, the settle horizon and the catalog existence check were added: same 19 events, and the
  second run anchored nothing (no "renumbered" warning).
- CoreProtect 24.1 stores the version row as `2.24.1`, a non-player cause as a user with a NULL uuid
  (`#tnt`, `#hopper`, `#kill`), `/kill` as a kill by `#kill`, and a block whose state is the default
  without block data.

- `CoreProtectSourceIntegrationTest` runs the reader scenario on real engines when set:
  `HAWKEYE_TEST_COREPROTECT_MYSQL=mariadb://root:@127.0.0.1:33069/coreprotect` (the embedded MariaDB,
  database `coreprotect`), `HAWKEYE_TEST_COREPROTECT_DUCKDB=1` (with
  `JAVA_TOOL_OPTIONS=-Djava.io.tmpdir=$HOME/.cache/hawkeye-ref/tmp`; the jar is cached in
  `~/.cache/hawkeye-ref/drivers`), `HAWKEYE_TEST_COREPROTECT_CLICKHOUSE=http://default:@127.0.0.1:18123/default`.
  Verified on MariaDB 11.4.5, DuckDB 1.4.5.0 and ClickHouse 26.12.1; the import checkpoint scenario of
  `ServerDatabaseIntegrationTest` on MariaDB 11.4.5 and PostgreSQL 18.6.
- Table existence from the catalog (verified 2026-11-21 on SQLite, MariaDB 11.4.5, DuckDB 1.4.5.0 and
  ClickHouse 26.12.1 by the source tests): SQLite `sqlite_master` (`type IN ('table', 'view')`); MariaDB
  `information_schema.tables WHERE table_schema = DATABASE()`; DuckDB `information_schema.tables WHERE
  table_catalog = current_database() AND table_schema = 'main'`; ClickHouse `information_schema.tables
  WHERE table_schema = currentDatabase()`, which lists views too (CoreProtect's ClickHouse tables are
  views). On SQLite a view over a missing table is listed but fails on `SELECT`, which the import now
  reports instead of treating the table as absent.
- A local ClickHouse without Docker: the official single binary
  (`curl -fsSL https://builds.clickhouse.com/master/amd64/clickhouse`) in `~/.cache/hawkeye-ref/clickhouse`,
  started with `./clickhouse server -- --path=$PWD/data/ --tmp_path=$PWD/tmp/ --http_port=18123
  --tcp_port=19000 --mysql_port=0 --postgresql_port=0 --interserver_http_port=0 --listen_host=127.0.0.1`
  (plus `--logger.log=...`); user `default`, no password. Up in under a minute.
- Pinned on-demand drivers (`DriverArtifact`), SHA-256 of the Maven Central files (their published `.sha1`
  matched): `org.duckdb:duckdb_jdbc:1.4.5.0` `5f11500c4fe8af47cfb15b36bb92e22597ad2109556c1564823e2db1a210072e`,
  class `org.duckdb.DuckDBDriver`; `com.clickhouse:clickhouse-jdbc:0.10.0:all`
  `d83736e24306e11929b0cf81b3306ae903c6f51c735c509ad5680c88640d99ce`. The ClickHouse jar registers both
  `com.clickhouse.jdbc.Driver` (JDBC v2, used) and the older `ClickHouseDriver` wrapper, and does not shade
  SLF4J: `slf4j-api` must come from the parent class loader (Paper gives plugins one).
- ClickHouse 26.12 answers the 0.10.0 driver in a compression it cannot read ("Invalid LZ4 magic byte")
  unless the connection sets `clickhouse_setting_network_compression_method=LZ4` (what CoreProtect sets) or
  `compress=false`. With `binary_string_support=true` a `String` column reads as raw bytes through
  `getBytes` (JDBC type VARCHAR), which is how CoreProtect's views expose blobs.
- MariaDB Connector/J 3.5: `Connection.setReadOnly(true)` sends nothing to a single server unless
  `assureReadOnly` is set, so a write still succeeds; `SET SESSION TRANSACTION READ ONLY` makes the session
  refuse writes. `useSsl=true` is a deprecated alias that turns into `sslMode=verify-full` (with a warning);
  CoreProtect's `enable-ssl` does not check certificates, so the import uses `sslMode=trust`.
- MariaDB Connector/J 4.0 (CONJ-1321) changed the default `sslMode` from `disable` to `verify-full`. Against
  MySQL 8.4 and its self-signed certificate a login then fails with "Cannot use authentication plugin
  caching_sha2_password with a Self signed certificates" (verified 2026-11-25 with `HAWKEYE_TEST_MYSQL`).
  Dependabot's catalog bump (#13) did not show it: only `HAWKEYE_TEST_MYSQL` against a real MySQL does.
  `DatabaseFactory` therefore sets `sslMode=disable` unless the operator sets `sslMode` or `useSsl`, in any
  case, and defaults `allowPublicKeyRetrieval=true`. That is the importer's choice too (`SourceDialect`).
  Any `useSsl` makes Connector/J apply its legacy mapping (`useSSL=true` is `verify-full`).
- MySQL 8 answers a login for an unknown user as a decoy account with an authentication plugin picked at
  random. When it picks `sha256_password`, which Connector/J (3.5 and 4.0) does not implement, the driver
  reports "Client does not support authentication protocol requested by server" instead of "Access
  denied". `ServerDatabaseIntegrationTest.aRefusedLoginShowsNoCredential` accepts both.
- sqlite-jdbc's read-only `open_mode` is 65 (read-only plus the URI flag); opening a missing file read-only
  fails and creates nothing.
- CoreProtect's `/co purge` (`command/PurgeCommand.java`, 24.x/25.x) on SQLite copies each table into a
  new one with `INSERT INTO ... SELECT`; only `block` copies `rowid` as well, so every other table is
  renumbered from 1 in the same order and an import cursor's rowid then names a later row or none. On
  MySQL and DuckDB a purge deletes rows in place and row ids are kept. `RowidScan.anchor` handles both.
- CoreProtect's SQLite event tables have no declared key (the implicit `rowid` is the row id); `user` and
  `entity_spawn` declare `id INTEGER PRIMARY KEY`, an alias of the rowid, so `rowid` works on every table.
  DuckDB's explicit `rowid` column (CoreProtect's, fed by a sequence) is what `rowid` names in SQL there.
- MockBukkit 4.120 for the import's item decoding (verified 2026-11-21): `getClassByAlias("ItemMeta")` is
  MockBukkit's `SerializableMeta`, and `ConfigurationSerialization.deserializeObject` rebuilds plain,
  potion, leather, stew, banner and map meta from `ItemMeta#serialize()` output. But `new ItemStack(type)
  .hasItemMeta()` is `true` there (Paper: `false`), so "has components" is tested with
  `isSimilar(new ItemStack(type))`; `serializeAsBytes` then `deserializeBytes` drops a potion's custom
  colour; and `serializeAsBytes` of an item with attribute modifiers throws `ItemSerializationException`
  (`AttributeMock` is not `Serializable`). Tests check those through `ServerItemDecoder.rebuild`, before
  serializing.
- MockBukkit's `Bukkit.createBlockData(String)` fills the defaults as Paper does
  (`minecraft:oak_stairs[facing=east,half=bottom]` reads back with `shape=straight,waterlogged=false`) and
  throws `IllegalArgumentException` for an unknown material. `MockBukkit.createMockPlugin("CoreProtect")`
  makes `isPluginEnabled("CoreProtect")` true.
- An `ObjectInputFilter` set on a `BukkitObjectInputStream` applies to everything it reads, wrapped
  `ConfigurationSerializable` values included: a `java.io.File` in a blob is rejected with
  `InvalidClassException` before it is constructed. The JDK also checks the object `resolveObject` returns
  (`ObjectInputStream.checkResolve`), which for a wrapped value is what `ConfigurationSerialization` built:
  the server's own class, often outside `org.bukkit`. A head's `skull-owner` is Paper's
  `com.destroystokyo.paper.profile.CraftPlayerProfile` (alias `PlayerProfile`); `org.bukkit.**` alone
  rejected it with `InvalidClassException: filter status: REJECTED` (verified 2026-11-25 on Paper 1.21.4).
  `CustomModelData` resolves to `org.bukkit.craftbukkit.inventory.components.CraftCustomModelDataComponent`
  and passed. MockBukkit's `SkullMetaMock` writes its profile as a plain map, so tests register
  `PlayerProfileMock` with `ConfigurationSerialization` to get a wrapped one.
- CoreProtect's item lists beyond the meta (`ItemMetaHandler.serialize`, read back by `RollbackUtil
  .populateItemStack`, CoreProtect 25): a firework rocket or star clears its effects from the meta and
  appends three lists per effect, `[{type: FireworkEffect.Type, flicker, trail}]`, the colours and the fade
  colours (an empty list when there are none; CoreProtect counts lists, so the empty one matters). A bundle
  (`Bukkit_v1_17.getItemMeta`) or crossbow clears its contents and appends one list of
  `ItemUtils.serializeItemStack` maps: `"0"` is `ItemStack#serialize()` of the item without its meta and
  `"1"` its own metadata lists. `slot`, `facing` and `modifiers` lists always come last. A blob whose
  entries are not lists is CoreProtect's oldest format (banner patterns or shulker items straight in the
  root list); the newest rows of a production database had none.
- Paper 26.3's `ItemStack.deserialize` hands a map with `schema_version` to `UnsafeValues#deserializeStack`
  and reads only older maps by `v` (data version) and `type`; CoreProtect wrote nested items on Paper 1.21.4
  as `{type: ARROW, v: 4189}` (no `amount` when it is 1). MockBukkit's `ItemStack#serialize()` writes the
  `schema_version` form, so a test of the older form builds the map by hand. An unknown `type` ends in the
  `ItemStack` constructor's `IllegalArgumentException`.
- `ImportServiceIntegrationTest` runs the whole import (`ImportScenario`, every row kind) from real engines
  with the same variables as `CoreProtectSourceIntegrationTest`; the server engines are found through a
  written CoreProtect `config.yml`. It hard-links the cached driver jars from `~/.cache/hawkeye-ref/drivers`
  into the plugin's `drivers` folder (copies when the temp folder is on another file system), so nothing
  is downloaded. Verified 2026-11-21 on MariaDB 11.4.5, DuckDB 1.4.5.0 and ClickHouse 26.12.1, in one test
  JVM with the reader test: two DuckDB driver class loaders (the reader test's resolver and the plugin's)
  load side by side.
- MockBukkit's plugin class loader throws `NullPointerException` ("No jar file selected") from `findClass`
  for a class it does not have, where Paper's throws `ClassNotFoundException`; a `URLClassLoader` with it
  as parent then fails the same way. `DriverResolver` wraps its parent so either counts as not found.
- `.gitignore`'s `run/` (for Paper server folders) ignores every folder named `run`, packages included:
  the import's run loop was once written as `core.service.importer.run` and its files were silently left
  out of commits. Never name a package `run`; check `git status --ignored` after adding a package.
- `ImportBenchmark` (opt-in: `HAWKEYE_BENCH_COREPROTECT=<database.db>`, `HAWKEYE_BENCH_DIR`) runs the real
  import on MockBukkit with the default settings and writes `import-report.json` (source and target bytes,
  `dbstat` pages, `VACUUM INTO` sizes, rows, skips, time). Verified 2026-11-25 on an Apple M5 (10 cores) on a
  CoreProtect SQLite database of 13,509,310 rows (schema 2.24.1, 35 minutes, 13,509,220 `co_block` rows:
  one player's 11.4 million breaks, 2.0 million `#water`): 1,176,174,592 bytes (`co_block` 30.8 bytes per
  row, its three indexes 56.2) became 3,878,912 (0.29 bytes per event, 51 segments, nothing skipped) in
  17.5-17.9 s over three runs at load 3, byte-identical each time. At load 4-5 the same build and the
  build rebased onto the CoreProtect item fixes (#18) both took 21-25 s, so a slower run there is the host. `zstd -3` of the source file is 225 MB, `gzip -6`
  296 MB. The copy used is `~/.cache/hawkeye-bench/coreprotect-import/database.db`; the README's "Compared with
  CoreProtect" quotes these figures.
- `ImportService.tune` (package-private, tests only) lowers the batch size below `archive.segment-events`'
  minimum of 16,384 and the 30 s progress interval, so cancel and resume can be tested on a few hundred
  rows.



- Commit after every logical, working unit and push right after. Merge `origin/main`, never rebase or
  force-push published history.
- No AI attribution anywhere: commits, pull requests, release notes, code review comments, docs.
- Conventional commit prefixes (`feat:`, `fix:`, `build:`, `ci:`, `docs:`, `test:`, `chore:`).
- Strict Java style from the `java-development` skill: explicit visibility, `@NotNull`/`@Nullable`
  on parameters, no `return null`, records and sealed interfaces, SLF4J, constructor injection,
  layered packages, files under 1000 lines.
- Moonrise house build: Gradle Kotlin DSL, version catalog with camelCase aliases, the shadow jar
  named after the plugin in `build/libs`, the plain `jar` task disabled, the Java 25 toolchain (Hawkeye's
  classes are Java 21 bytecode so the jar also loads on 1.21.x servers).
- Every player-facing message is configurable (MiniMessage); commands, permissions and config keys
  are contracts with operators.
- Folia support by default (`folia-supported: true`): schedule through the engine `Scheduler` only.
- Hawkeye is public (`ericlmao/hawkeye`) under the GNU General Public License version 3 (`LICENSE`, the
  owner's choice on 2026-11-26). The engine shaded into the jar and Moss are MIT (their Maven Central
  POMs). Other Moonrise repositories carry no license file unless the owner adds one.

## CoreProtect fork import facts (verified 2026-12-16)

The branch `t3/coreprotect-fork-converter` is a one-off for the owner's move off `ericlmao/CoreProtect`; it is
not meant to be merged.

- The fork's SQLite layout (fork commit `3ad67ab`, `schema_version` 2, segment codec 4): the nine event tables
  hold only rows waiting to be packed; `co_segment` (one row per segment: `table_id` 0 block, 1 container,
  2 entity_container, 3 entity_interaction, 4 item, 5 sign, 6 chat, 7 command, 8 session; `min_time`/`max_time`
  always within one UTC day; `scalars` a directory, `payload` the blob bytes or NULL), `co_segment_unit` (the
  unit bodies, and for a compacted segment each unit's share of the payload), `co_segment_dict` (Zstandard
  dictionaries, by `dict_id`) and `co_cold_flag` (`rolled_back` of packed rows). `journal_mode` is `delete`, so a
  reader's transaction blocks the fork's writes.
- Rows inside a segment are ordered by place, and a compacted day is a few segments that each span the whole
  day: the reference database has days of up to 91,385,894 `block` rows (349 segments) and 27,690,682
  `container` rows. Nothing smaller than a day can be read in time order, hence `SortSpool`.
- Item payloads: `'C' 'I' 0x01` and a tagged tree (`CompactItemData`), stored raw inside segments; a row still
  waiting in its table may hold it as a Zstandard frame whose header names a dictionary (frame header byte
  `0x23`/`0x63`: a four-byte dictionary id) from `co_segment_dict`, found by `Zstd.getDictIdFromDict`. No object
  streams (`AC ED`) occur in the reference database. `block.meta` uses the sibling `'C' 'B'` form and is not
  imported, as with upstream.
- A frame stored with `size == length` and no Zstandard magic is plain (it did not shrink); anything else is
  inflated to the recorded size, with the segment's dictionary when `dict_id > 0` (the fork's
  `SegmentDictionary.decompress`).
- The reference copy (`~/.cache/hawkeye-bench/coreprotect-ref/db/database.db`) was taken while the server ran and
  lacks its last page: `co_entity` is unreadable and `COUNT(*)` on `co_item` answers 43,780 from an index where
  the table holds 43,757. Count waiting rows with `NOT INDEXED`.
- `PackedSourceBenchmark` (`HAWKEYE_BENCH_PACKED=<database.db> HAWKEYE_BENCH_DIR=<folder>`, optional
  `HAWKEYE_BENCH_PACKED_DAYS=<first>-<last>` and `HAWKEYE_BENCH_PACKED_TABLES`) reads tables through
  `CoreProtectSource` and checks strict `(time, rowid)` order and the row count; its lines go to
  `packed-report.txt`. On the reference database, one thread, 1 GB heap: the busiest day (`block`, 20756) gave
  91,385,894 rows of 91,385,894 in 317 s (289,000 rows/s) with a spool of 4.6 GB at its peak;
  `entity_container` 18,552,322 of 18,552,322 in 35 s (538,000 rows/s); `item` 4,337,849 (all the table and
  segments hold); `sign` 27,998.
- Real server (Paper 26.3 build 253, `-Xmx3G`, `~/.cache/hawkeye-ref/fork-smoke`, driven by
  `~/.cache/hawkeye-ref/fork-driver/drive.py`), a copy of the reference database cut down to days 20714, 20715
  and 20773 (33,214,292 packed rows, 181,431 waiting): 33,395,723 rows read, 33,356,422 events imported,
  248 folded and 39,053 without an equivalent action skipped, 0 displaced, in 251 s (133,000 rows/s); the
  second run imported nothing; `hawkeye.db` 34.1 MB in 128 segments. 87 item blobs did not decode on that
  server, none because of the format: the items carry enchantments of the production server's own datapack
  (`rpg:extension`, `rpg:telekinesis`, ...) which the test server's registry lacks, and decorated pots whose
  `minecraft:pot_decorations` is a list where 26.3 wants a map (written on an older version). Import on the
  production server, with its datapacks, on the version that wrote the history.
- Same server, the whole reference database (1,398,675,414 packed rows and 181,431 waiting, 1,398,856,845 in
  all), on a host busy with other work: 1,397,569,995 events imported and 1,286,850 rows skipped (1,271,657
  without an equivalent action, 14,913 folded sign snapshots, 280 with an unknown reference), which is every
  row; 0 displaced; about 4 h 30 min of importing (97,000 events/s over the first half, 80,000 over the
  second). The run was stopped twice by the harness's two-hour limit on a background command (at 697,895,500
  and at 1,271,006,484 events) and resumed from its checkpoint each time, with no row lost or imported twice;
  a further run imported nothing in 3 s. `hawkeye.db` 1.1 GB in 5,308 segments; `-Xmx3G` was enough (the
  spool's peak was not measured in this run). The final cursors equal the highest row ids of the source (`sign` 27,998,
  `entity_container` 18,552,322, `item` 4,337,849). The count of undecodable item blobs is kept per run, not
  in the checkpoint (411 in the last 126,716,598 rows). On that archive, after a restart, the first page of a
  `t:120d r:#world` lookup of containers, kills or items came within 4 s, and `#count` over the world
  (1,141,381,626 events) within 23 s.
- `auto-import` (`AutoImport`), same server, the three-day copy, no command typed
  (`~/.cache/hawkeye-ref/fork-driver/drive-auto.py` starts the server and waits for a log line): the first
  start was stopped at 3,147,116 events, the second resumed and finished at 33,356,422 in all (the figure of
  the commanded import), the third imported nothing in 4 s. The refusal while the fork is enabled was not
  tried on a real server: no build of the fork was installed there.
- A background shell command of the harness lives two hours at most: drive a longer import as several runs
  of `drive.py`, each resuming the last, and copy `logs/latest.log` aside first (`drive.py` rewrites
  `smoke.log`).
- MockBukkit cannot rebuild the items of a real server (`meta-type` maps of real metas, `CustomModelData`,
  `Equippable`, `PlayerProfile` aliases it does not register): each failure logs a stack trace through
  `java.util.logging`, about half the import's time, and 33 million rows produced over 700 MB of captured test
  output, which ran the Gradle daemon out of memory. Do not run `ImportBenchmark` on a database of the fork;
  use the real server.

## Environment facts (verified 2026-11-12)

- Checkouts under `~/Documents` live in an iCloud Drive file-provider domain. iCloud can write
  conflict copies of build outputs (`Foo 2.class`, `index 3.html`); a `Foo 2.class` in
  `build/classes/java/test` fails the test task with "wrong name". Fix: delete them
  (`find . -name '* [0-9]*' -not -path './.git/*' -prune -exec rm -rf {} +`, after checking no source
  file matches) and exclude the checkout, or at least its `build` and `.gradle` folders, from sync with
  `xattr -w 'com.apple.fileprovider.ignore#P' 1 <folder>` (macOS 14 or later; local, not in git).
- Local JDKs on the owner's Mac: Temurin 25 at `/Library/Java/JavaVirtualMachines/temurin-25.jdk`;
  the default `java` is OpenJDK 26. Gradle 9.9.0 runs on JDK 26 and compiles with the Temurin 25
  toolchain. Its "restricted method System::load" and `sun.misc.Unsafe` warnings (Gradle's
  native-platform, Lombok, ByteBuddy in MockBukkit) are harmless.
- plugin-engine (`gg.moonrise.engine`, from 1.10.1) and Moss (`gg.moonrise.moss`, from 1.2.3) are on
  Maven Central (verified 2026-11-21), so the build resolves from Maven Central and PaperMC only; no
  credentials are needed. Moss 1.2.2 was never published there. Publishing Hawkeye itself still goes to
  the Moonrise Nexus (`repo.moonrise.gg`) with `nexusUsername`/`nexusPassword`; no CI publishes
  (`./gradlew publish -Pversion=26.4` by hand).
- GitHub Actions in `moonrise-studios` refused to start any job on 2026-11-12 ("recent account
  payments have failed or your spending limit needs to be increased"); the run shows as failed with
  no steps. That is billing, not the workflow: build locally or on Jenkins until it is fixed.
- MockBukkit 4.119 loads a plugin through a ByteBuddy subclass in the unnamed package, and Moss scans
  `getClass().getPackageName()`, which would then be the whole class path. Tests load
  `support.TestHawkeyePlugin`, which repeats `MossPaper.onLoad` with the real base package. In tests
  the engine is not relocated, so its own beans (`PlayerArgument`, `Cooldowns`, ...) are not scanned.
- MockBukkit cannot build Cloud's `PaperCommandManager`: `HawkeyeCommandRegistry` logs the failure and
  the plugin still enables. Tests register the command beans on `support.TestCommandManager`
  (`TestPlugins.commands()`).
- `MockBukkit.load(Class)` gives the plugin a synthetic descriptor (version `0.0.0`): compare against
  `getPluginMeta().getVersion()`, never a literal. MockBukkit does not register the permissions of a
  `paper-plugin.yml`.
- MockBukkit builds a Bukkit `LibraryLoader` on every `registerEvents`, whose Maven resolver calls
  `InetAddress.getLocalHost()`. On macOS a host name missing from `/etc/hosts` waits 5 s for mDNS per
  call, so the test JVM resolves names from `src/test/hosts` (localhost only).
- MockBukkit 4.119 throws `UnimplementedOperationException` from, among others,
  `ScheduledTask.cancel()` for region and entity tasks; JUnit reports that as a skipped test.

## Build facts (verified 2026-11-12)

- Pinned and resolved: Gradle 9.9.0, Shadow 9.6.1, paper-api `26.3.build.246-stable` (and
  `1.21.1-R0.1-SNAPSHOT` as `paperOldest` since 2026-11-25), plugin-engine
  `1.10.2`, moss-paper `1.2.3` (both 2026-11-21), spring-context `6.2.13`, jakarta.annotation-api `3.0.0`, cloud-paper
  `2.0.1`, cloud-annotations `2.0.0`, configlib-yaml `4.8.1`, Lombok `1.18.48`, JetBrains annotations
  `26.1.0`, JUnit `6.1.3` with platform launcher `6.1.3`, MockBukkit `mockbukkit-v26.3` `4.120.0`,
  ArchUnit `1.5.1`.
- The engine jar is a fat jar whose POM declares no dependencies. Moss, Spring, Jakarta annotations,
  Cloud and ConfigLib are `compileOnly` (and on the test class path) because the engine
  `PaperPluginLoader` downloads exactly these versions at server start. When the engine version
  changes, read the new loader's defaults and move the catalog with it; Dependabot ignores these
  five for that reason.
- Engine 1.10.2 `PaperPluginLoader.classloader(builder)` calls `onClassLoaderInit(builder)`, then reads
  `libraries()` (`group:artifact:version` strings; an entry with the same `group:artifact` as an engine
  default replaces it), then `addLibraries(resolver)`. It resolves from the Maven Central mirror only
  (1.10.1 also asked the Moonrise Nexus, and loaded Moss 1.2.2); 1.10.2 changes nothing else.
- The shadow jar bundles our classes and the engine only (an include filter), relocates
  `gg.moonrise.engine` to `gg.moonrise.hawkeye.libs.engine` and excludes the engine's
  `PaperCommandRegistry`, which runs handlers on Cloud's async coordinator; `HawkeyeCommandRegistry`
  uses `simpleCoordinator` instead. `verifyPluginJar` checks all of it, plus the package directory
  entry Spring needs to list classes.
- Moss 1.2.3 (as 1.2.2) `MossPaper.disableComponents` ends with `Bukkit.getScheduler().cancelTasks(this)`, which
  throws on Folia and skips the Spring context close; `HawkeyePlugin` overrides it with the global
  region and async schedulers.
- Moss lifecycle: `Loadable` (after the context refresh in `onLoad`), `Enableable`, `Disableable` and
  the engine's `Reloadable` (run by `PaperPlugin.reload()`); `@PostConstruct` works. Every `Listener`
  bean is registered at enable.
- Dependabot bumps only `gradle/libs.versions.toml`. `HawkeyePluginLoader.LIBRARIES` holds the runtime
  library coordinates by hand, so a Dependabot pull request that moves HikariCP, sqlite-jdbc, MariaDB,
  PostgreSQL, Caffeine, Lettuce or zstd-jni fails `HawkeyePluginLoaderTest` until the loader moves with it
  (verified 2026-11-25 on ericlmao/hawkeye#13).
- paper-api `26.3.build.256-stable` adds the `minecraft:world_clock` registry; MockBukkit `mockbukkit-v26.3`
  4.122.0 up to 4.125.0 has no data for it, so `MockBukkit.mock()` throws `InternalDataLoadException`
  ("Null JSON element while retrieving `minecraft:world_clock`") and every MockBukkit test fails. paper-api
  stays at build 249 until a MockBukkit release knows the registry (verified 2026-11-25).
- Dependabot ignores `io.papermc.paper:paper-api` (owner's call, 2026-11-30). It cannot tell `paper` from
  `paperOldest` (same module) and bumped `paperOldest` 1.21.1 to `26.3.build.263-stable` (ericlmao/hawkeye#32),
  which would drop every server below 26.3. Move both Paper versions by hand.
- `processResources` expands `${version}` in `paper-plugin.yml`; `release.yml` passes `-Pversion=<tag>`.
- Test speed (verified 2026-12-10, 6-core host shared with other builds): a test worker JVM peaks at 0.9-1.1 GiB
  resident with the 512 MiB heap (class metadata, code cache, native SQLite and zstd), and pays about 15 s of
  cold MockBukkit and Spring start once. `maxParallelForks` is half the cores, at most 4, at most one per
  1.5 GiB of memory beyond 3 GiB (`HAWKEYE_TEST_FORKS` overrides it); `forkEvery` stays 0. Gradle also caps
  forks at `--max-workers`: the agent host's `~/.gradle/gradle.properties` sets `org.gradle.workers.max=2`, so
  tests run in 2 workers there. The build performance audit measured `-XX:TieredStopAtLevel=1` making the segment
  codec decoding about 15x slower, so the test JVMs keep the default compilers.
- `support.TestHawkeyePlugin` scans `gg.moonrise.hawkeye` on the first plugin load in a JVM and registers the
  classes found (133 components) on every later one: the same bean definitions in the same order (checked
  definition by definition on 2026-12-10). A component class added at run time would not be picked up.
- `ArchitectureTest` and `ApiConditionTest` import the main and newerApi class directories
  (`support.PluginClasses`, system property `hawkeye.plugin.classes`) with
  `resolveMissingDependenciesFromClassPath=false` (`src/test/resources/archunit.properties`): the same 788
  classes as `importPackages` with `DO_NOT_INCLUDE_TESTS`, and the same violations for rules on our own
  packages. A rule on outside classes still sees the dependency, but an unresolved interface prints as
  "extends class" instead of "implements interface".
- The test task passes paths through `CommandLineArgumentProvider`s (inputs by content), so its build cache key
  does not depend on the checkout's location. `@TempDir` folders go under `build/tmp/test`
  (`java.io.tmpdir`): `/tmp` is tmpfs on the agent host, where fsync is free and memory is shared.
  `SqliteHarness` opens SQLite with `synchronous=OFF` (otherwise the production pool): on disk the five
  SQLite-heavy store test classes took 62 s instead of 80 s.
- Suite size and time after the December 2026 purge (verified 2026-12-10, `./gradlew test --rerun`, three
  alternating runs each on the shared agent host, load 3-11): pre-purge `5b138d8`, 1,324 test methods, median
  303 s wall; purged suite, 699 methods (652 kept from the old suite plus later regression and format tests),
  median 143 s. Coverage went from 89.8% to 90.3% for lines and from 81.3% to 82.1% for branches. The figures and
  the PIT comparison are in `docs/testing.md`.
- PIT on this project: pass system properties through `JAVA_TOOL_OPTIONS`, because PIT's `--jvmArgs` splits on
  commas and breaks a class path. Add commons-text and commons-lang3 to PIT's class path, since
  pitest-junit5-plugin 1.2.3 needs them. A full-codebase run takes many hours: plugin-boot tests cover most
  classes, so every surviving mutant re-runs hundreds of tests. Scope runs with `scripts/tests/pit.sh`, or sample
  with `--features=+CLASSLIMIT(limit[6])`.
- CI pins `gradle/actions/setup-gradle@v5` on purpose. v6 (2026-03) moved caching into the closed-source
  `gradle-actions-caching` component; using v6 accepts the Gradle Terms of Use. Dependabot ignores
  `gradle/actions >= 6` until the owner decides to accept them.

## Release facts

- Versions follow MyCore's scheme and are year.quarter, computed in `build.gradle.kts` (there is no
  `version` in `gradle.properties`): a stable release is `26.4` (a second one in the same quarter
  `26.4.1`), a Jenkins build `26.4.B<BUILD_NUMBER>`, anything else `26.4-SNAPSHOT`. The quarter comes from
  the HEAD commit's date in UTC, so a rebuild of an old commit keeps its version. The build fails on any
  other version. The jar is `build/libs/Hawkeye-<version>.jar`.
- Jenkins (`ci.moonrise.gg`, `Jenkinsfile`) builds and tests every push. GitHub Actions runs on releases
  (`release.yml`, `update-modrinth-description.yml`) and on pushes to main only to upload a Modrinth alpha
  (`modrinth-dev-build.yml`, which runs `./gradlew build` first).
- A release is: publish a GitHub release tagged `26.4` (`v26.4` also works). `release.yml` builds
  `-Pversion=26.4` (jar and `verifyPluginJar`, no tests: Jenkins ran them), attaches `Hawkeye-26.4.jar` and
  uploads the same jar to Modrinth (`./gradlew modrinth`): a release, or a beta for a GitHub pre-release, with
  the release notes as changelog, else the `## [26.4]` section of `CHANGELOG.md`, else a link to it. Without the
  `MODRINTH_TOKEN` secret the upload is skipped with a warning. Nothing to bump afterwards.
- Without GitHub Actions: build locally with `./gradlew build -Pversion=26.4` and attach
  `build/libs/Hawkeye-26.4.jar` with `gh release create 26.4 --verify-tag`.
- `MODRINTH.md` is the Modrinth project description (Modrinth slug `hawkeye`, free on 2026-11-26). Links and
  images in it are absolute (GitHub, `raw.githubusercontent.com/.../main/assets/banner.png`): Modrinth cannot
  resolve repository paths.
- The logo is the hawk (`assets/logo.png`, from the owner's image on 2026-11-26); `assets/icon.png` is it on a
  256x256 transparent square for the Modrinth project icon. `assets/banner.svg` (the logo embedded as a data
  URI) is the banner's source and `assets/banner.png` its 1600x480 export, which `MODRINTH.md` (absolute URL) and the top of `README.md` (relative `assets/banner.png`) show: a PNG
  looks the same everywhere, where an SVG's text depends on the viewer's fonts. `assets/builtbybit-cover.svg` is the same
  artwork laid out for BuiltByBit's cover image (exactly 1024x512, square corners), exported to
  `assets/builtbybit-cover.png`. Export either PNG with Playwright's headless shell, which keeps the viewport
  at the window size (full Chromium's `--headless` shrinks it): `headless_shell --no-sandbox --hide-scrollbars
  --force-device-scale-factor=1 --window-size=1024,512 --screenshot=<out.png> file://<in.svg>`. `update-modrinth-description.yml` PATCHes it into the project on a published
  release when it changed since the previous tag (or on the first release), and on every manual run. It needs
  the repository secret `MODRINTH_TOKEN`, a Modrinth personal access token with "Read projects" (Minotaur resolves
  the slug, and a draft or unapproved project is invisible without it), "Write projects" (the description) and
  "Create versions" (the uploads);
  `MODRINTH_PROJECT_ID` is optional (defaults to `hawkeye`). The Modrinth badges show "not found" until the
  project exists.
- Modrinth versions come from Minotaur (`com.modrinth.minotaur` 2.10.0, `modrinth { }` in `build.gradle.kts`),
  configured through `MODRINTH_*` environment variables; `MODRINTH_DEBUG=true` prints the upload instead of
  sending it (verified 2026-11-26 for both workflows' steps). Its task reads `Task.project` at execution time, so
  it is marked `notCompatibleWithConfigurationCache`. A version lists the loaders paper, folia and purpur and the
  Minecraft versions in `gradle.properties` (`modrinth.gameVersions`, 1.21.1 to 26.3), which move with
  `paperOldest` and `paper`. Dev builds (`modrinth-dev-build.yml`) are alphas numbered `26.4-SNAPSHOT+<sha7>`
  (the jar says `26.4-SNAPSHOT`); the repository variable `MODRINTH_DEV_BUILDS=false` turns them off.
- `.github/release.yml` groups GitHub's generated release notes by pull request label (copied from QuestsPlus).
