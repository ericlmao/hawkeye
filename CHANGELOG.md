# Changelog

All notable changes to this project are documented in this file. The format is based on
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Versions are year.quarter (`26.4`, `26.4.1` for a
second release in a quarter); a pre-release adds `-rc.1`.

## [Unreleased]

### Added

- A disk space monitor for the home database: this machine's disk for SQLite, the database host's for MySQL, MariaDB and
  PostgreSQL. Players with the new permission `hawkeye.disk` (operators by default) are told in chat and on join when the
  disk is 90 percent full, and earlier when it will be full within 72 hours at the rate it fills up. A Discord webhook can
  get the same messages, from one server per database. `/hawkeye status` shows how full the disk is and where it is heading.
  New `config.yml` section `disk-monitor` (part of the global settings) and key `storage.disk-query`, for databases that do
  not tell how full their disk is: MySQL never does, MariaDB needs its `DISKS` plugin and PostgreSQL the `system_stats`
  extension, unless they run on the same machine. New `messages.yml` section `disk` and keys `status.status-disk`,
  `status.status-disk-unknown` and `settings.section-tooltips.disk-monitor`. New file `plugins/Hawkeye/disk-history.txt`.
- Automatic updates, off by default. With the new `config.yml` key `auto-update: true`, Hawkeye compares the newest build
  with the running one at startup and every 30 minutes, and puts a newer jar into `plugins/update`, which the server
  installs at its next restart. The new key `auto-update-type` picks `release` (the latest GitHub release, no
  pre-releases) or `dev` (the latest build of `main` on Jenkins that passed its tests), in any case. The same or an older
  build is never downloaded. Jenkins builds and GitHub releases now come with a `hawkeye-update.json` that describes the
  jar; releases up to 26.4 have none.
- Events survive a database outage on disk. While the database takes no writes (it is down, locked, full or does not
  answer), events go to files in `plugins/Hawkeye/spool/` about once a second and are written to the database by
  themselves once it works again, together with new ones and none of them twice. They stayed in memory before: a crash
  during the outage lost all of them, and so did a queue of 1,000,000. This holds for every engine, and from the start
  of the server when the database was never reached. A crash still loses what is not on disk yet: the last two or three
  seconds, up to 15 seconds while an outage begins and the first write has not failed yet, and moves of hoppers that are
  still being added up. The new `config.yml` key `writer.max-spool-megabytes` (10240, 0 keeps events in memory only)
  limits the folder, and the last 512 MB of the disk stay free; beyond that events wait in memory as before.
  `/hawkeye status` says how many events are on disk: new placeholder `<on-disk>` in `status.status-not-saving` and new
  `messages.yml` key `status.status-on-disk`. Spool files keep their format.
- The writer no longer hangs with a database that does not answer. It goes on after 15 seconds, and stops waiting for an
  answer of MySQL, MariaDB or PostgreSQL after 60 seconds, so a connection the network lost is replaced. It waited for as
  long as the operating system kept the connection before. That still holds for a batch that is only partly sent when the
  network goes; new events are kept on disk meanwhile.
- A wiki at <https://ericlmao.github.io/hawkeye/>: installing, a staff guide, the reference of every command,
  parameter, action and setting, setting up a database server, running networks, and the API, with screenshots and
  clips taken in game. Its source is `wiki/`; `.github/workflows/wiki.yml` checks it on pull requests and publishes it
  from `main`. <https://ericlmao.github.io/hawkeye/updates/> has an update for every release, and programs can read
  them at <https://ericlmao.github.io/hawkeye/api/updates.json>.
- Global settings: with the new `config.yml` option `global-settings.enabled` (off by default) and a MySQL,
  MariaDB or PostgreSQL storage, the `logging`, `lookup`, `rollback`, `purge`, `archive`, `error-reports`,
  `experimental` and `dev-mode` sections and all of `commands.yml` come from the new database table
  `<prefix>setting` instead of the files, so every server on the database shares them. The first server fills the
  table from its files; every server reads it every `global-settings.poll-seconds` (5) and applies a change as
  `/hawkeye reload` would (command aliases after a restart), and starts from the last values read
  (`plugins/Hawkeye/global-settings-cache.yml`). The new `/hawkeye settings` (permission `hawkeye.settings`,
  operators by default) edits them in a dialog (Paper 1.21.7 or newer): checkboxes, sliders for the numbers
  with a fixed range, one box per list entry and per subcommand (also one with no aliases yet). It
  refuses a value the file would refuse. New `messages.yml` section `settings` and `general.help` line.
- Breaking for networks: schema version 10 adds the `setting` table, even with global settings off. Every server
  sharing a database must run this build or a newer one; an older build refuses the database when it starts (it
  logs an error and writes nothing). Update all servers of a database together.
- WorldEdit and FastAsyncWorldEdit edits are recorded, block by block, under the player who made them (`#worldedit`
  for the console and other plugins), so lookups find them and rollbacks reverse them: `//set`, `//replace`, `//paste`,
  brushes, `//undo` and `//redo`, with the items, block data and sign text of what they replace and place. New switch
  `logging.worldedit` (on). Needs WorldEdit 7.3 or FastAsyncWorldEdit 2.11.2 or newer. A large FastAsyncWorldEdit edit
  slows down to the speed of the database instead of overflowing the write queue, and takes no room in it from what
  players do. Only edits that change blocks wait, and only for edited blocks: not `//copy`, and not because hoppers fill
  the queue. Before FastAsyncWorldEdit 2.12.3, or with its `queue.parallel-threads` at 1, a `//copy` waits for edited
  blocks too. What a mask, region or limit refuses is not recorded. Entities and biomes are not recorded.
- `/hawkeye import coreprotect` brings over what CoreProtect kept of the blocks that hold more than a state: the mob
  of a spawner, the owner and skin of a head, the patterns and name of a banner, what was in a shulker box that was
  broken or placed, and the command of a command block. Lookups show it and rollbacks put it back. CoreProtect
  stores no slots for a shulker box, so its items come back from the first slot on; before CoreProtect 23 it kept only
  the owner of a head, so a player's head from then shows the player's current skin and a head with a custom skin comes
  back without it. The final log line counts blocks
  whose data could not be read. History that was imported before keeps its plain blocks: a repeated import only adds
  new rows.
- Search chat and commands with `text:` (aliases `content:`, `message:`, `msg:`): a case-insensitive "contains",
  quoted phrases, several values for any of them, or `text:/regex/` (case-insensitive RE2 syntax, at most 256
  characters, always linear time: no lookaround or backreferences). It reads only `chat` and `command` actions;
  `logging.redacted-commands` stay without arguments. Hawkeye's plugin loader now also downloads
  `com.google.re2j:re2j` 1.9.
- Item filters next to `name:` and `lore:`, all held by the same item (also inside shulker boxes, bundles and
  inventory snapshots): `ench:` (`ench:sharpness`, `=5`, `>=4`, `<=2`, an enchanted book's stored enchantments
  included), `data:` (a key or value inside `minecraft:custom_data`) and `custom:yes`/`custom:no` (a name, lore,
  enchantment or custom data, or none of them).
- `ct:` (`container:`) narrows container transactions to the container block they happened at:
  `i:diamond a:-container ct:chest` finds diamonds taken out of chests. New container transactions store the
  block's type in the existing `secondary` column; earlier, imported and entity-container history has none.
- Areas: `at:x,y,z` (one block), `r:10@x,y,z` (a radius around coordinates), `box:x1,y1,z1,x2,y2,z2`,
  `cr:N` (whole chunks, full height) and `#worldedit`/`#we` (a cuboid WorldEdit or FastAsyncWorldEdit selection,
  optional). Coordinates use the sender's world or the one world of `w:`; the console needs `w:`. All keep to
  `lookup.max-radius`.
- `a:!<action>` leaves actions out (`a:!chat,!command`), and `#oldest` (`#asc`) lists a lookup oldest first with
  the same stable paging, across shards too.
- The lookup dialog's filter form has an "Other parameters" field (`lookup-dialog.more`) so these parameters,
  `#oldest` and `#worldedit` survive a resubmit.
- New `messages.yml` keys `query.invalid-pattern`, `invalid-enchantment`, `invalid-custom`, `invalid-coordinates`,
  `invalid-chunk-radius`, `conflicting-parameters`, `coordinates-need-world`, `worldedit-missing`, `no-selection`,
  `selection-not-cuboid` and `no-actions-left`.
- Network jobs with the new item, text or container filters use query version 4, so a server built before them
  refuses the job instead of rolling back more. Purges refuse these new parameters.

- Route coordinate clicks through a player's cross-server command with `lookup.teleport-command`. Supports
  `{world}`, `{x}`, `{y}`, `{z}` and `{server}`. Blank keeps the existing click templates.
- Optional `network.zones` assigns world rectangles to servers. Lookups use the owner for CoreProtect history
  already imported and new rows. Named searches, rollbacks and restores respect zone boundaries. Zoned jobs
  require matching maps and a build that understands job query version 3. See [deployment](docs/multi-instance.md).
