# Minecraft Version Support & Error Log Facts

## Version support (verified 2026-11-25)

- One jar for Paper 1.21.1 to 26.4 (26.4.1 included; Folia has no 26.4 build yet). `src/main` compiles against `paper-api:1.21.1-R0.1-SNAPSHOT`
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
- `api_links.py` on 2026-12-27, main and newerApi against paper-api 26.4 (build 71, alpha): no problems, the same
  gated classes active as on 26.3. The real-server runs on 26.4 and 26.4.1 are under "Commands use no Minecraft
  class" below.
- `api_links.py` on 2026-11-25, main and newerApi against paper-api 1.21.1, 1.21.3, 1.21.4, 1.21.5, 1.21.6,
  1.21.8, 1.21.9, 1.21.10, 1.21.11, 26.1.2, 26.2 and 26.3 (build 249): no problems, and the gated classes
  active per version are the ones the version table expects. Moss 1.2.3, checked the same way (`main` set to
  its unpacked classes), links on all of them. plugin-engine 1.11.0 (checked
  2026-12-31) links from 1.21.8 on, except `commands.paper.internal.PaperInternals`, which uses server classes no API
  jar has and Hawkeye never reaches. Before 1.21.8 its dialog classes (`paper.dialog`, Paper's dialog API),
  `paper.item.ItemBuilder` (from 1.21.5) and `BlockPredicateParser` do not link either, and Hawkeye uses none there. `PaperPlugin#onEnable`/`onDisable` start and stop `DialogCanvasRuntime`, which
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
- Commands use no Minecraft class (verified 2026-12-22, when `BrigadierCommandManager` served every version; since
  2026-12-31 only those before 1.21.8, see the next entry). Minecraft 26.4 removed
  `net.minecraft.commands.synchronization.ArgumentTypeInfos`, which Cloud 2.0.1's `PaperCommandManager` looks up by
  reflection in its constructor, so on 26.4 no command registered (Incendo/cloud-minecraft#176; the fix, #175, is not
  merged). `command.registry.BrigadierCommandManager` builds the same Brigadier tree from `cloud-brigadier` and gives
  it to Paper's `Commands` registrar, and registers no Bukkit parsers. Do not go back to Cloud's
  `PaperCommandManager`: Hawkeye's arguments are words, numbers and text, and an NMS lookup breaks again with the
  next Minecraft version. Old and new jar gave the same console replies on Paper 1.21.1 build 133 and 26.3 build 277.
  A protocol client got the same command tree from both, byte for byte, on 1.21.1 and on 26.3 (there except the
  order of vanilla's gamerules, which changes with every start). `tnt-rollback.txt`, `growth-and-physics.txt`,
  `kill-rollback-basic.txt` and `world-filter.txt` passed on 26.4 and 26.4.1 (two each). On 26.4 build 71 with
  LuckPerms 5.5.95 and on 26.4.1 build 81 (both alpha builds) the client saw no command without op and the whole
  tree with op, and got replies and suggestions, also after `/minecraft:reload`. An old LuckPerms makes Paper 26.4
  fail to send any plugin's command tree (`Unsupported predicate ...`, `Invalid argument type: string()`).
- Two command managers, chosen once at startup (2026-12-31, owner's call): `command.registry.CommandManagers` is
  `EngineCommandManagers` (newerApi, plugin-engine 1.11.0's `PaperCommandManager`) from Paper 1.21.8 on and
  `OlderCommandManagers` (`BrigadierCommandManager`) before. The engine's constructor maps parsers to
  `ArgumentTypes.blockInWorldPredicate()`, which paper-api has from 1.21.8 on; used on 1.21.1 and 1.21.4 it threw
  `NoSuchMethodError` and left them without any Hawkeye command. `HawkeyeCommandRegistry` registers the same commands
  with either, so a command must not use one of the engine's Bukkit parsers: the older manager has none.
  Verified 2026-12-31 against the jar before the change: a protocol client got the same Hawkeye command tree,
  suggestions and replies on 1.21.1, 1.21.8 and 26.1.2, without op, with op and after `/minecraft:reload`; the same
  console commands passed on 1.21.4, 26.3, 26.4.1 and Folia 26.3 build 31.
- Paper rethrows what a handler of its commands event throws, which stops the server. `OlderCommandManagers` catches
  it (Hawkeye then records without commands); the engine's manager registers its own handler and has no such guard.
- A raw protocol client for a version no library knows yet: packet ids come from
  `java -DbundlerMainClass=net.minecraft.data.Main -jar cache/mojang_<version>.jar --reports`
  (`reports/packets.json`). Test servers need `white-list=false` (26.x turns the whitelist on by default) and
  `network-compression-threshold=-1` (26.4 changed when compression starts during login).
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
  `ServerThreads.runFor` and re-checks `hawkeye.lookup`. The pager re-checks `hawkeye.network` for a lookup with `s:`. A dialog that cannot be shown falls back to the chat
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
  real log4j (root `warn`, a `Null` appender), so a plugin load in a test that logs a problem writes its error or
  crash file in MockBukkit's temporary data folder. `core.diagnostic.ConsoleLines` (tests) records what the console
  would print. The tests have no JUL-to-log4j bridge (no `log4j-jul`), so a MockBukkit plugin's `getLogger()` line
  goes to JUL's console handler (stderr) and never reaches the filter; a test stands in for Paper's bridge by
  logging to log4j under the plugin's name.

- Review and webhook (verified 2026-11-25): a file counts as reviewed once it is in `errors/reviewed/` or
  `crash/reviewed/` (`core.diagnostic.ReportFiles`). The move runs on the error log's writer thread, between two
  writes, and repoints the problems whose file moved: their repeats are appended to the reviewed file. Before that,
  a real server showed the gap: a database retry repeated two seconds after `/he errors reviewed` and recreated the
  waiting file with only a repeat line (`0 problem(s)`). Reviews and reports share one queue whose bound only reports
  heed (`ErrorLog.offer`): a side queue for the reviews that found it full let a problem that was logged later go ahead
  of them, as soon as the writer had taken one job, and it was moved unseen (until 2026-12-30). A file deleted by hand
  gets its header again on the next write. The webhook is read from `config.yml` in `onLoad` through
  `HawkeyeConfigProvider.readConfig` (the same ConfigLib mapping, no second parser), so a context that fails to start
  still reaches it; `core.service.diagnostic.ErrorReportService` then hands the error log the reloadable configuration.
  `Diagnostics` is registered in the context from `HawkeyePlugin.loadInitialComponents`, as Moss registers the plugin.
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
