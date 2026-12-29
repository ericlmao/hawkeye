# Dev Mode, Credentials & Environment

## Dev mode facts (verified 2026-11-27)

- Each `/hawkeye dev generate` run takes a fresh node (`<server.name>-dev`, `-dev-2`, ...; `DevDataStore`):
  ranks restart at 0 per (second, node) (`IdAssigner`), so a second run over the same seconds under one node
  would repeat ids, and there is no cheap per-node lookup of used ranks. It writes straight into the archive
  (`EventStore.writeArchived`, one segment per batch) like the CoreProtect import, not through the live queue
  and the hot table.
- Dev nodes keep their remote labels. CoreProtect history uses the [position’s owner](multi-instance.md).
  A named lookup selects the server’s zones or, without zones, its world scope.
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
- `storage.port` is text (`PortValueSerializer`) so it can hold `${HAWKEYE_DB_PORT}`. ConfigLib 4.8.1 refuses an
  `Integer` from a custom serializer ("The serializer produced an invalid target type"): digits go back as a
  `Long`, which keeps `port: 0` unquoted (2026-12-21).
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
- Lettuce (6.5.1 to 7.9.0) `RedisClient.create(String)` goes through `URI.create`, whose `IllegalArgumentException`
  quotes the whole URI (password included) for a malformed one; `RedisURI#toString()` masks credentials,
  and connect failures read `Unable to connect to host:port`.
- Spring registers a singleton named `systemEnvironment` (the environment map) in every context, so the
  bean that reads environment variables is `config.env.ProcessEnvironment`, not `SystemEnvironment`.

## Global settings facts (verified 2026-12-21)

- `config.provider.GlobalSettingsCodec` moves values between ConfigLib and the `setting` table through YAML text.
  ConfigLib's loader resolves a plain `${NAME}` scalar to the tag `!ENV_VARIABLE` and then fails the whole read
  ("The input stream does not contain valid YAML", cause "could not determine a constructor for the tag
  !ENV_VARIABLE"); its own writer quotes such text. Any YAML Hawkeye dumps for ConfigLib to read registers
  `EnvScalarConstructor.ENV_TAG` as an implicit resolver so SnakeYAML quotes it too.
- `DumperOptions.setDereferenceAliases` only exists from SnakeYAML 2.6; Paper 1.21.1 ships 2.2, so main never
  calls it.
- A `messages.yml` (or any YAML) key named `off`, `on`, `yes` or `no` loads as a Boolean key in SnakeYAML's
  YAML 1.1 mode: never name a config field like that (`settings.disabled`, not `settings.off`).
- `ServerDatabaseIntegrationTest` is opt-in (env variables) and CI skips it, so its pins can go stale unnoticed:
  run it against the embedded MariaDB and PostgreSQL (architecture.md) after a storage change. Its place index
  catch-up pin was still 4 after version 8 made catch-up also count item texts (fixed to 4 + 4 on 2026-12-21).
- `HawkeyeConfigProvider` composes a global-settings snapshot from the last files read (`files`), so whatever a
  reload keeps from the running config (`HawkeyeConfig.retainTopology`: `server`, `network`) must be kept on
  those files too, or the next table change publishes the renamed server before the restart.
- `GlobalSettingsCodec.export` takes about 3 ms, and the settings screen asks for its result on the player's thread for
  every section it shows. Each published snapshot keeps its own (`Snapshot.globalValues`, written when first asked for),
  so nothing has to be dropped after a change: a reload or a changed table publishes another snapshot. Measured on
  2026-12-29: the fields of a section 3.2 -> 0.30 ms, a poll that changes nothing 2.3 -> 0.02 ms.
- `/hawkeye reload` runs on the `Hawkeye-Config` thread (`ConfigReloadService`), because ConfigLib reads and rewrites
  all three files: about 10 ms on a warm server, without a limit on a disk that hangs. The new values are active when
  the reply arrives, not when the command returns. Startup and `PaperPlugin.reload()` still read on their own thread
  (`HawkeyeConfigProvider.load`, `reload`). Things to keep:
  - A request never joins a reload that is running: that one may have read a file before the edit. Sixteen wait.
  - `reloading` in `HawkeyeConfigProvider` covers a whole reload, `lock` only the change of the snapshot, so a slow disk
    does not hold up global settings, and a table applied meanwhile is part of what the reload publishes.
  - Never interrupt the thread. ConfigLib writes in place, and an interrupt closes the file half written. A stop waits up
    to 30 seconds for the running reload, which then publishes nothing.
  - RCON gets `general.reload-started` at once and the outcome in the log. `RconConsoleSource` is one buffer for all
    commands, sent when the command returns and emptied before the next one, so a later reply is lost or ends up in the
    answer to another command. That holds for every command that replies later (`/he status`, lookups).
- A table problem names the key as the table does (`commands.root-aliases: ...`, `lookup.page-size must ...`):
  the dialog finds the broken fields by that prefix (`GlobalSettingsCodec.names`). `GlobalSettingsCodec.apply`
  stops at the first stage that fails (YAML, then config.yml, then commands.yml), so one broken key can hide
  another: `checkGlobal` puts every untouched broken key back to its active value until the rest reads, or a save
  could never get past a second broken key. A problem that names no key (`ConfigFailures.NO_KEY`, "a value: ...")
  still refuses every save: such a table is repaired in the database by hand.
- The settings dialog picks a widget from the value's YAML shape (`GlobalSettingsCodec.kind`), not from the key: a
  number gets a slider only when its key is in `SettingsDialogLayout.SLIDERS`, whose ranges come from the config
  classes' constants (`LookupSettings.MAX_PAGE_SIZE`, ...) and are pinned against the file's validation by
  `SettingsDialogLayoutTest`. A slider for an open-ended number would refuse valid values above its end.
- Driving the dialog on the camera client (mc-ai-e2e): `run button` clicks only widgets in view, and a dialog's
  Save sits below the scroll. A client Groovy script that finds the widget and calls `onPress`, `EditBox.setValue`,
  or a press and release on a slider at `x + 4 + (width - 8) * fraction` works; arrow keys do not move an unfocused
  slider.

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
- MockBukkit fires `LifecycleEvents.COMMANDS` on the first `ServerMock#dispatchCommand`, so a test can run a command
  through the server's dispatcher (`PaperCommandsMock.INSTANCE.getDispatcherInternal()`); the namespace there is the
  test plugin's name. Most tests register the command beans on `support.TestCommandManager`
  (`TestPlugins.commands()`), which runs a command in process and waits for it.
- `MockBukkit.load(Class)` gives the plugin a synthetic descriptor (version `0.0.0`): compare against
  `getPluginMeta().getVersion()`, never a literal. MockBukkit does not register the permissions of a
  `paper-plugin.yml`.
- MockBukkit builds a Bukkit `LibraryLoader` on every `registerEvents`, whose Maven resolver calls
  `InetAddress.getLocalHost()`. On macOS a host name missing from `/etc/hosts` waits 5 s for mDNS per
  call, so the test JVM resolves names from `src/test/hosts` (localhost only).
- MockBukkit 4.119 throws `UnimplementedOperationException` from, among others,
  `ScheduledTask.cancel()` for region and entity tasks; JUnit reports that as a skipped test.