- Give an item back from a lookup: a result line that moved an item (a drop, pickup, craft, throw, break, trade or
  container transaction) ends its item with a `[give]` button for players with the new `hawkeye.give` permission
  (operators by default). Clicking it runs the new `/hawkeye give <event> [server]`, which gives the player that
  stack again with its name, enchantments and every other component; at most a full inventory, and what does
  not fit drops at their feet. The button names the server that recorded the event; an event of another server
  of the network (one outside this server's world scope) also needs `hawkeye.network`, imported history does
  not. Each give is logged to the console. New `messages.yml`
  keys `lookup.item-give` (the button; empty for none), `general.gave`, `general.give-no-item` and
  `general.give-unreadable`.
- Error and crash files: each of Hawkeye's warnings and errors is shown once in the console, as one line without
  its stack trace that names its file; the stack trace and every repeat are written to
  `plugins/Hawkeye/errors/Error-<year>-<month>-<day>-<hour>-<minute>.txt`. A failure to load or enable (the
  Spring context, a bean, a listener) and a Hawkeye thread that stops are written to
  `plugins/Hawkeye/crash/Crash-<...>.txt` instead, and a plugin that cannot start disables itself instead of
  throwing. Every file starts with the Minecraft version, the server type (Paper, Folia, Purpur, Leaf, Gale,
  Pufferfish or Spigot, told apart by their classes), the server's name and version, Java, the operating system,
  Hawkeye's version and the plugin list. Problems first logged in the same minute share a file; a repeat goes
  into the file of its first time, one line each for the first 100, then one line a minute that counts them.
- Error and crash review: players with the new `hawkeye.errors` permission (operators by default) are told on
  join how many files wait to be reviewed (`error-reports.join-notice`); `/hawkeye errors` lists them with the
  first problem of each and `/hawkeye errors reviewed` moves them to `errors/reviewed/` and `crash/reviewed/`
  (later repeats of a reviewed problem go to its reviewed file). New `messages.yml` section `errors`.
- Discord webhook for errors and crashes: `error-reports.webhook-url` (empty by default; `${NAME}` reads an
  environment variable) gets the first time of every problem with its file attached, `webhook-errors` and
  `webhook-crashes` choose what is sent. Repeats are never sent, mentions are off, the URL is never logged, and
  the webhook is read before Hawkeye starts so a failed start is posted too.
- Lookup dialog (experimental): with `experimental.dialog-lookup: true` (off by default; applied on
  `/hawkeye reload`), players get `/hawkeye lookup` and `/hawkeye near` as a dialog instead of chat lines. It
  shows the same result lines (hovers, click a location to teleport, click a book to read it) with Previous and
  Next buttons, and a Filters form with one field per parameter (`u:`, `t:`, `r:`, `a:`, `i:`, `e:`, `s:` with
  `hawkeye.network`, `#count`) that searches again; a count, an empty result or a refused parameter is shown
  above the form. New `messages.yml` section `lookup-dialog`. Needs Paper 1.21.7 or newer and a 1.21.6 or newer
  client; older servers, the console, the inspector and `/hawkeye page` keep the chat output.
- Dev mode: a new `config.yml` section `dev-mode` with `enabled` (off by default; applied on `/hawkeye reload`)
  for developing Hawkeye itself, never for a real server. While it is on, `/hawkeye dev generate <count> [days]`
  writes that many generated fake events (fake players, places, inventories and every action) over the last
  `days` days (30 by default) straight into the archive, each run under its own server entry
  `<server.name>-dev`, `-dev-2`, ..., with a progress line every 10 seconds; `/hawkeye dev status` shows it and
  `/hawkeye dev cancel` stops it after the current batch, as turning dev mode off does. New permission
  `hawkeye.dev` (operators by default, part of `hawkeye.*`) and `messages.yml` section `dev`. The console says
  once at INFO whenever dev mode is turned on, and `/hawkeye help` then ends with the dev commands
  (`messages.yml: dev.help`) for senders with `hawkeye.dev`.
- Lookup lines name the player or named entity an entity event was about: "killed august4496" instead of
  "killed player", "leashed Rex" for a named wolf. The hover keeps the type (`minecraft:player`) and adds the
  UUID (shift-click the name to insert it) and the maximum health when known. Kills of players and entity
  events on a player or on a named entity without a snapshot now store the name, UUID and maximum health (a new
  payload, tag 9); a killed mob's snapshot already holds its custom name and attributes, so kills logged before
  this release with `rollback.restore-entities` on show them too. Player kills logged before this release get
  their victim from the death snapshot (`logging.death-snapshots`, on by default) at the same block within a
  second: after the upgrade (schema version 7, new table `data_migration`) the server holding the archive lease
  writes it into the stored kills in the background, 20 seconds a minute after archiving, the hot table first,
  then each archive segment with such a kill encoded again (back the database up before upgrading a large one);
  it resumes after a restart and the console says when it has finished. Lookups name the kills it could not pair
  from the snapshot meanwhile. Imported CoreProtect player kills keep the victim. New `messages.yml`
  keys: `lookup.named-entity`, `entity-uuid`, `entity-max-health`.
- Item searches: the new parameters `name:` and `lore:` find events whose item has a name, or a lore line, that
  contains a text (`/he lookup name:excalibur`, `lore:"crafted by alex"`): any part of it, any case, ignoring
  colours, gradients and `§` codes. They look at the item of item and container events, a broken container's
  contents, player inventory snapshots, virtual container items and the items inside shulker boxes, bundles and
  crossbows; `name:a,b` finds either, quotes keep spaces and commas, and with both one item must match both. They
  work in lookups, `#count`, rollbacks, restores and network jobs (a job with an item search is refused by a
  server too old to apply it, instead of running without it), not in purges. The archive gets a new index part
  for them (schema version 8, new table `text_segment`): per three-letter piece of the names and lore in the
  archive, the segments (and, where a piece is rare, the units of 16,384 events) that hold it, so a search for a
  rare name reads only those. After the upgrade the server holding the archive lease indexes older segments in
  the background, after the place index, a few segments a minute; searches are complete meanwhile, only slower.
  Searches of fewer than three letters are not indexed. The lookup dialog's Filters form has two new fields (new
  `messages.yml` keys `lookup-dialog.item-name`, `lookup-dialog.lore`), and the default help and unknown
  parameter messages list `name:` and `lore:`. API: `LookupQuery` has a new last component `items`
  (`ItemSearch`); its previous constructor remains, and `HawkeyeApi#parse` reads `name:` and `lore:`.
- World filter `w:` (also `world:`, `worlds:`): `w:world_nether,world_the_end` keeps lookups, `#count`, rollbacks,
  restores and purges to those worlds, combined with every other parameter. Alone it searches those whole worlds
  (no default radius, no `/hawkeye confirm`); `r:10` or `r:#<world>` outside every listed world is refused (new
  `messages.yml` key `query.area-outside-worlds`), and a world this server lacks is refused as with `r:#`. `w:`
  tab-completes this server's worlds, and the lookup dialog's Filters form has a Worlds field (new key
  `lookup-dialog.worlds`). The default help and unknown parameter messages list `w:`. A network job over several
  worlds is stored as `area=worlds:...`, which a server built before it refuses instead of misreading. API: `Area`
  has a new variant `Area.Worlds` (two or more worlds), so an exhaustive `switch` over `Area` needs a new case;
  `HawkeyeApi#parse` reads `w:`.

### Changed

- The console warns when the write queue is full and new events are not logged, and tells how many there were once it
  is over. Only the `Dropped` line of `/hawkeye status` showed it before, for example after a WorldEdit edit larger than
  `writer.queue-capacity`.
- plugin-engine 1.11.0. On Paper 1.21.8 and later the commands run on its command manager, on older servers on
  Hawkeye's own; the commands, aliases and permissions are the same. At server start the plugin downloads Cloud 2.1.0
  and no longer `cloud-paper` and `cloud-bukkit`.
- Security updates of the libraries the plugin downloads at server start: PostgreSQL JDBC 42.7.15 and zstd-jni 1.6.0-3
  (both fix published vulnerabilities), and sqlite-jdbc 3.55.0.0. With PostgreSQL and no `sslmode` set, an `ssl`
  value in `storage.parameters` other than `true` or `false` (such as `require` or `1`) now stops the connection with
  "Invalid ssl value"; before, it was accepted without enforcing TLS. Set `sslmode` instead (`sslmode: require`).
- Minecraft 26.4 and 26.4.1 are supported on Paper, from the same jar, and Modrinth uploads list them. Folia has no
  26.4 build yet.
- Writing keeps up with far busier hoppers. While the writer is behind, one or two more threads serialize items ahead
  of it, an item is no longer compressed and unpacked again on its way, up to 4,096 items are remembered instead of 16,
  and SQLite gets a larger page cache (16 MiB per connection), fewer checkpoints and transactions of up to 10,000
  events (`writer.batch-size` still says when a batch is due). Stored data is unchanged. Events written per second on a
  six-core test server with more hopper moves than it could write: about 13,000 before and 58,000 now with 200
  different bundles, 12,000 and 64,000 with 3,000, and 12,500 and 25,000 when every bundle is a new one.
- **Behaviour change:** what hoppers and droppers move is added up. With `logging.hoppers` on, equal transfers between
  the same two containers within a minute are one withdrawal and one deposit with the total amount, at most what one
  slot holds of the item, instead of two events for every item. A hopper that never stops made 300 events a minute and
  now makes about 5. The containers of one hopper line are written together, with the time of the last move among them,
  and the moves before and after a break or a player's transaction stay apart. A rollback limited to a time therefore
  takes a whole line back to one moment, up to a minute off at either end of the time range. A container that lacks one
  item of a sum, or the room for one, keeps the whole sum, which the reply counts, while the other containers of the
  line are set back. A lookup or rollback on the same server sees every move made before it; another server sees a move
  up to a minute later. A crash loses the moves still being added up. The new `config.yml` key
  `logging.hopper-merge-seconds` (60, 0 to 60) applies to existing servers too; 0 records every move as before.
