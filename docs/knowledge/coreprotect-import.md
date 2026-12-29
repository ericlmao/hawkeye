# CoreProtect Import Facts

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
  denied", which names nobody and so proves nothing about hiding the name. The tests of a refused login
  (`ImportServiceIntegrationTest.wrongMysqlCredentialsAreNeitherShownNorLogged` and
  `ServerDatabaseIntegrationTest.aRefusedLoginShowsNoCredential`) therefore use the fixture's own user with a
  wrong password (2026-12-29).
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

## Block data (verified 2026-12-23)

- Where CoreProtect keeps what a block held, in `block` rows: a spawner's `data` is the `entity_map` id of its mob; a
  player head's `data` is a `skull` rowid (`owner`: a UUID, or a name in old rows; `skin`: a URL since 23, which
  writes the texture property's value and signature when the URL cannot be had); banners, shulker boxes and command
  blocks are in `meta` (`BlockUtils.processMeta`). Breaks and placements carry both alike.
- `meta` is a Java stream (`BukkitObjectOutputStream` of a `List<Object>`) on SQLite and MySQL, and CoreProtect 25's own
  compact form on DuckDB and ClickHouse (`BlockMetaCodec`, first bytes `CB`). `CompactBlockMetaTest` holds blobs made
  by running CoreProtect's own codec: make new ones the same way when its version byte changes, do not write them by
  hand.
- A shulker box's list has items without slots (CoreProtect drops empty slots before it writes), so the import fills
  the box from the first slot on, as CoreProtect's own rollback does. A count or an order can be checked, a slot cannot.
- When a chest breaks, CoreProtect also logs its items as `container` withdrawals of the same second. For a shulker box
  it does not (`containerBreakCheck` leaves them out): what the box held is in `meta` alone. Rows of one second have no
  order between tables and `block` rows are read first, so what a player or hopper put in or took out in the box's last
  second would come after the break and count for the next container there. `RowBase.later` puts the break behind it.
- Mob names in `entity_map` are Bukkit's of that time: `ServerBlockDataDecoder.RENAMED` has every name that changed. The
  name itself is tried first.
- A head's item is written as raw NBT of 1.21.1 (`HeadItem`), not with a `SkullMeta`. Setting a profile without
  textures there asks Mojang, one request per head, and an import has thousands.
- A server looks a head's skin up once it stands in the world, but only for a profile with an id or a name alone (seen
  on 1.21.1; from 1.21.9 on the client does it). So a head without a skin in `skull` gets no name beside its UUID. With
  a skin the name comes from CoreProtect's `user` table and stays empty for owners who never joined.
- `Attribute` was an enum before 1.21.3 and is an interface since. An `ObjectInputStream` cannot read the old constant
  as a key, which lost the whole item, or the whole shulker box. `ItemMetaStream` reads it as `FormerAttribute`, an enum
  with the same constants. Test such a blob with one written by the old API, not by the API the tests run on.
  `ItemExtras.attributeNames` then tries the names of old and new servers, for 1.21.1 only knows
  `generic.attack_damage`.
- MySQL's driver loads a whole result into memory unless `setFetchSize` is set, and a page of `block` rows may hold
  thousands of shulker boxes. `RowidScan` sets it for the MySQL dialect.
- Not in CoreProtect at all: custom names of shulker boxes and heads, locks, loot tables, a spawner's delay and nested
  spawn data, a sign's dye, glow and wax on break rows.
- MockBukkit loses `BlockStateMeta` in `serializeAsBytes`, so the spawner's and the banner's data after the bytes are
  checked on real servers only.
- Real-server check: `scripts/smoke/coreprotect-generate-blocks.txt` on Paper 26.3 build 278 with CoreProtect CE 25.0
  (DuckDB) and on Paper 1.21.1 build 133 with CE 23.2 (SQLite), then `coreprotect-import-blocks.txt` on both and the
  1.21.1 database on 26.3 too: mobs, heads, patterns and shulker contents came back after a rollback, and after a
  restore and an undo. A head whose owner is a real account and has no skin in the database got it from Mojang on 1.21.1. Command blocks survive TNT, so they are covered by unit tests alone. Server folders:
  `~/.cache/hawkeye-ref/smoke/` (may be cleared).