- The database host and port can come from environment variables: `storage.host` (and each shard's) is
  `'${HAWKEYE_DB_HOST}'` by default, and `host` and `port` accept `${NAME}` like the credentials
  (`port: '${HAWKEYE_DB_PORT}'`). The host may carry the port (`db.myserver.com:3306`, `[::1]:5432`); a port in the
  host and a different one in `port` is an error. A new `config.yml` with MYSQL, MARIADB or POSTGRESQL needs
  `HAWKEYE_DB_HOST` set or a host written in; an existing file keeps the host it has.
- A large lookup or inspection now counts its events exactly behind the first page: page 1 still answers at
  once with a lower bound (`page 1 of 12+`), and the pages after it name the real count (`page 2 of 31`, `Page 2
  of 31 (245 events)`). New `config.yml` key `lookup.background-counts` (2): how many query threads such counts may
  hold at once (one per database a count reads), 0 to 3, 0 turning them off. A new lookup cancels the sender's
  previous count. A page that shows a `+` says what it means in a gray line under it: new `messages.yml` keys
  `lookup.counting-note` (an exact count is on its way) and `lookup.at-least-note` (none runs; the last page gives
  the total), empty for none. The dialog's results screen shows the same line; a page whose shard is missing shows
  the shard warning instead.
- A lookup or inspection with more than one page says so: the header names the page (`----- Hawkeye results (page 2
  of 5) -----`) and the footer reads `Page 2 of 5 (40 events) [< Prev] [Next page >] or /hawkeye page 3`, with
  hovers on both buttons (the first page has no `[< Prev]`, the last no `[Next page >]`). New `messages.yml` keys
  `lookup.header-paging` and `lookup.footer-more`, and the placeholder `<paging>` in `lookup.header` and
  `inspect.header`. A `messages.yml` that still holds the old
  default of `lookup.header`, `lookup.footer`, `lookup.previous`, `lookup.next` or `inspect.header` gets the new
  one when it is read; an edited value is kept.
- Items cost the server thread far less: a hopper, hopper minecart or dropper transfer, a container click, a drop
  or pickup, a virtual container move, a broken container's contents and an inventory snapshot now copy their items
  and serialize the NBT on the writer thread (once for both ends of a transfer, and once for the same item
  again while it is remembered), instead of in the event handler. A recorded hopper move of a named, enchanted sword on Paper 1.21.1 went
  from about 36 to about 0.8 microseconds of server-thread time, a full shulker box from about 129 to about 0.7,
  and a burned chest of 27 such swords from about 960 to about 19. Hopper
  transfers also no longer make Paper build a block state for each end. A container slot that cannot be
  serialized is now left out instead of dropping the container's whole contents. Stored data is unchanged.
- Rollbacks and restores no longer need an area. Without `r:`, a list that names players or sources (`u:`)
  covers every world of this server, where it used to cover only `rollback.default-radius` around the player,
  and the console is no longer refused. A player who gives neither `r:` nor `u:` still gets
  `rollback.default-radius` around them and is now told so (new `messages.yml` key
  `rollback.default-radius-used`); `rollback.default-radius` may be `0`, which means every world. `r:all` is
  a new spelling of `r:#global`, which keeps working, and tab completion offers it.
- New command `/hawkeye confirm` (`hawkeye.rollback`): a rollback or restore with neither `r:` nor `u:` that
  would cover every world (from the console or a command block, with `s:`, or with
  `rollback.default-radius: 0`) asks first and only runs when confirmed within the new
  `rollback.confirm-seconds` (60). The sender's next rollback or restore drops the question; `r:all`,
  `r:#global`, `r:#<world>` and `#preview` are not asked. New `messages.yml` keys `rollback.confirm-required`
  and `rollback.nothing-to-confirm`.
- **Breaking:** `/hawkeye rollback u:<player> t:<age>` now reaches beyond the default radius, the `messages.yml`
  key `rollback.area-required` is gone, and the default radius messages name `r:all`.
- Less work on the server thread while recording: a break remembers its cause once instead of for 30 blocks
  around it, a player's break rereads only thin neighbours (rails, redstone, torches) a tick later instead of
  every solid one, breaking a block that can hold nothing no longer reads its block state, a recorded hopper
  move serializes its item once, a hopper move no longer scans every open container, item and entity NBT is
  inflated and parsed without stream wrappers, and a rollback parses each distinct block state once. What is
  recorded and stored is unchanged.
- SQLite pools now get `storage.pool-size` connections up to 8 (6 by default) instead of at most 4. With 4, two
  players opening a lookup (page and count side by side) took every connection and the event writer waited for one
  for seconds; measured with four counts running, its longest wait fell from about 4 s to 0.25 s.
- `/hawkeye status` shows a stalled archive: on SQLite the database file's size and how much of it is free pages,
  the age of the oldest event still waiting to be archived and when this server's last archiving run succeeded,
  and, when runs fail, how many failed in a row with the last error. New `messages.yml` keys under `status`
  (`status-database`, `status-archiving`, `status-nothing-waiting`, `status-ago`, `status-never`,
  `status-archiving-failed`), sent after the existing `status` lines so customized lists keep working.

- The console and `logs/latest.log` no longer hold Hawkeye's stack traces or repeated warnings (a database or
  Redis that is down, HikariCP's warnings about Hawkeye's pools, a failing listener): they are in
  `plugins/Hawkeye/errors` and `crash`. `scripts/smoke/run.py` also fails on an ERROR of Hawkeye's class loggers,
  not only of the `Hawkeye` logger.

- Faster archive reads and writes: a page of a lookup builds only the archived events that
  can be on it instead of every match of each segment it reads (an oldest-first page of 1,000 over a busy history
  went from 414 to 44 ms in the benchmark), planning a rollback reads each archive segment once instead of once
  per 5,000 events (a 112,000-event rollback planned in 1.1 s instead of 3.0 s), and encoding a segment of
  262,144 events takes about a third less time.

- Smaller archive: zstd frames no longer repeat their length inside the frame, rolled-back flags of archived
  events are stored as runs where that is smaller (a rolled-back crater of 50,000 rows takes a few bytes instead
  of 50,000), and chat, command and sign text is no longer deflated row by row (the archive compresses it better
  together with the other rows). Rows written by earlier builds read as before.
- Archive format 3 for new segments: a busy block's repeated rows store their place once, rows that repeat
  what happened (the same hopper moving the same item) store it once per unit, and timestamps and segment
  headers are stored more compactly. Segments written by earlier
  builds (format 2) are read as they are and never converted; a purge that rewrites one writes format 3.
- Breaking for networks: schema version 9 (no table changes) marks data that builds before it cannot read
  (archive format 3 segments, rolled-back flags stored as runs). Every
  server sharing a database must run this build or a newer one; an older build refuses the database when it
  starts (it logs an error and writes nothing), and one still running reads the newer archive data with errors
  until it is updated. Update all servers of a database together.
- `/hawkeye reload` no longer reads and writes `config.yml`, `messages.yml` and `commands.yml` on the thread that runs the
  game: that took about 10 ms, and as long as the disk did when it was slow. The reply still comes once the new values are
  active or the reload failed, so scripts have to wait for it before the next command that needs them. Several reloads run
  one after the other. **RCON scripts:** RCON cannot be answered later, so it gets the new `messages.yml` line
  `general.reload-started` instead of the outcome. Wait for the outcome in the server log: `Reload requested by Rcon
  done`, or `Reload requested by Rcon failed:` and why.

### Fixed

- A rollback, restore or undo that begins just after the last events were stored notices that the database takes no
  writes any more, for example because its disk is full. Hawkeye relied on the write before it, so the rollback could
  change the world although nothing of it could be stored.
- A rollback no longer gives items back twice after the same events were written to the database twice. That happened when
  a file in `plugins/Hawkeye/spool/` could not be deleted, or an answer of the database got lost, and the events were
  archived before they were sent again: they came back as events that nobody had rolled back. Hawkeye looks for them in
  the archive now. Events that are stored twice already are marked together by the next rollback, restore or undo.
- A network rollback and a restore that the same player sends right after it reach the other server in that order. When
  the list of servers took long to read for the first one, the second could be stored, and applied, before it.
- Stopping a server no longer makes the network rollbacks and restores fail that it has not begun. They were started
  during the stop, also while it still wrote the last events, and ended at once; now they stay pending and run when the
  server is back.
- On PostgreSQL, events that are sent again while the archive is locked by another client no longer use up the server's
  connections. Every attempt left one behind that waited until the lock was gone.
- On a PostgreSQL server, database or role whose default isolation is `repeatable read`, events could still be stored
  twice when they were sent again while they were being archived, and a purge could forget which events a rollback had
  just undone. Purges that met each other ended with an error, and so did the first connection of servers that started
  together on a new database. Storing, archiving, purging and marking events, network jobs and the first connection no
  longer depend on that setting.
- On such a server a purge or archive lease that another server gave back at the wrong moment went to a server that did
  not know it: nobody could purge or archive until the lease expired, about twelve hours later for a purge.
- MariaDB 11.6.2 and later refuses a change when another server changed the same row a moment before (error 1020,
  "Record has changed since last read"). When that met a rollback, restore or undo, Hawkeye logged a warning and stored
  its marks some seconds later, and a server that was just stopping lost them, so the same rollback could be applied a
  second time. Hawkeye begins such a write again at once now, up to twice.
- A rollback, restore or undo over an area with more than `rollback.max-events` recent events is refused sooner. Hawkeye
  went on asking the database about every other chunk of the area after it knew that there are too many.
- A rollback and a restore of other servers that the same player sends one right after the other are both applied, in
  that order. The second failed with "another job from this issuer is running" when both reached the server together. It
  begins as soon as the first is over, and jobs of other players do not wait for either.
- A rollback with very many changes for a world that is not loaded any more no longer holds the server up while it
  counts them.
- A purge on PostgreSQL no longer reads the whole table of recent events for each batch. With 500,000 of them a batch
  takes about 40 instead of 90 to 110 ms.
- The cache of archive headers keeps to its 16 MiB also when the archive has segments of nothing but sessions, chat and
  commands, which counted for next to nothing.
- A file without events in `plugins/Hawkeye/spool/` no longer keeps the writer busy and every rollback, restore and undo
  waiting.
- A player who lost the permission `hawkeye.network` can no longer confirm a rollback or restore of other servers they
  typed before, nor turn the pages of such a lookup, in chat or in a dialog. They are told so.
- `rollback.max-events` also holds when events are added while a rollback is being prepared, for example by an import.
  It was only compared with a count made before, and the rollback changed more than allowed. It also holds for a preview
  when it is applied, with the value it has then, and memory no longer grows with everything that was added. An undo is
  still free of it.
- A rollback no longer answers that there is nothing to do when a purge replaces the only part of the archive with
  matching events at that moment.
- A slow database gets a large spool file once. When it took longer than 15 seconds for a part of the file, Hawkeye sent
  that part again and again, and `/hawkeye status` counted its events each time. The same held for new events
  while `writer.max-spool-megabytes` is 0 or the disk takes no files.
- Events with large contents need less memory while the database is out of reach: a file takes 1 MiB of them at once, not
  2,000 events of any size.
- A database that stops answering no longer keeps the server from stopping. Hawkeye waited without a limit for the last
  marks of a running rollback and for giving back its purge and archive leases. It waits up to 30 seconds for the marks
  now and logs an error for a rollback whose marks were not stored, and 3 seconds for each lease, which expires by itself
  otherwise. While the server runs, the heartbeat, network jobs, leases and global settings go on after a minute without
  an answer, and while they wait they no longer delay marking what a rollback did or ending previews that ran out.
- A stopping server no longer waits for a compaction of the SQLite database before it marks what a running rollback did.
- A network rollback or restore whose start or result the database took without answering is neither forgotten nor run
  twice. The server finds out whether it had started the job, and writes the result again until the database has it;
  the sender is told then. Before, such a job stayed "running" until the next restart, or its result was lost. Jobs
  after it wait, so a restore is not applied before the rollback it follows. A job that a server was applying when it
  stopped is reported as failed also when the clock was set back since.
- A server that stops while it is taking its purge or archive lease no longer starts to purge then, and gives the lease
  back when it gets it after all.
- Stopping the server right after a FastAsyncWorldEdit edit of millions of blocks no longer loses most of its log, nor
  what players did meanwhile. What the database could not take in time was turned into one huge list before the first
  file was written, which took more memory and time than a stopping server has: with
  `writer.shutdown-timeout-seconds: 1`, 4.0 of 4.2 million blocks were lost on a test server. With the default of 15
  seconds nothing was lost there, but only because the server ran on for four seconds after it had given up waiting for
  Hawkeye. The rest is written to `plugins/Hawkeye/spool/` a file at a time now, and sooner when much waits. When the
  time is too short all the same, blocks of the edit are left out before anything players did, and the console says how
  many. The server still waits for five seconds after the timeout at most. When the folder cannot be written (a full
  disk), the database gets the events until the timeout, and the console says how many are lost after that.
- A large rollback or restore holds the server up less. It spends about 20 ms of a tick at most, also when
  `rollback.blocks-per-tick` allows more blocks than fit into that, and chunks that are not loaded are read in the
  background before they are changed, no longer by the thread that runs the server.
- A rollback of a place where thousands of containers with items in them were broken is planned in milliseconds. The
  time used to grow with the square of their number (6 seconds for 5,000). A container with very many item changes that
  no longer fit into it takes about half as long to put right.
- An item or text search that many recent events match reads the contents of a few dozen of them for its first page
  instead of 1,000. With large contents (inventories) a page takes about an eighth of the time and memory.
- Turning a page and then opening another lookup no longer shows the page of the earlier one over the newer results,
  where the buttons turned the pages of the wrong lookup. Page buttons of an older dialog no longer show the pages of a
  newer lookup under the filters of the older one.
- A rollback that is planned while old events are purged no longer leaves out events the purge keeps.
- A count of an item or text search ends while events are stored as fast as it reads them.
- Tab completion of a very long parameter list no longer holds the server thread. The work grew with the square of the
  length.
- A count that runs while recent events are archived no longer counts those events twice.
- An item or text search over an area with many recent events is several times faster when little or nothing matches, and
  so is its count. It read and sorted the whole area again for every 1,000 events: a count over 40,000 of them took more
  than 3 seconds on SQLite and takes less than half a second. It also no longer holds hundreds of megabytes in memory
  when the area is full of large inventories: a statement returns at most 16 MB of contents.
- An item or text search over events not archived yet stops soon after `lookup.timeout-seconds`. It used to read every
  one of them after its answer had been given up, with one of the four query threads and a database connection.
- `network.bus: REDIS` works on Paper 1.21.1 to 1.21.10. It never connected there: Hawkeye's Redis client needed a newer
  Netty than those servers have (`NoClassDefFoundError: io/netty/channel/epoll/EpollIoHandler`), so network jobs waited
  for the next poll. The plugin loader now downloads Lettuce 6.9.0 in place of 7.9.0, which runs with the Netty of every
  supported version. A Redis client that does not fit the server is reported once, with a stack trace, and not tried
  again every 30 seconds.
- A listener for network messages that is added while Redis is connecting hears them. It could miss them until a
  restart.
- A server that stops no longer waits without a limit for its Redis connection to close, for example while the system
  still looks up the host name of Redis. It waits 4 seconds at most.
- A Redis connection that fails while the server stops can no longer show the password of `network.redis-uri` in a debug
  log.
- Host names of Redis servers are looked up by Java, as those of databases are, and no longer by Netty's own DNS client.
- A burst of messages about network jobs on the Redis bus costs one read of the job table, not one for each message.
- A jump to a very deep page (`/hawkeye page 5000`) no longer copies the list of known page starts for every page it
  passes: for page 40,000 that took 3.5 seconds of processor time and is 20 ms now. The jump also ends early when the
  exact count shows the page does not exist, and when its sender has opened another lookup: only the newer one answers.
  A page number above 268 million could show the events of another page; it is out of range now.
- On MySQL, MariaDB and PostgreSQL, a purge of old events and a rollback of the same events no longer block each other
  until the database ends one of them with a deadlock error.
- Tab completion of a parameter list offers names with the typed text in the middle (`t:1h i:diamond` offers
  `t:1h i:deepslate_diamond_ore`), and a name that more than 50 others contain is no longer lost among them: `i:stone`
  offered nothing. Names that begin with the typed text come first. A position is completed as a whole: `at:12,6` offers
  `at:12,64,5` where you stand, and so do both corners of `box:` and the centre in `r:25@12,64,5`.
- A preview of many blocks no longer sends all of them in one tick. At most `rollback.blocks-per-tick` blocks go out per
  tick to each player (never more than 2,000), packed by chunk section, and the same holds when a preview is cancelled
  or expires. The limit is per player: previews of several players at once add up. Cancelling while blocks are still
  being sent takes back only those the player has seen, and no longer loads chunks to do so. Blocks that could not be
  sent, for example because another plugin failed on the packet, are tried up to three times.
- A preview that replaces another one shows completely. The real blocks of the earlier preview arrived after the new
  one and hid it wherever the two overlapped.
- Planning a rollback, restore or preview of a large area with many recent events is faster: 140,000 events within 250
  blocks are read from SQLite in half a second instead of five. Putting many events in order takes less time as well,
  archived ones included. Lookups by block, item or entity type no longer read the
  whole list of known types for each type, which showed on servers with many modded or data pack blocks.
- Archiving on MySQL, MariaDB and PostgreSQL no longer loads every waiting item and inventory into memory. A pass packs
  at most 48 MiB of them, but the database sent all that were among the next 262,144 events, which could be gigabytes.
  The check every minute whether there is enough to pack also takes less time, on every engine.
- Large items and inventories no longer stop archiving or saving on MariaDB and MySQL. A server does not take a
  statement above its `max_allowed_packet` (16 MiB by default on MariaDB, 64 MiB on MySQL) and ends the connection. When
  the next events to archive compressed to more than that, every run failed at the same place and the event table grew
  without end; a pass now packs fewer of them into one segment, and an import stores several. When 500 events in a row
  had more than that in items, they could not be saved at all; they are now sent about 1 MiB at a time, so that a server
  whose limit was set to 4 MiB takes them too. No server setting has to change. An event that is stored already but
  whose segment would be too large stays in the event table, with a warning that names it. A new event that is itself
  above the limit cannot be stored while the limit is that low: it waits in the spool folder, in a file with up to 2,000
  other events, and all others are stored.
- Archiving large items and inventories on MariaDB and MySQL takes about half the time when a full segment is just above
  what the server takes in a statement. Every pass built such a segment first, threw it away and built half of it.
- Saving events on MySQL and MariaDB takes less time again: a batch that one statement stores needs three fewer round
  trips to the server.
- A write that Hawkeye gave up on MySQL while another client held the table locked no longer keeps its connection on the
  server until the lock is gone. Such a wait now ends after 45 seconds, and a stricter `lock_wait_timeout` or
  `innodb_lock_wait_timeout` of the server still applies.
- `u:` and `e:` accept the names of Bedrock players with Floodgate prefixes like `*` and `+`. `u:*Alex` was refused with
  "needs a value", because only letters, digits, `_` and `.` were allowed. A `u:` value that cannot be a player name now
  gets its own message, the new `messages.yml` key `query.invalid-player`.
- With `logging.hoppers` on, a transfer counts only what fits in the destination, and a try that moves nothing is not
  recorded. The server fires the move event also for those tries, so a full hopper minecart under a chest recorded two
  events for every slot of the chest every tick, items that never moved. On one server, a chest of bundles above a full
  minecart wrote about 1,700 events a second of 43 KB each and filled 280 GB in 75 minutes.
- More events that the server raises for something that does not happen, or raises twice, are no longer recorded.
  Checked against every supported version, 1.21.1 to 26.4.1:
  - With `logging.hoppers` on, a hopper, dropper or crafter that pushes an item into a block that refuses it: a shulker
    box into a shulker box, anything but fuel into the side of a furnace, the wrong item into a brewing stand, a disabled
    crafter slot, a bookshelf, a jukebox or a composter. A hopper kept trying, and every try was recorded.
  - Water poured from a bucket in the nether, where it evaporates. Restoring it would have placed water there.
  - Lava flowing down onto water, recorded as lava that replaced the water. Only the stone it forms is recorded.
  - On 26.3 and later, a sulfur cube's bucket, which holds no water, recorded as water placed.
  - TNT lit by a burning arrow, recorded as two breaks, or as one when a plugin kept the TNT from being lit.
  - Farmland trampled on 1.21.1 to 1.21.3, and ice that cracks under an entity on 26.4 and later, recorded as two
    changes: one by the entity and one by `#nature`.
  - An inventory snapshot every second for a player whom a plugin teleports to the block they already stand in.
- Water flowing into a dry slab, stairs or another block that can hold water is recorded as the block becoming
  waterlogged. It was recorded as flowing water in place of the block. A campfire or candle that water gets into is
  recorded as put out, also for a bucket.
- What a furnace, brewing stand, crafter, dispenser or dropper uses up, makes or throws out while a player has it open is
  no longer recorded as that player's deposits and withdrawals. What they click, drag or pick in the recipe book still is.
- `/hawkeye rollback` and `/hawkeye restore` with `#count` (or `#sum`) no longer change the world. The flag was ignored
  and the rollback ran, also on other servers with `s:`. It is now refused with a message that names
  `/hawkeye lookup` (new `messages.yml` key `rollback.count-refused`).
- Right-clicking either half of a double chest with the inspector shows the transactions of both. They are stored at
  one half, so the other one answered "No history for this block."
- Rollbacks, restores, `/hawkeye apply`, `/hawkeye undo` and new previews do not run while events are not saved (the
  disk is full, the database is locked, or events an earlier shutdown wrote to `plugins/Hawkeye/spool/` are not stored
  yet or cannot be read). They read the database without those events before, so a rollback could give items back that
  someone had already returned. The sender gets the reason and how many events wait, nothing is changed, and the command
  works again as soon as the events are stored. A network rollback fails on that server with the same reason. New
  `messages.yml` key `rollback.unsaved`.
- `/hawkeye status` says "connected, but events are not being saved" with the database's error when writing fails,
  since when, and how many events wait. It said "connected" on a full disk and on a locked SQLite file, and gave no
  answer while a table was locked on MySQL or MariaDB; now it comes after six seconds at most. New
  `messages.yml` keys `status.state-not-saving` and `status.status-not-saving`.
- The CoreProtect import keeps the attribute modifiers of items that CoreProtect 22 stored. On Minecraft 1.21.3 and newer
  such an item lost all its data, on older versions its modifiers.
- A rollback no longer duplicates or loses items:
  - Stopping the server during a rollback or restore keeps the flags of what was already changed. They were stored
    only after the last chunk, so the same command then changed those places a second time.
  - `/hawkeye apply` skips previewed events that someone else rolled back or restored since, and says how many.
  - Rollbacks and restores on a server run one after the other. Two started together both returned the same items.
  - Items returned to a container a player has open are no longer recorded as that player's deposit.
  - A container that was broken and replaced gets its own contents back. The changes inside its replacement were
    subtracted from them. What others put into the replacement stays, and its name, lock and text do not carry over.
    A container someone emptied and then broke comes back with both: what they took and what was still in it. Of
    several containers broken in the same place each is counted by itself, and one that was rolled back and broken
    again counts once. What others had in a replacement the player also broke goes into the container that comes
    back.
  - Items that do not fit into a full container, or are no longer there to take out, leave their event as it was
    instead of flagging it. The reply lists the first five places, and the same command picks them up again. A second
    `/hawkeye undo` does not: it reverses the undo, so use `/hawkeye restore` with the same parameters.
  - `/hawkeye undo` reverses exactly the events the last operation changed, not everything its query matches, and
    nothing after a network rollback (that one runs on other servers). It does not create items again that someone
    had already taken, nor filled containers whose contents were gone, leaves out what someone else rolled back or
    restored since, together with the blocks they set, and puts back a container someone had set there before the
    rollback, with its name, lock and items. It reads only its own events into memory, however many others were
    recorded in the same time.
  - Removing or returning half of a double chest splits or joins the other half, with the items on the right side,
    also when the other half is in a chunk that is not loaded.
  - What a container drops when someone else breaks it while it is open is no longer recorded as taken by its viewer.
    The same holds for minecarts, boats and animals with a chest. Two players at the same chest, one of whom opened
    it before it became half of a double chest, no longer record each other's changes a second time. This also holds
    with `logging.block-break`, `explosions` or `entity-changes` off.
  - A swap in a full container takes the old item out before the new one goes in, which used to be lost.
  - Events that were archived while a rollback read them were planned twice.
  - Changes the server refuses, in worlds that are not loaded or on blocks it does not know, are no longer flagged.
- Rolling back a broken block brings back what it held beyond its state: a spawner's mob, a head's owner, a banner's
  patterns, a pot's sherds, a command block's command, a name, a lock, the loot table of a chest nobody has opened and
  the persistent data plugins keep in a block; and a sign's dye, glow, wax and plugin data. A placed block is recorded with the same, and with its items (a filled
  shulker box), so a restore or undo sets it as it was. Blocks broken before this build have none of it recorded. The
  data rides in the existing payloads: no schema change, and an older build reads the rest of the event.
- Two players who click in the same container in the same tick each get their own transaction.
- A shutdown with many events still queued and a slow disk or database no longer loses them. The writer finished
  up to 32,768 numbered events before it looked at `writer.shutdown-timeout-seconds`, so the server gave up on it
  before the rest was spooled. It now checks between batches.
- A lookup or rollback during a steady stream of events no longer waits until the stream ends; it waits for what was
  recorded before it. Writing back the spool of an earlier run no longer holds up a shutdown.
- A shulker box placed by a dispenser is recorded with its items.
- A network rollback that a restart cut short is reported when that server starts again, not an hour later.
- New `messages.yml` keys in `rollback`: `unapplied`, `unapplied-place`, `unapplied-more`, `reason-no-room`,
  `reason-items-gone`, `reason-block-gone`, `reason-world-not-loaded`, `reason-out-of-reach`, `reason-failed`,
  `waiting`, `outdated` and `network-unapplied`. A server of an older build shows a network rollback that left
  events alone as "no result recorded"; update the servers of a network together.
- Paper 26.4 had no `/hawkeye` command at all ("The commands could not be registered",
  `ClassNotFoundException: net.minecraft.commands.synchronization.ArgumentTypeInfos`), because the command library
  looks up Minecraft classes 26.4 removed. Hawkeye now registers its commands through Paper's own command API,
  without any Minecraft class; names, aliases, permissions and suggestions are unchanged on every version.
- Concurrent starts on MySQL, MariaDB and PostgreSQL serialize schema upgrades. Writers retry dictionary
  deadlocks. A live registration cannot take over an import node, and reload keeps the running identity and
  network settings until restart.
- Network rollbacks no longer replay the same change on multiple replicas of a shared scope. A failed
  registry read no longer hides named results from healthy shards. Lookup pages and kill victim matching
  distinguish equal event IDs on different shards. Concurrent rollbacks on MariaDB and MySQL preserve
  both sets of markers when two zones share an archive segment.

- Planning a rollback or restore no longer stops early when a page of the events it reads holds an event of an
  action this build does not know (written by a newer server sharing the database): the rest of the events were
  left out of the plan.
- A lookup that ran past `lookup.timeout-seconds` kept reading the archive to the end after it was reported as timed
  out, holding a query thread and a database connection; it now stops at the next segment.
- The result of a network rollback or restore is recorded on Hawkeye's maintenance thread; it could be written from
  the server (region) thread that finished applying it.
- Shutdown no longer hangs when the error log's queue is full and its writer is stuck on a slow disk: closing waits
  at most its usual 5 s.
- Purges and the segment index catch-up no longer keep the database's write lock while they read, decode and
  re-encode segments. On SQLite a world purge held it for 15 s and more per batch, so events failed to write with
  `SQLITE_BUSY` and lookups waited for the writer; now the writer waits at most about half a second during a purge
  and 1.5 s during a catch-up (64 segments of 65,536 events).
- With `network.bus: REDIS` and Redis unreachable, every reconnect attempt (one each 30 s) left two Lettuce threads
  running for good; a failed attempt now shuts its client down. Connecting also moved off the maintenance thread,
  so a Redis host that drops packets no longer delays heartbeats and job polls by the connect timeout.
- The writer no longer spins at a full core while the database is not ready, and really backs off between retries
  during a database outage: once a full batch was queued it retried a failing batch about 14,000 times a second
  instead of waiting 0.25 s to 30 s.
- The subcommand aliases of `commands.yml` (`/he i`, `l`, `rb` and `rs` by default) work for players. The server
  rejected them before the command reached Hawkeye.
- Right-clicking with a block in hand while inspecting now shows the history of the spot the block would fill;
  it used to do nothing.
- On SQLite, archiving failed with `SQLITE_BUSY_SNAPSHOT ... database is locked` (or `SQLITE_BUSY`) whenever
  another write committed while it ran, so a busy server's hot table was never archived ("Archiving failed; it is
  retried on the next run" every run). Purges of archived events, the segment index catch-up, rollback flags of
  archived events and imports failed the same way. Every write transaction on SQLite now takes the write lock
  when it begins. Archiving also reads and compresses a segment before its transaction, so the event writer
  waits only for the short write of a pass, not for its compression.
- On SQLite the database file never shrank: the pages of archived (deleted) hot rows stayed in the file as free
  pages, so a server whose archiving had stalled kept a file of its largest size (one server: 136 GB, 101 GB of
  it free pages). New databases now use incremental auto-vacuum, and at the end of every archiver run the free
  pages above a reserve (`max(64 MiB, archive.segment-events x 256 bytes)`) are given back to the file system in
  short steps. A database created by an older build is rewritten once (`VACUUM`, with database work waiting
  meanwhile; its temporary copy goes into the database's own folder, not `/tmp`) when at least 1 GiB and a
  quarter of it is free or it holds at most 256 MiB, as long as it holds at most 4 GiB of live data and the disk
  has twice that free; otherwise the console says once per start what is missing and how to do it by hand. A
  failed rewrite is retried after 6 hours, a shutdown stops a running one. New setting `archive.reclaim-space`
  (on by default). The write-ahead log is also cut back to 64 MiB after it grew (`journal_size_limit`).
- Archiving can no longer stall for good on one bad batch: a zstd failure (a native allocation failure in a
  memory-limited container) falls back to a lower level, deflate or stored bytes; a pass packs at most 48 MiB of
  payloads (inventories full of shulker boxes used to exceed the 64 MiB frame limit on every pass); and a row that
  cannot be encoded at all stays in the hot table with one warning while everything after it is archived.
- Archiving takes a tenth of the memory for the item name index. Every pass decoded the index rows of all names in
  the new segment at once: with 5,500 segments, 1,000 three-letter pieces that are in a few items of most segments
  allocated 0.38 GiB and 1,500 no longer fit a heap of 512 MiB, on every pass, while new events waited to be
  saved. A pass now adds to the stored rows without decoding them, 1,000 at a time, also after old segments were
  removed: 10,000 pieces allocate 0.38 GiB in about 2 seconds. The stored data is the same. A pass still reads and
  rewrites those rows, so its cost grows with the archive as before, at a tenth of the rate. Index rows are also
  written in statements of about 1 MiB at most; 200 large rows in one could pass MySQL's `max_allowed_packet`.
- A lookup page read while its events are being archived is full again. The events came back from both the event table
  and the archive, each copy took a place on the page, and the page ended short: a list could end early, with no next
  page, although more events matched. Both orders and lookups through the API are fixed.
- Rollbacks of archived events hold up the event writer for much less time. Reading and unpacking the ids of every
  archive segment concerned happened inside the transaction that stores the rolled-back flags, and on SQLite nothing else
  can write meanwhile. It happens before now: marking 6,144 events in 24 segments blocked another writer for 68 ms
  with cold caches and now for 8 to 19 ms. Counting all events, or those of a time window or of the
  worlds a segment holds, no longer reads the archive segments that match as a whole. The counts are the same.
- Archiving holds its locks for less time. A pass deleted the events it packed 500 at a time by id; when nothing else is
  in their range, which is nearly always, one statement deletes the range. For 65,536 events that takes 125 instead of
  190 ms on SQLite, where every other write waits for it, and 50 instead of 700 ms on PostgreSQL. The events are
  deleted before their segment is stored, so an event that arrives late on PostgreSQL seldom makes a pass start over.
- A rollback of one very busy place no longer takes seconds. Planning compared every item event of a chest minecart that
  comes back with every other one: 20,000 events took 2 seconds and now 16 ms. Putting the items of a chest back asked
  for each event what the rollback had already put in there: with 20,000 events in one chest, the longest tick went from
  765 to about 50 ms in the test server. What is planned and changed is the same.
- A rollback of a chest that was broken and placed again very often no longer stops the server. All that its broken
  chests held comes back at once, most of it drops, and every dropped stack was looked for among everything that had come
  back. For 1,000 chests full of different items that took more than a minute in one tick, and for 1,000 with the same
  item about 4 seconds; now it takes about 0.1 second beside the dropping itself. The same items end up in the same places.
- A preview that replaces another one and cannot be sent, because a plugin that looks at packets fails for example, no
  longer leaves blocks of the first one on the player's screen after both are over. Blocks that were being read in
  another region on Folia meanwhile stayed as well. Real blocks that keep failing no longer hold the last blocks of a
  preview back, and the log has one warning for a tick in which several chunks fail, not one for each.
- An operation that changes the regions of more than 20 threads at the same time on Folia keeps to about 20 ms per tick
  in all. Each of its tasks took at least a millisecond before, 64 ms with 64 of them. The tasks that are left when
  others are done get their time, so the last chunk with many changes does not hold up the end of the operation.
- A hopper that moves items through a chest players have open no longer copies the chest for each of them, again for
  each of the others, at every move. With 50 players at one chest a move cost the server thread about 1 ms; now it is
  about 0.01 ms, and 0.004 ms instead of 0.013 with one. The first move after players opened a chest or clicked in it
  still did that, which took 50 players at one double chest more than 30 ms; it takes about 0.5 ms now. What is recorded
  for whom is the same.
- While the write queue is full, a killed or removed entity is no longer serialized for an event that is dropped
  anyway, and a hopper's item no longer copied when there is room for only one end of its transfer.
- A hopper's transfer is recorded with both of its ends or not at all when the write queue is full. With room for one
  more event, only what left the first container was recorded, and a rollback put the item back there while the second
  one kept it. Other events, from other regions on Folia for one, no longer come between the two ends either, which kept
  equal transfers from being added up.
- A purge no longer looks at every archive segment it keeps again in each of its batches. With as many old segments of
  other worlds before the purged ones, the reads grew with the square of the archive. Each batch now goes on where the
  one before it stopped, and a last walk finds what came in meanwhile. A segment that something else replaced during the
  purge is no longer counted twice in the number of purged events. One that was replaced, or rolled back again and
  again, while the purge rewrote it is tried again; it was left out before, and the purge said it was complete. After
  three attempts at all that is left the purge fails and says so.
- On PostgreSQL, a purge that ran while another server deleted the same events no longer ends early and says it is
  complete.
- `/hawkeye errors reviewed` while more problems wait to be written than the error log's queue holds no longer moves
  the files on another thread than the one that writes them. A report that was being written then could come back after
  the move, and those still waiting were missed. The notice on join counts waiting files without sorting them. A new
  problem of the same minute that waited behind the review no longer has its repeats written to the reviewed file, and
  one that is new after such a review is no longer moved with the files before anybody saw it.
- The line that says how many problems the error log had to leave out is no longer lost when nothing else is written
  before a review or before the server stops.
- Opening a section of `/hawkeye settings` no longer writes every shared setting out as YAML again on the player's
  thread (about 3 ms each time), and neither does the check of the settings table every few seconds.
- `/hawkeye status` no longer reads the whole archive on MySQL and MariaDB to show its size. With 280 MB of it that took
  3 to 4 seconds of disk reads and pushed other data out of the database's memory; it takes under 50 ms now.
- A rollback in chunks that are not loaded asks the server for the next chunk a tick earlier. On Folia one of 2,893
  blocks took 6.0 s instead of 9.4 s.
- Naming the victims of older player kills, which runs once in the background after an update, goes through the archive
  faster. It no longer reads segments without a death, which an import leaves many of, and no longer stores its position
  after every segment: 1,000 segments without a kill take 0.4 s instead of 2.9 s on MySQL.
- The same migration reads only the kills and deaths it needs from the hot table, without the inventories of the dead.
  Until now it held every kill of a mob and the inventories of up to 10,000 events at once. It also writes 100 victims
  per statement instead of one: 5,000 victims among 210,000 events take 0.6 s instead of 3.4 s on MySQL.
- The victim it wrote into an older kill is no longer lost when another server packs that kill at the same moment.
- Archiving no longer writes up to 100 index rows of busy chunks in one statement whatever their size. MySQL and MariaDB
  refuse a statement above `max_allowed_packet`, and archiving would then have failed on every run.
- Importing a CoreProtect database on MySQL or MariaDB no longer has the server send large blobs over and over. A page
  stopped at 16 MiB, but the server went on to send all 4,096 rows it was asked for, and the next page asked for most of
  them again. Reading 4,000 shulker boxes with 128 MB takes 4.6 s instead of 17 s on MySQL, and more is saved the larger
  the table is.
- A CoreProtect user, material or block state without a name no longer makes the import read all of CoreProtect's names
  again for every segment. It asks for the missing ones only, and reads all names once one of them is there. With
  100,000 users and segments of 16,384 events, 400,000 rows take 5.2 s instead of 10 s.
- An import from ClickHouse counts the rows that are left every 10 minutes at most, no longer every 30 seconds, also
  when a count timed out. In between it subtracts the rows it has read. Only the end of an import that leaves rows
  logged too recently counts once more.
- `/he import status` no longer says "No import is running" while an import opens its source, and says that an import is
  stopping once it was cancelled. A cancelled import no longer counts rows first, and one that had nothing to import
  yet no longer says that it is done.
- A server that waits for the results of rollbacks on other servers no longer fetches every waiting request in full with
  each poll, only the results that are there.
- A CoreProtect import no longer decodes the same item over and over. CoreProtect stores an item's metadata with every
  row, so one named sword passed along a line of hoppers was rebuilt for each of them. The last 256 are now remembered.
- A purge of one world no longer reads the recent events of the other worlds again in each of its batches; each goes on
  where the one before it ended. With 800,000 events that were not archived yet, 160,000 of them purged, PostgreSQL
  takes about 4 s instead of 6 s and MariaDB 4 s instead of 7 s. A batch keeps to `purge.batch-size` even when a server
  stores many old events of that world at that moment, and the purge does not end before it has seen them. On SQLite it
  no longer sorts every event of that world for each batch: 100,000 of 500,000 events take about 0.55 s instead of 0.72 s.
- A CoreProtect import that runs while CoreProtect goes on logging no longer leaves a kill without the name of the
  player who died when that player joined after the import had started.
- On PostgreSQL, counting the events of an area no longer gets slow once a connection has counted a few times. With
  200,000 events that were not archived yet, a count within a radius of 25 took 62 ms instead of 5 ms, and one within
  100 blocks 94 ms instead of 31 ms.
- A long queue costs the writer less while neither the database nor the disk takes events. It looked at every waiting
  event about once a second to serialize items ahead; now it only does when more came since, and faster: with 1,000,000
  events waiting about 36 ms each time before, and 0.01 ms (nothing new) or 8 ms now.

### Tests

- The tests log through SLF4J into a real log4j-core (`src/test/resources/log4j2-test.xml`: WARN and above, printed
  nowhere), as plugins do on a server, so the error log's filter is tested where it runs.
- `scripts/smoke/dev-data.txt` runs dev mode on a real server: fake data is generated, looked up and rolled
  back, and a long run reports its progress and is cancelled. `scripts/smoke/run.py` now waits up to a minute
  for an expected reply that takes longer than three seconds.
- `scripts/smoke/coreprotect-generate-blocks.txt` and `coreprotect-import-blocks.txt` write spawners, heads, banners,
  and shulker boxes with a real CoreProtect, and check on a real server that an import and a rollback bring them back.
- The test suite is half its size and runs in half the time: 1,324 test methods down to 652, and a median of 303 s
  down to 143 s for `./gradlew test --rerun`. Coverage rose and a mutation comparison found no lost signal. The
  policy behind the cut, and the rules for new tests, are in `docs/testing.md`, the `test-review` skill and
  `AGENTS.md`. `scripts/tests/` holds the coverage diff, the PIT runner and the per-class timing tools.
- `scripts/tests/pit.sh` takes the JDK, class path and JVM arguments of the tests from Gradle's `test` task. Its own
  list missed re2j and Netty, so no run that included the tests of those got as far as a mutant. It also no longer
  opens the plugin's own classes as tests, which ended every run with all tests.

## [26.4] - 2026-11-26

### Added

- Storage engine for SQLite, MySQL/MariaDB and PostgreSQL with one schema and idempotent, versioned
  migrations; 64-bit event ids (time, server node, sequence) generated without a database round trip;
  chunk-major packed block positions; dictionaries for worlds, actors and block/item/entity types that
  are safe with any number of writers.
- A lock-free capture queue and a single writer thread with batching, retry with back-off, and a disk
  spool for events that could not be written before shutdown.
- An archive tier: settled events are packed 262,144 at a time into immutable column segments
  (archive format 2: zstd frames, units of 16,384 rows read by byte range, ranks implied by the
  stored order), about 1.2 bytes per event on replayed real history and about 6 per random block
  event on SQLite, against about 80 for CoreProtect's relational layout; rolled-back flags of
  archived events live beside the segments; every read merges both tiers. An archive read matches a
  lookup's place, actor, action, type and rollback conditions on a unit's columns before it decodes
  ids or builds rows, and block and area lookups skip the chat and command rows of segments whose
  players were elsewhere.
- A segment index (schema version 5: `region_segment`, `block_segment`, `actor_segment`,
  `segment_index`; it replaces version 4's `place_region`, `place_chunk` and `place_state`, and every
  archive is indexed again): per chunk, the archive segments holding rows there, and for chunks active
  in more than 16 segments, per position its newest 64 segments exactly and only older ones in buckets
  of 16 segments. It is kept up to date in the transaction that packs, rewrites or purges a segment,
  and the archiver adds segments written before it existed (newest first, up to 20 s per run). A
  block or area lookup reads only the segments that can hold the place, so a block never touched
  inside a chunk that is active all the time no longer reads every segment, and a block with little
  history inside it reads only the segments that hold it. Per actor, the segments holding its rows: a
  lookup by up to 64 players reads only their segments instead of testing every segment's header,
  and a lookup by player and place reads only the segments both name.
- CoreProtect-compatible parameters (`u: t: r: a: i: e: s: #preview #count`) for lookups, rollbacks,
  restores and purges.
- Multi-server operation: shared databases, shards read in parallel for network lookups, network
  rollbacks and restores as durable jobs, a Redis pub/sub bus with database polling as the fallback,
  heartbeats and `/hawkeye network`.
- Capture of block breaks and places, explosions (attributed to the player who lit the TNT), fire,
  fluids, pistons, natural changes, buckets, signs, interactions, entity block changes, kills,
  container transactions, hoppers (off by default), item drops and pickups, chat, commands (with
  redaction) and sessions.
- `/hawkeye lookup`, `near`, `page` and `tp` with clickable results, `#count`, sessions with pinned
  pages, and lookups across shards merged newest first with per-shard warnings.
- Opening a lookup or an inspection counts at most the 16 newest archive segments with matches (the
  hot table always exactly), so a large result shows lower bounds (`160+`, new message
  `lookup.at-least`, default `<value>+`) instead of making the first page wait seconds for the whole
  history; `/hawkeye page` walks past a lower bound until the events end, and `#count` and
  `HawkeyeApi#count` stay exact.
- The inspector (`/hawkeye inspect`): block history, container transactions, the adjacent block.
- `/hawkeye import coreprotect [source]`, `import status` and `import cancel` (permission
  `hawkeye.import`, default op; messages section `importing`): copies the history of a CoreProtect
  database (SQLite, MySQL/MariaDB, DuckDB or ClickHouse, found through CoreProtect's own `config.yml`
  and opened read-only) into Hawkeye's storage as archive segments numbered under an import node of
  their own (`<server.name>-coreprotect`, left out of `/hawkeye network`). Each segment is written in
  one transaction with a compare-and-set checkpoint (schema version 6, table `import_state`), so an
  import can be cancelled, resumed after a crash and run again later for new rows without importing
  anything twice. Existing events and player names are never changed; rows older than 2025-01-01 and
  actions without a Hawkeye equivalent are skipped and counted. The DuckDB and ClickHouse drivers are
  downloaded from Maven Central on first use into `plugins/Hawkeye/drivers/` and checked against a
  pinned SHA-256. Existing `messages.yml` files keep their old `general.help` list; add the
  `/he import coreprotect [source]` line by hand or delete the list to get the new default.
- `/hawkeye rollback` and `restore` with chunk-by-chunk application on the owning region (blocks,
  container contents, sign text, container transactions, killed entities), `#preview` with `apply`
  and `cancel`, `undo`, network rollbacks with `s:`, and `/hawkeye purge` plus a lease-guarded
  automatic purge.
- `/hawkeye`, `help`, `status` (queue, writer, archive and network jobs) and `reload` with every
  permission node under `hawkeye.*`.
- `HawkeyeApi` in Bukkit's `ServicesManager` for other plugins.
- Compact crop growth (`BLOCK_GROW`: ripe crops and newly grown blocks under `#growth`, every stage
  with `logging.crop-growth-stages`), bone meal, cauldrons, sponges, portals, berries, sheared
  pumpkins and beehives, flower pots, dispensers, dragon eggs, the TNT block itself and exploding
  beds and respawn anchors.
- Attached blocks (`logging.attached-blocks`): blocks that fall off when their support goes, cascades
  included, under whoever removed the support.
- Cause attribution: TNT lit by redstone or fire counts for its placer, withers for their builder,
  end crystals and creepers for the player who hit or lit them, liquid flows for the player who
  poured them (`logging.liquid-tracking`).
- Entities: placed and spawned (armour stands, boats, minecarts, paintings, item frames, end
  crystals, spawn eggs, built golems and withers, bucket mobs) and destroyed or taken ones, with
  rollback (removal and respawn); item frames and armour stands as containers; shearing, naming,
  leashing, unleashing, taming and dyeing.
- Items: crafting, throwing and shooting, worn-out tools, trades, arrow pickups and death drops; hopper
  ground pickups; jukeboxes, chiseled bookshelves, decorated pots, shelves and lecterns as containers
  (with rollback).
- Books, game mode changes, sign-click and console commands, and kick reasons on quits.
- Containers carried by entities: minecarts with a chest or hopper, chest boats and rafts, and donkeys,
  mules and llamas record their transactions at the block the entity stands in, hopper transfers into
  and out of minecarts record both ends, and a rollback puts the items back into (or takes them out of)
  such an entity standing in the recorded block. Other entities with an inventory (players, villagers,
  horses) are still not recorded.
- `config.yml` and `messages.yml` with every default documented; invalid files keep the previous
  configuration, and restart-only changes are reported.
- Database and Redis credentials from environment variables, the recommended setting and the default:
  `${NAME}` in `storage.username`, `storage.password`, `storage.parameters` values (also in every
  `network.shards` entry) and `network.redis-uri` is replaced by the environment variable `NAME` when
  Hawkeye connects. `username` and `password` default to `${HAWKEYE_DB_USERNAME}` and
  `${HAWKEYE_DB_PASSWORD}`; a literal value still works. An unset variable is a configuration error that
  names the variable. Credentials never reach a log, the console or a player: the server engines get
  them as driver properties only (no longer in the JDBC URL or Hikari's configuration), driver errors are
  scrubbed (`<redacted>`), a `config.yml` error names the key instead of quoting a section, and a numeric
  `password: 123456` is read as text. The CoreProtect import shows its source without the username, and
  scrubs driver errors and YAML errors of CoreProtect's config the same way.
- Broken cushions (Paper's `EntityBreakEvent`) are recorded as entity removals, under the player or
  entity that broke them, whoever removed their support (else `#physics`), or `#explosion`; a rollback
  puts them back.
- Turtle eggs cracked by a player or mob walking or landing on them are recorded (`entity-changes`): one
  egg fewer as a change, the last egg as a break, under that player or mob.
- CoreProtect's action synonyms in `a:` (`broke`, `placed`, `clicks`, `deaths`, `login`, `logout`, `drops`,
  `pickups`, `transactions`, ... ) and a leading `#` (`a:#block`), and `#sum` for `#count`. Suggestions
  still list only Hawkeye's own names.
- Commands sent over the remote console (RCON) are recorded under `#rcon` with the console commands
  (`console-commands`, the same redaction), so a leaked RCON password used for `op` or `give` leaves a
  trace.
- Inventory snapshots: a copy of a player's whole inventory (storage, armour, off hand and the stack on
  the cursor) when they join, leave, teleport and die, each with its own switch (`logging.join-snapshots`,
  `quit-snapshots`, `teleport-snapshots`, `death-snapshots`, all on). A teleport is recorded where the
  player left from, with its cause and destination (`ender_pearl to world_nether 10 64 -5`; portals and
  end gateways included); a world change without a teleport event (a respawn in another world) where they
  arrived (`world_change from world`). Position corrections, dismounts and leaving a bed are skipped, and
  within one world at most one teleport a second per player is recorded. A death is recorded before the
  items drop, with the death message. New actions 52-55 (stored data: payload tag 7) and messages
  (`actions.snapshot-join`, `snapshot-quit`, `snapshot-teleport`, `snapshot-death`, placeholder
  `<contents>`; `lookup.snapshot-contents`, `snapshot-item`, `snapshot-empty`): a lookup line shows the item
  and stack count, its hover every item. Snapshots are history only. `a:snapshot` (or `snapshots`) looks
  them all up, `a:join-snapshot`, `quit-snapshot`, `teleport-snapshot` and `death-snapshot` one kind.
- Ender chest and plugin inventory transactions (`logging.virtual-containers`, on): items a player puts
  into or takes out of an ender chest (their own or, as staff, someone else's), another player's inventory
  (an /invsee view) or a plugin's storage inventory (player vaults, backpacks: a chest, barrel, shulker box,
  hopper, dispenser or dropper inventory that belongs to no block or entity), one event per kind of item,
  recorded where the player stands with the inventory's name (`ender_chest`, `ender_chest (Steve)`,
  `inventory (Steve)`, or the title). A change of the inventory counts only as far as what the player holds
  (inventory, cursor, and what they drop from it) changed the opposite way, so plugin menus that change
  their own contents record nothing. New actions 12 and 13 (stored data: payload tag 8) and messages
  (`actions.virtual-deposit`, `virtual-withdraw`; `<text>` is the inventory's name). History only: a
  rollback never changes them. `EventRecorder.container` (and `HawkeyeApi.logContainer`) now refuse any
  action other than `CONTAINER_DEPOSIT` and `CONTAINER_WITHDRAW`. `a:container`, `+container` and
  `-container` include them (a rollback still changes only container blocks and entities); `a:virtual`,
  `+virtual` and `-virtual` (also `enderchest`, `ender-chest`, `vault`, `vaults`) look up only them.
- Item details in lookup results: the hover of an item's name lists its custom name, enchantments (stored
  enchantments of an enchanted book too) and, for a written book or a book and quill, the title, author and
  page count, read from the stored item NBT without a server (`util.serialize.ItemDetails`). Clicking a book
  with pages opens it for the player who clicked, for an hour after the lookup (an Adventure click
  callback); click events in its pages are dropped. New `messages.yml` keys: `lookup.item-name`,
  `item-enchantment`, `item-book`, `item-writable-book`, `item-read-hint`. Plain items keep their hover.
- Paper and Folia 1.21.1 to 1.21.11 and 26.1.2, besides 26.3, from the same jar. Hawkeye decides once at
  startup which newer API the server has, so the capture path checks nothing per event. On older servers:
  a mob a dispenser releases from a bucket is recorded under `#spawn_egg` before 1.21.4; crafted items are
  counted from the click before 1.21.11 (a shift-click counts the crafts the ingredients and the free
  inventory space allow, control-drop one craft); a boat or minecart destroyed without an attacker is
  blamed on `#unknown` before 26.1.2; a golem or wither built by a player is recorded as spawned by them,
  without the pattern blocks it used up, before 26.2. Shelves (1.21.9) and cushions (26.3) are recorded
  where they exist. README's "Server versions" lists it.
- `commands.yml`: configurable aliases for `/hawkeye` (`root-aliases`, default `[he]`) and its
  subcommands (`subcommand-aliases`, defaults `inspect: [i]`, `lookup: [l]`, `rollback: [rb]`,
  `restore: [rs]`), so `/co` can keep working for staff coming from CoreProtect. Aliases are validated
  on load and apply after a restart; `/hawkeye reload` reports a changed file as restart-only.

### Changed

- `paper-plugin.yml` declares `api-version: '1.21.1'` (was `26.3`), and every class is Java 21 bytecode so
  the jar loads on Java 21 (1.21.x servers). The build still runs on Java 25: `src/main` compiles against
  paper-api 1.21.1, the new `src/newerApi` and the tests against 26.3.
- Versions are year.quarter: a stable release is `26.4`, a Jenkins build `26.4.B<build>` (`26.4.B25`), any other
  build `26.4-SNAPSHOT`. Release tags are `26.4` (or `26.4.1` for a second release in a quarter) instead of
  `vX.Y.Z`. The jar is named after its version (`Hawkeye-26.4.jar`, `Hawkeye-26.4.B12.jar`).
- `Jenkinsfile` builds and tests every push and archives only that build's jar. GitHub Actions no longer builds
  every push or publishes to the Moonrise Nexus: `release.yml` only attaches the jar to a published release.
- plugin-engine 1.10.2 and Moss 1.2.3 come from Maven Central; the build no longer uses
  `repo.moonrise.gg`, and at server start the engine downloads its libraries from Maven Central only.
- Runtime libraries the plugin loader downloads at server start: HikariCP 7.1.0, sqlite-jdbc 3.54.1.0,
  MariaDB Connector/J 4.0.0, PostgreSQL JDBC 42.7.14, Caffeine 3.3.1, Lettuce 7.9.0 and zstd-jni 1.5.7-28.
  Connector/J 4 defaults to TLS with a verified certificate (`sslMode=verify-full`); a MySQL or MariaDB
  storage connection keeps the former default instead, `sslMode=disable`, plus `allowPublicKeyRetrieval=true`
  so MySQL 8's `caching_sha2_password` works over it. Set `sslMode` (or the legacy `useSsl`) in
  `storage.parameters` to encrypt, for example `sslMode: verify-full` or `sslMode: trust`.
  Built with Gradle 9.9.2. Paper API stays at 26.3 build 249: build 256 adds the `minecraft:world_clock`
  registry, which no MockBukkit release up to 4.125.0 has data for, so every MockBukkit test fails on it.

- Breaking (before the first release): the archive format and its settings. Schema version 3 drops the
  development archive (`segment` and `segment_actor`); its segments are discarded, not converted, and
  a warning says so. `archive.batch-events` is removed (a file that still has it loads, and the key is
  dropped when the file is written back); `archive.segment-events` (262144) and
  `archive.settle-seconds` (60) are new; `archive.interval-minutes` now defaults to 1 and
  `archive.after-hours` is when fewer than a segment of events are packed anyway.
- Event ids are issued by the writer on a one-second grid: every event of a second gets that second
  and its rank among the server's events of the second (messages and sessions in capture order, then
  block events by world, position and capture order), so the archive never stores a rank.
- `/hawkeye status` shows the archive's stored size (`<archive-size>`).

### Fixed

- Lava turning into basalt (over soul soil, next to blue ice) is recorded as a fluid change under the
  player who poured the lava (else `#lava`), like stone and obsidian, instead of as natural forming.
- A block a piston destroys is recorded as broken, no longer as moved one block on.
- Flowing water and lava are recorded with their flowing level, so a restore never creates sources.
- Killed mobs are stored with their entity again (Paper 26.3 refuses to serialize a dying mob without
  `EntitySerializationFlag.FORCE`), so a rollback respawns them, at full health and at rest.
- Item and entity snapshots are stored as raw NBT instead of Paper's per-item gzip, and entity
  snapshots are normalized (UUID, motion, fire, timers, spawn bookkeeping, combat memory; position and
  rotation for mobs only), so the archive compresses them together: about 7 bytes per kill and under
  2 bytes per repeated item on a real server. Rows written in Paper's gzip form still read.
- Removed entities (paintings, frames, vehicles, bucketed mobs) are serialized only with
  `rollback.restore-entities` on, as kills already were.
- A transaction that fails with an `Error` (such as running out of memory between two statements) is
  rolled back before the connection's auto-commit is restored; restoring it used to commit the
  statements that had run, so an import segment could be stored without its checkpoint.
- An `Error` on the import thread ends the import as failed and frees it; it used to leave the
  import marked as running until a restart.
- The CoreProtect import refuses a MySQL or ClickHouse host from CoreProtect's `config.yml` that is not a
  host name or IP address, and a database name with anything but letters, digits, `_`, `-` and `$`,
  so neither can add parameters to the JDBC URL.
- The CoreProtect import tells a missing table from a failed query by the engine's catalog: a table it
  cannot read fails the import instead of being skipped as absent, and a database without CoreProtect's
  `block`, `user` and `world` tables is refused before an import node or checkpoint is created.
- A CoreProtect import run again after a `/co purge` of a SQLite database no longer misses rows: the
  purge renumbers every table but `block`, so a stored cursor whose row id now names another row (or none)
  is re-anchored by time, with a warning in the log.
- A CoreProtect import from MySQL/MariaDB or ClickHouse stops two minutes before its start, so rows
  CoreProtect is still writing (an open transaction, a ClickHouse batch published late) are left for the
  next run instead of being passed by. On ClickHouse, read in time order, a row stamped in the far future
  is never consumed: it used to move the table's cursor past every later row.
- An import that leaves rows for the next run says so: the finished reply is followed by a new message,
  `importing.left` (placeholder `<left>`), and the final progress keeps the estimate of those rows
  instead of 0.
- A failing estimate of the rows left (a ClickHouse count that times out) keeps the previous estimate
  instead of failing the import.
- The CoreProtect import rebuilds player heads, and bundles holding them, with their owner and skin. The
  item filter rejected the profile `ConfigurationSerialization` rebuilds from the blob (Paper's
  `CraftPlayerProfile`, outside `org.bukkit`), so every such blob counted as undecodable: all 4,929 that
  Paper 1.21.4 could not rebuild from the newest rows of a production CoreProtect 25 database.
- The CoreProtect import keeps what CoreProtect stores beside an item's meta: the items in a bundle, the
  projectiles loaded in a crossbow and the explosions of a firework rocket or star, which it used to drop.
  An item inside another that the server cannot rebuild, or that the container cannot hold, is left out,
  and the container keeps the rest.
- Items a hopper, hopper minecart or dropper moves into or out of a container while a player has it open
  are no longer recorded as that player's deposits and withdrawals (also with `logging.hoppers` off), so
  rolling the player back no longer duplicates or deletes them. What the player moved before the
  transfer, in the same tick, is still theirs.
- The inspector shows the transactions of a right-clicked lectern, jukebox, chiseled bookshelf, decorated
  pot or shelf, as for any container, instead of the block in front of it.
- An unexpected error in one pass of the writer thread is logged, counted and retried with back-off;
  it used to end the writer for good, so every later flush (and with it every lookup and rollback)
  waited forever and the queue filled up and dropped events.
- `HawkeyeApi#logRemoval` keeps a removed container's items and a sign's text, as Hawkeye's own breaks
  do, so a rollback no longer restores an empty chest or a blank sign; a waterlogged block leaves water
  instead of air.
- A rollback preview ends when its player leaves. It used to survive a relog, so `/hawkeye apply` applied
  a plan the client no longer showed.

### Tests

- MockBukkit, SQLite and opt-in MySQL/PostgreSQL integration tests, an ArchUnit layer check, a
  storage footprint guard, `verifyPluginJar`, and real-server smoke tests (`scripts/smoke`: TNT and
  kill rollbacks).
- Version support: `scripts/compat/api_links.py` checks every Paper call against a server's paper-api jar;
  `scripts/smoke/kill-rollback-basic.txt` and `coreprotect-generate-1.21.txt` run on 1.21.x servers too, and
  `run.py` ignores console colour codes.

[Unreleased]: https://github.com/ericlmao/hawkeye/compare/26.4...HEAD
[26.4]: https://github.com/ericlmao/hawkeye/releases/tag/26.4
