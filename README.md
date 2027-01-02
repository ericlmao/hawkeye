<p align="center">
  <img src="assets/banner.png" alt="Hawkeye: block logging, rollbacks and network sync for Paper and Folia">
</p>

<p align="center">
  <a href="https://modrinth.com/plugin/hawkeye"><img src="https://img.shields.io/modrinth/v/hawkeye?logo=modrinth&label=Modrinth&color=00AF5C" alt="Modrinth"></a>
  <a href="https://modrinth.com/plugin/hawkeye"><img src="https://img.shields.io/modrinth/dt/hawkeye?logo=modrinth&label=Downloads&color=00AF5C" alt="Modrinth downloads"></a>
  <a href="https://ci.moonrise.gg/job/hawkeye/job/main/"><img src="https://img.shields.io/jenkins/build?jobUrl=https%3A%2F%2Fci.moonrise.gg%2Fjob%2Fhawkeye%2Fjob%2Fmain%2F&label=Jenkins&logo=jenkins&logoColor=white" alt="Jenkins build"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/ericlmao/hawkeye?logo=github" alt="License: GPL-3.0"></a>
</p>

**Hawkeye** records what happens on your server (blocks, containers, entities, chat and commands) and
lets your staff look it up, inspect it and roll it back, on one server or across a whole network. It is
a ground-up alternative to CoreProtect: same lookup parameters, one-command import of your CoreProtect
history, and logs that take megabytes instead of gigabytes.

**Wiki:** [ericlmao.github.io/hawkeye](https://ericlmao.github.io/hawkeye/), with screenshots and clips from the game.

**Download:** [Modrinth](https://modrinth.com/plugin/hawkeye) ·
[GitHub releases](https://github.com/ericlmao/hawkeye/releases) ·
[dev builds](https://ci.moonrise.gg/job/hawkeye/job/main/lastSuccessfulBuild/)

## ► Contents

- [Highlights](#highlights)
- [Performance](#performance)
- [Getting started](#getting-started)
- [Commands](#commands)
- [Parameters](#parameters)
- [What is recorded](#what-is-recorded)
- [Configuration](#configuration)
- [Error and crash files](#error-and-crash-files)
- [Running several servers](#running-several-servers)
- [Importing from CoreProtect](#importing-from-coreprotect)
- [WorldEdit and FastAsyncWorldEdit](#worldedit-and-fastasyncworldedit)
- [Server versions](#server-versions)
- [API for other plugins](#api-for-other-plugins)
- [Contributing](#contributing)

## ► Highlights

- **Lookups, an inspector and safe rollbacks**, with preview, restore and undo.
- **CoreProtect's parameters** (`u: t: r: a: i: e:`) and an optional `/co` alias, so staff don't relearn anything.
- **Find items by name or lore** (`name:excalibur`, `lore:soulbound`), enchantment (`ench:sharpness>=5`) or
  custom data (`data:vote_key`, `custom:yes`), including inside shulker boxes and bundles. An index finds a rare
  name among 7 million item events in about half a second, 30 times faster than reading them all.
- **Search chat and commands** (`text:"good game"`, `text:/spawn\s+\d+/`) and **container types**
  (`i:diamond a:-container ct:chest`: diamonds taken out of chests).
- **Tiny storage.** Old history is packed into compressed column segments, about 1.1 bytes per event on real
  server history.
- **Built for networks.** Any number of servers on one database, shards, and network-wide lookups and rollbacks.
- **Keeps every event.** Lookups see events up to the moment you run them, and events wait on disk through
  a database outage, a restart or a crash during it.
- **One jar** for Paper and Folia, 1.21.1 to 26.4.

### ➥ Compared with CoreProtect

| | CoreProtect | Hawkeye |
|---|---|---|
| A 13.5 million event database | 1.18 GB | **3.9 MB** after `/he import coreprotect` (303× smaller, imported in 17.5 s) |
| Several servers, one database | One writer only | Any number of writers, plus sharding |
| Network rollbacks | No | `s:<server>` or `s:#network` |
| Newest events in lookups | Misses the last 0.5 s | Always included |
| Database outage | Queued events lost on a crash or restart | Kept on disk within seconds, stored once the database is back |
| Timestamps | 32-bit, overflow in 2038 | 64-bit, good until 2094 |

The ratio depends on your history: that database was 35 minutes of mass edits, which packs best. On a real
server's 1.4 billion events over 59 days, Hawkeye stores 1.085 bytes per event. Lookups, rollbacks and
restores read the compressed data directly. How storage works is in [docs/architecture.md](docs/architecture.md).

## ► Performance

Every figure below comes from an opt-in benchmark in the test sources ([how to run them](#running-the-benchmarks)).
**Before** is the build before the December 2026 performance work (commit `3104049`, after 26.4). Each figure is
the median of three runs, alternating the two builds on the same shared host. A difference within about 20% is
noise there. The work after commit `28f74bb` has [tables of its own](docs/benchmarks/README.md), which also show
what got slower.

### ➥ On the server thread

What capturing an event costs the tick (`CaptureBenchmark`).

| Work | Before | Now |
|---|---:|---:|
| Breaking a block | 86.0 µs | **7.6 µs** |
| An explosion, per block | 26.4 µs | **4.1 µs** |
| A hopper move with 50 chests open (hoppers not logged) | 1,686 ns | **122 ns** |
| A logged hopper move of an item with meta | 67.0 µs | **35.0 µs** |
| Breaking a chest holding 27 items | 469 µs | **323 µs** |
| Rolling back a block | 7.4 µs | **1.0 µs** |

These run on MockBukkit, whose world is slower than Paper's, so the figures compare builds rather than giving
Paper's own costs. The stored data is byte-for-byte the same on both builds.

### ➥ Lookups and rollbacks

| Work | Before | Now |
|---|---:|---:|
| An oldest-first page of 1,000 over every event | 414 ms | **44 ms** |
| An oldest-first page of 1,000 block breaks | 125 ms | **43 ms** |
| Planning a rollback of two hours of a server (111,658 events) | 2,967 ms | **1,098 ms** |
| Planning a rollback of one player's 3,358 events | 210 ms | **109 ms** |
| Packing 262,144 events into compressed segments | 9.7 s | **6.8 s** |
| Reading a segment's shared columns | 12.6 ms | **5.7 ms** |

Measured with `ArchiveReadBenchmark`, `RollbackPlanBenchmark` and `SegmentCodecBenchmark`. Small lookups, such as one
block's history, take 10-40 ms, mostly SQL, and did not change.

### ➥ Storage

New archive segments use format 3. To compare the formats, real segments were decoded and packed again by each
build (`SegmentRepackBenchmark`):

| | Replay server, 5.2 M events | Item-heavy server, 1 M events |
|---|---:|---:|
| Bytes per event | 1.188 → **1.069** (−10%) | 15.08 → **12.94** (−14%) |
| Reading every row | 2,372 → **2,233 ms** | 2,365 → **2,179 ms** |
| Finding a busy block's events | 24 → **14 ms** | 8.0 → **7.7 ms** |
| Finding one player's actions of one kind | 152 → **90 ms** | 65 → **36 ms** |

Segments written in format 2 stay as they are and remain readable. A purge that rewrites one writes it in
format 3.

### ➥ Under load

How the writer copes with a slow or missing database (`WriterOutageBenchmark`, `ArchiveLockBenchmark`, SQLite).

| | Before | Now |
|---|---:|---:|
| Writer CPU while the database is unreachable | 909 ms/s | **2 ms/s**, with new events kept on disk |
| Write attempts while every insert fails | 14,233/s | **0.5/s** |
| Longest event write while a purge rewrites the archive | 15.5 s | **0.5 s** |
| Event writes failing with `SQLITE_BUSY` during that purge | 2-8 a run | **0** |
| 99th percentile event write while the place index catches up | 4.4 s | **85 ms** |
| Longest event write during four lookups at once | 3,990 ms | **247 ms** |

### ➥ Running the benchmarks

A normal build leaves every benchmark out. To run one, set its variable and name its class:

```bash
HAWKEYE_BENCH_CAPTURE=build/capture.txt ./gradlew test --tests '*CaptureBenchmark' --rerun
```

| Benchmark | Variable | Measures |
|---|---|---|
| `CaptureBenchmark` | `HAWKEYE_BENCH_CAPTURE=<report file>` | capture and rollback cost on the server thread |
| `SegmentCodecBenchmark` | `HAWKEYE_BENCH_SEGMENT=<folder>` | numbering, packing, decoding and matching 262,144 events |
| `ArchiveReadBenchmark`, then `RollbackPlanBenchmark` | `HAWKEYE_BENCH_ARCHIVE=<folder>` | lookups, pages, counts and rollback planning on SQLite |
| `SegmentRepackBenchmark` | `HAWKEYE_BENCH_REPACK=<hawkeye.db>` | the bytes and speed of a real database's segments |
| `WriterOutageBenchmark` | `HAWKEYE_BENCH_WRITER=<report file>` | the writer while the database is down or failing |
| `ArchiveLockBenchmark` | `HAWKEYE_BENCH_LOCKS=<folder>` | event writes during a purge, an index catch-up and lookups |
| `ItemTextBenchmark`, `ItemSearchBenchmark` | `HAWKEYE_BENCH_DIR`, `HAWKEYE_BENCH_ITEM_DB` | item name and lore searches |
| `TextIndexPackBenchmark` | `HAWKEYE_BENCH_TEXT_PACK=<folder>` | the memory and time of adding a packed segment to a large item name index |
| `ImportBenchmark` | `HAWKEYE_BENCH_COREPROTECT=<database.db>` | a CoreProtect import |

`./gradlew benchmarkSmoke` runs them all on tiny data, only to see that they work.

Each benchmark's setup, and every result with the conditions it was measured under, is in
[docs/knowledge/README.md](docs/knowledge/README.md).

## ► Getting started

**Requirements**

- Paper 1.21.1 to 1.21.11, 26.1.2, 26.3, 26.4 or 26.4.1, or Folia up to 26.3 (Folia has no 26.4 build yet), on
  the Java your server needs (21 for 1.21.x, 25 for 26.x).
- On Minecraft 26.4, a Hawkeye build newer than release 26.4, which has no commands there.
- Nothing else for a single server: the default database is an SQLite file in the plugin folder.
- MySQL 8+, MariaDB 10.6+ or PostgreSQL 13+ to share a database between servers. Redis is optional.

**Install**

1. Put `Hawkeye-<version>.jar` in `plugins/` and start the server. On first start Paper downloads Hawkeye's
   libraries, and Hawkeye writes `config.yml`, `messages.yml` and `commands.yml` with every option commented.
2. Coming from CoreProtect? Run `/he import coreprotect` ([details](#importing-from-coreprotect)).
3. Try it: `/he i` and click a block, or `/he lookup u:Alex t:2h`.

## ► Commands

The root command is `/hawkeye`, alias `/he`. Aliases in brackets can be changed in
[`commands.yml`](#command-aliases).

| Command | Permission | What it does |
|---|---|---|
| `/he`, `/he help` | `hawkeye.help` | Version and command overview |
| `/he inspect` (`i`) | `hawkeye.inspect` | Toggles the [inspector](#inspector) |
| `/he lookup <parameters>` (`l`) | `hawkeye.lookup` | Searches the history, newest first (`#oldest` for oldest first) |
| `/he near [radius]` | `hawkeye.lookup` | What happened around you |
| `/he page <page>` | `hawkeye.lookup` | Another page of the last lookup or inspection |
| `/he tp <world> <x> <y> <z>` | `hawkeye.teleport` | Local teleport. Result clicks can use a [network command](docs/multi-instance.md) |
| `/he give <event> [server]` | `hawkeye.give` | Gives you the item of a result (click its `[give]` button to run it) |
| `/he rollback <parameters>` (`rb`) | `hawkeye.rollback` | Undoes changes; add `#preview` to see them first |
| `/he restore <parameters>` (`rs`) | `hawkeye.rollback` | Redoes rolled-back changes (never entities) |
| `/he confirm` | `hawkeye.rollback` | Runs a rollback or restore that asked you to confirm it |
| `/he apply`, `/he cancel` | `hawkeye.rollback` | Applies or cancels your preview |
| `/he undo` | `hawkeye.rollback` | Reverts your last rollback or restore (never entities) |
| `/he purge t:<age> [r:#world] [w:<worlds>]` | `hawkeye.purge` | Deletes data older than the age |
| `/he import coreprotect [source]` | `hawkeye.import` | Imports a CoreProtect database |
| `/he import status`, `/he import cancel` | `hawkeye.import` | Shows or stops the running import |
| `/he dev generate <count> [days]` | `hawkeye.dev` | [Dev mode](#dev-mode) only: writes generated fake history |
| `/he dev status`, `/he dev cancel` | `hawkeye.dev` | Shows or stops the running generation |
| `/he status` | `hawkeye.admin` | Queue, writer and database health; the database's error, since when and how many events wait while they cannot be saved; on SQLite the file size and its free pages; the age of the oldest event waiting to be archived, the last successful archiving run and, when runs fail, how many in a row and the last error (`messages.yml` `status.status-database`, `status-archiving`, `status-archiving-failed`) |
| `/he network` | `hawkeye.network` | Every server on the network and its heartbeat |
| `/he reload` | `hawkeye.admin` | Reloads `config.yml` and `messages.yml`; the new values are active once the reply arrives |
| `/he errors` | `hawkeye.errors` | Lists the [error and crash files](#error-and-crash-files) waiting for review |
| `/he errors reviewed` | `hawkeye.errors` | Marks them reviewed (moves them to `reviewed/`) |
| `/he settings` | `hawkeye.settings` | Edits the [global settings](#global-settings) every server on the database shares (a dialog) |

All permissions default to operators, and `hawkeye.*` grants them all. `s:` in any command also needs
`hawkeye.network`. Players with `hawkeye.errors` are also told on join when error or crash files wait,
and players with `hawkeye.disk` when the [disk of the database](#-disk-space) fills up.
`hawkeye.settings` edits settings every server on the database uses: give it to administrators only.

### ➥ Inspector

With `/he inspect` on:

- **Left-click** a block to see its history (the block isn't broken).
- **Right-click** a container, lectern, jukebox, bookshelf, pot or shelf to see its transactions. Either half of a
  double chest shows those of both.
- **Right-click** any other block to see the block in front of the clicked face.
- **Right-click** with a block in hand to see the spot it would fill (nothing is placed).

## ► Parameters

Lookups, rollbacks, restores and purges take the same parameters as CoreProtect.

| Parameter | Meaning | Examples |
|---|---|---|
| `u:` | Players (Bedrock players with their Floodgate prefix), or sources with `#` | `u:Alex,Steve`, `u:*Alex`, `u:#tnt` |
| `t:` | How far back, or between two ages | `t:2h`, `t:3d12h`, `t:1h-2d` |
| `r:` | Radius around you (or around coordinates), a world, or everywhere | `r:10`, `r:10x5` (5 up and down), `r:10@100,64,-20`, `r:#world_nether`, `r:all` (or `r:#global`) |
| `at:` | One block | `at:100,64,-20` |
| `box:` | A box between two corners | `box:0,0,0,50,100,50` |
| `cr:` | Whole chunks around you or `at:` (0 is your chunk), full height | `cr:2` |
| `w:` | Only these worlds | `w:world_nether`, `w:world,world_the_end` |
| `a:` | Actions ([list below](#actions)); `!` leaves one out | `a:-block`, `a:+container`, `a:kill`, `a:!chat,!command` |
| `i:` | Only these blocks, items or entities | `i:diamond_ore,chest` |
| `e:` | Except these types or players | `e:stone,Steve` |
| `s:` | Other servers | `s:creative`, `s:#network` |
| `name:` | Items whose name contains a text | `name:excalibur`, `name:"King's Blade"`, `name:frost,ice` |
| `lore:` | Items with a lore line containing a text | `lore:soulbound`, `lore:"crafted by alex"` |
| `ench:` | Items with an enchantment, at a level | `ench:mending`, `ench:sharpness=5`, `ench:efficiency>=4`, `ench:unbreaking<=2` |
| `data:` | Items whose custom data (`minecraft:custom_data`) has a key or value containing a text | `data:vote_key`, `data:"tier 3"` |
| `custom:` | Items with (`yes`) or without (`no`) a name, lore, enchantment or custom data | `custom:no` |
| `ct:` | Container transactions in these container blocks | `ct:chest`, `ct:barrel,shulker_box` |
| `text:` | Chat and commands containing a text, or matching `/regex/` | `text:griefer`, `text:"good game"`, `text:/^\/tp\b/` |
| `#preview` | Show a rollback or restore to you only | |
| `#count` | Count matches instead of listing them (`#sum` works too). Lookups only: a rollback or restore with it is refused | |
| `#oldest` | List oldest first (`#asc` works too) | |
| `#worldedit` | Your WorldEdit or FastAsyncWorldEdit selection is the area (`#we` works too) | |

#### › Actions

`+` means added or placed, `-` removed or broken; without a sign, both.

| Group | Actions |
|---|---|
| Blocks | `block`, `+block`, `-block`, `change`, `sign`, `click`, `grow` |
| Containers, with ender chests and plugin inventories | `container`, `+container`, `-container` |
| Only ender chests and plugin inventories | `virtual`, `+virtual`, `-virtual`, `enderchest`, `vault` |
| Items | `item`, `+item`, `-item`, `craft`, `throw`, `trade` |
| Entities | `kill`, `entity`, `+entity`, `-entity`, `spawn` |
| Players | `chat`, `command`, `book`, `gamemode`, `session`, `+session`, `-session` |
| Inventory snapshots | `snapshot`, `join-snapshot`, `quit-snapshot`, `teleport-snapshot`, `death-snapshot` |

CoreProtect's names (`broke`, `placed`, `login`, `drops`, a leading `#`) work too.

#### › Good to know

- A lookup without `r:` searches every world of this server.
- `w:` narrows any search to its worlds: `/he lookup u:Alex w:world_nether,world_the_end t:1d`. Without `r:` it
  searches those whole worlds; with `r:10` or `r:#<world>` the area must lie in one of them (`r:10` in another
  world is refused rather than finding nothing). `w:` names the area, so a rollback with it never uses
  `rollback.default-radius` and never asks for `/he confirm`.
- Rollbacks and restores **need a `t:`**, but never an `r:`. Without `r:` they cover every world of this
  server when you name players (`/he rollback u:Griefer t:1d`). A player who gives neither `r:` nor `u:`
  gets `rollback.default-radius` (10) around them, and is told so; add `r:all` for everything.
- A rollback or restore with neither `r:` nor `u:` that would cover every world (from the console or a
  command block, with `s:`, or with `rollback.default-radius: 0`) asks first and runs on `/he confirm`
  within `rollback.confirm-seconds` (60). Your next rollback or restore drops the question. With `r:all`
  or `#preview` there is no question.
- A purge takes exactly one `t:<age>` and optionally `r:#world` or `w:<worlds>`; any other parameter is refused. In game it can only delete data older
  than `purge.player-minimum-days`.
- Blame follows the cause: TNT a player lit and arrows they shot count as theirs, so
  `/he rollback u:Griefer t:1h` also undoes their TNT damage.
- Pages stay stable while new events arrive, and `/he page` works for `lookup.session-minutes`. On very
  large results the first page shows totals like `160+`; the exact count runs in the background, and the next
  pages show it. A line under such a page says what the `+` means.
- Hover an item in the results to see its name and enchantments, and click a written book to read it.
- Players with `hawkeye.give` get a `[give]` button after every item a result moved (dropped, picked up, crafted,
  thrown, broken, traded, put into or taken out of a container). Clicking it runs `/he give <event> <server>` and
  gives them that stack again, with its name, enchantments and every other component: up to a full inventory,
  and what does not fit drops at their feet. An event of another server of the network (one outside this
  server's world scope) also needs `hawkeye.network`; imported history does not.
  `messages.yml` `lookup.item-give` is the button (empty for none).
- `name:` and `lore:` match any part of the text, ignoring case, colours, gradients and `§` codes, in the item
  of an item or container event, a broken container's contents, a player inventory snapshot and the items inside
  shulker boxes, bundles and crossbows. Quote a text with spaces or commas; `name:a,b` finds either. With both,
  one item must match both. Combine them with anything else: `/he lookup name:excalibur a:-container t:3d` is
  who took it out of a chest, `/he rollback name:"Event Crown" u:Griefer t:1d` puts those items back. Texts of at
  least three letters use the item text index; shorter ones read every item. After an update from a version
  without item searches, the archiver indexes older history in the background; searches are complete meanwhile,
  only slower.
- `ench:`, `data:` and `custom:` search the same items as `name:` and `lore:`, and every part must hold for one
  item: `/he lookup name:excalibur ench:sharpness>=5` finds an Excalibur with Sharpness V, not an Excalibur next to
  a sharp sword. `ench:` also reads an enchanted book's stored enchantments; several `ench:` values find any of
  them. `custom:no` finds plain stacks, including those stored without a copy (a box or bundle counts as plain
  only when everything in it is; an imported CoreProtect item whose metadata could not be read counts as plain), and only reads item moves; it cannot be combined with the other item
  parameters. These read every candidate item, without the text index.
- `text:` searches chat and command lines (it reads only `chat` and `command` actions), ignoring case, and
  colours too except in a `/regex/`. Quote a phrase with spaces; `text:a,b` finds either. Between slashes it is a case-insensitive regular
  expression in [RE2 syntax](https://github.com/google/re2/wiki/Syntax) (quote it when it holds spaces), which
  always runs in time linear in the line; it has no lookaround or backreferences. A pattern that does not compile
  or is longer than 256 characters is refused.
  Commands listed in `logging.redacted-commands` are stored without their arguments, so their arguments cannot be
  found. `text:` cannot be combined with item parameters.
- `ct:` names the block the items went into or came out of; `i:` stays the item that moved, and `b:` stays an
  alias of `i:`. Only container transactions recorded by this version carry their container type: older and
  imported (CoreProtect) history, and containers that are entities (chest minecarts, chested animals, item
  frames, armour stands) have none, so `ct:` never matches them. Ender chests and plugin inventories are `virtual`
  actions, not containers.
- Coordinates go in the sender's world, or the one world of `w:` (give `r:N@` or `at:`, not both); the console needs that `w:`
  (`/he lookup at:10,64,-5 w:world`). `r:`, `box:`, `cr:` and `#worldedit` are kept to `lookup.max-radius`
  (`rollback.max-radius` for a rollback or restore) like `r:` (a side of at most twice the radius plus one), any height. `#worldedit` needs WorldEdit or
  FastAsyncWorldEdit installed (optional) and a cuboid selection. Only one kind of area at a time, and none with
  `s:`.
- `a:!<action>` leaves actions out: `a:!chat,!command` is everything but chat and commands, `a:container,!+container`
  only withdrawals; `a:-block` still means block breaks. A search whose parameters leave no action (`text:hi a:-block`) is
  refused rather than widened.
- `#oldest` pages from the first event on, and its pages stay stable too; new events land on the last page.
- Experimental, off by default: with `experimental.dialog-lookup: true`, players get `/he lookup` and `/he near`
  as a dialog with the same lines (hover them, click a location to teleport, click a book to read it), Previous
  and Next buttons, and a Filters form with one field per parameter (worlds, item name and lore included) and an "Other parameters"
  field that keeps `text:`, `ench:`, `ct:`, areas, `#oldest` and the rest. The console, the inspector and `/he page`
  keep using chat. It needs Paper 1.21.7 or newer and a 1.21.6 or newer client.

## ► What is recorded

Every category has a switch under `logging` in `config.yml`; everything except hoppers and
`crop-growth-stages` is on by default.
Changes without an obvious cause are blamed on whoever caused them: TNT lit by redstone on the player who
placed it, a wither on its builder, flowing lava on whoever poured it, a torch that falls off a wall on
whoever broke the wall.

| Category | Details |
|---|---|
| Blocks | Breaks and places (with container contents, sign text and style, spawner mobs, head owners, banner patterns, names and plugin data), multi-block places, buckets and waterlogging |
| Attached blocks | Torches, signs, rails, redstone, flowers and anything else that falls when its support goes |
| Explosions | Every destroyed block, blamed on the player who lit, placed, clicked or hit the cause, else the entity (`#creeper`) |
| Fire, fluids, pistons | Burning, lighting, water and lava flow, stone and obsidian forming, sponges, pistons |
| WorldEdit, FastAsyncWorldEdit | Every block an edit, paste, brush, undo or redo changes, with what the old and new block hold, under the player who made it, else `#worldedit` (`worldedit`) |
| Natural | Leaf decay, melting, snow and ice, grass/vine/sculk spread, tree and mushroom growth, portals, cauldrons |
| Crop growth | Ripe crops and newly grown blocks as one `#growth` event (`crop-growth-stages` records every stage) |
| Signs | Edits with the text before and after, per side |
| Interactions | Doors, trapdoors, gates, levers, buttons, repeaters, comparators, note blocks, daylight detectors, berries and more |
| Containers | Chests and other containers, minecarts, chest boats, pack animals, jukeboxes, bookshelves, pots, shelves, lecterns, item frames, armour stands |
| Ender chests and plugin inventories | Ender chests, `/invsee` views and plugin storage such as vaults and backpacks (`virtual-containers`) |
| Dispensers and hoppers | Blocks and liquids a dispenser places or picks up; hopper transfers (off by default, high volume) |
| Entities | Placed, spawned, destroyed and killed entities, bucketed mobs, built golems and withers |
| Entity changes | Endermen, falling blocks, withers, ravagers and silverfish changing blocks, trampled farmland, turtle eggs |
| Entity interactions | Shearing, naming, leashing, taming, dyeing |
| Items | Drops, death drops, pickups, crafting, thrown and shot items, broken tools, villager trades |
| Chat and commands | Chat, player, sign, console and RCON commands (`redacted-commands` are stored without arguments), books |
| Sessions | Joins, quits with the kick reason, game mode changes |
| Inventory snapshots | A player's whole inventory when they join, leave, teleport and die |

**What a rollback reverses:** blocks, sign text, container items, item frame and armour stand items, killed and
destroyed entities (respawned, except players), and placed entities (removed). Everything else is history only.

**What it refuses to do:** create or lose items. While the newest events cannot be saved (a full disk, a locked
database), no rollback, restore, preview or undo runs, because it would miss them. Rollbacks and restores on a server run one after the other, an
applied preview skips what someone else rolled back in the meantime, and `/he undo` reverses only what your last
one changed. When a container is full, or the items to take out are gone, those events stay as they were and the
reply lists the places. Run the same command again once there is room. After an undo, use `/he restore` with the
same parameters for that: a second `/he undo` reverses the undo. The few cases it cannot tell apart are listed
under [known limits](docs/knowledge/rollback.md#known-limits).

## ► Configuration

`plugins/Hawkeye/` holds `config.yml`, `messages.yml` and `commands.yml`. New options are added to an
existing file on start and on `/he reload`. A reload that finds a mistake in a file keeps the previous
configuration. A start that finds one uses the defaults of all three files, SQLite included, until the file is
fixed: check the log after editing `storage`. `/he reload` applies everything except `server`, `storage`,
`writer`, `network` and `commands.yml`, which need a restart (the reply tells you), and
`archive.interval-minutes`, which needs one too.

The files are read in the background, so a slow disk does not stop the game. Wait for the reply before you edit a file
again or run a command that needs the new values. RCON cannot be answered later: it is told that the reload started, and
the server log says how it went.

| Section | Highlights |
|---|---|
| `server` | `name` (unique across the network), `world-scope` (one logical world namespace) |
| `storage` | `type` (`SQLITE`, `MYSQL`, `MARIADB`, `POSTGRESQL`), connection, `parameters`, `table-prefix`, `pool-size`, `disk-query` (see [Disk space](#-disk-space)) |
| `writer` | `flush-interval-millis` (500), `batch-size`, `queue-capacity`, `max-spool-megabytes` (10240; events of a database outage on disk), `shutdown-timeout-seconds` |
| `logging` | One switch per category, `hopper-merge-seconds` (60), `crop-growth-stages`, `liquid-tracking`, `attached-blocks`, `disabled-worlds`, `redacted-commands` |
| `lookup` | `page-size`, `near-radius`, `max-radius`, session and timeout limits, `background-counts` (2), `teleport-command` (blank) |
| `rollback` | `default-radius`, `max-radius`, `blocks-per-tick`, `concurrent-chunks`, `max-events`, preview expiry, `confirm-seconds` |
| `purge` | `retention-days` (0 keeps everything), `player-minimum-days` |
| `network` | `bus` (`NONE` or `REDIS`), `redis-uri`, `poll-interval-seconds`, `shards`, `zones` |
| `archive` | `enabled`, `segment-events` (262144), `settle-seconds` (60), `after-hours` (24), `interval-minutes` (1), `reclaim-space` (true: SQLite gives the space of archived events back to the file system) |
| `error-reports` | `webhook-url` (a Discord webhook, empty for none), `webhook-errors`, `webhook-crashes`, `join-notice` |
| `disk-monitor` | `enabled` (true), `warn-percent` (90), `forecast-hours` (72), `interval-minutes` (5), `reminder-hours` (12), `webhook-url`: warns before the database's disk is full; see [Disk space](#-disk-space) |
| `experimental` | `dialog-lookup`: lookups as a dialog (off by default) |
| `dev-mode` | `enabled`: for developing Hawkeye only, off by default; see [Dev mode](#dev-mode) |
| `global-settings` | `enabled` (off), `poll-seconds` (5): share the sections above and `commands.yml` through the database; see [Global settings](#global-settings) |
| `auto-update` | Off by default. Downloads newer Hawkeye jars for the next restart; see [Automatic updates](#-automatic-updates) |
| `auto-update-type` | `release` (default) or `dev` |

Every player-facing message is a MiniMessage template in `messages.yml`.

### ➥ Database address and credentials

The address and credentials come from environment variables by default: `storage.host`, `storage.username` and
`storage.password` are `${HAWKEYE_DB_HOST}`, `${HAWKEYE_DB_USERNAME}` and `${HAWKEYE_DB_PASSWORD}`, so MySQL,
MariaDB or PostgreSQL only need those three variables set (SQLite needs none). Write a host in `storage.host` to
do without `HAWKEYE_DB_HOST`. Give each shard its own host (`'${HAWKEYE_SHARD_EU_HOST}'`): a shard without one
reads `HAWKEYE_DB_HOST` as well.

The wiki shows [how to set up a database server](https://ericlmao.github.io/hawkeye/admin/database-server/) on another
machine, from its installation to an encrypted connection.

- The host may carry the port: `HAWKEYE_DB_HOST=db.myserver.com:3306` (IPv6: `[::1]:5432`).
- `storage.port` stays `0` (the port in the host, else 3306 or 5432); set it to a number or to
  `'${HAWKEYE_DB_PORT}'` to read the port on its own (set but empty means `0`). A port in the host and a
  different one in `port` is an error.
- `${NAME}` works anywhere in `host`, `port`, `username`, `password`, `parameters` (in `storage` and each shard)
  and `network.redis-uri`, e.g. `redis://:${HAWKEYE_REDIS_PASSWORD}@localhost:6379`. Quote it in YAML
  (`host: '${HAWKEYE_DB_HOST}'`).
- A value without `${...}` is used as written, so a plain password still works.
- A variable that isn't set fails the load with its name in the error.
- Credentials are never logged or shown; driver errors that would quote them show `<redacted>`.

### ➥ Command aliases

`commands.yml` holds the extra names for `/hawkeye` and its subcommands:

```yaml
root-aliases: [he]       # add co to keep typing /co i, /co l u:Alex, /co rb ...
subcommand-aliases:
  inspect: [i]
  lookup: [l]
  rollback: [rb]
  restore: [rs]
```

An alias needs the same permission as its command, takes a restart, and may use up to 32 of `a-z`, `0-9`,
`_` and `-`. A `/co` alias is only reliable once CoreProtect itself is removed.

### ➥ Global settings

Servers that share a MySQL, MariaDB or PostgreSQL database can share their settings too. With
`global-settings.enabled: true` in `config.yml` (and `/he reload`), the `logging`, `lookup`, `rollback`, `purge`,
`archive`, `error-reports`, `disk-monitor`, `experimental` and `dev-mode` sections and all of `commands.yml` come from the
database table `<prefix>setting` instead of the files; `server`, `storage`, `writer`, `network`,
`global-settings`, `auto-update` and `auto-update-type` stay per server. Turn it on in every server's `config.yml`.

- The first server to turn it on fills the table from its own files. A key a later update adds joins with the
  value of the first server's file that has it.
- `/he settings` (`hawkeye.settings`) opens the editor, a dialog with one button per section (its tooltip says
  what is in it) and a field per key: a checkbox for a switch, a slider for a number with a fixed range
  (`lookup.page-size`, `lookup.background-counts`, `rollback.concurrent-chunks`, `disk-monitor.warn-percent`), a text box for text and any other
  number, one box per entry for a list (empty a box to remove the entry, fill the last, empty one to add), and one
  box per subcommand for `commands.subcommand-aliases`, including those with no aliases yet (several aliases
  separated by commas; an empty box is the same as no aliases). Save writes only the
  fields you changed, after checking them as a reload would: a value
  that would be refused in the file is refused here, with the same reason. While a key of the table cannot be
  used, the editor says which one and marks it: Save in its section writes the value shown (the one in use; a
  hidden webhook URL must be typed again). Other keys can still be saved meanwhile, but the table applies, saves
  included, only once every key in it can be used. The editor needs Paper 1.21.7 or newer
  and a 1.21.6 or newer client.
- Every server reads the table every `global-settings.poll-seconds` (5) and applies a change at once, as
  `/he reload` would; `commands.yml` keys apply after a restart. Values in the table that cannot be used (edited
  by hand) are logged once and the previous settings stay.
- The last values read are kept in `plugins/Hawkeye/global-settings-cache.yml`, so a server starts with them
  (its command aliases included) before the database answers.
- `error-reports.webhook-url` and `disk-monitor.webhook-url` are shown as `(hidden)` unless empty or a `${NAME}` reference; keep the
  token in an environment variable, which every server resolves on its own. A server that lacks a variable the
  table names refuses the whole table (logged) and keeps its previous settings, so set it on every server.
- Turning it off (and `/he reload`) brings back the files' values. On SQLite the switch is ignored with a warning.

### ➥ Automatic updates

Hawkeye can download its own updates. This is off until you turn it on:

```yaml
auto-update: true
auto-update-type: release
```

At startup and every 30 minutes Hawkeye compares the newest published build with the running one. A newer jar goes to
`plugins/update`, and the server installs it at its next restart. The same or an older build is never downloaded, and
nothing changes while the server runs. `/he reload` applies both keys within a minute.

**Use it at your own risk.** Your server then runs new code that nobody on your team has looked at: a faulty version, or
one from a stolen account or a hacked build server, reaches you as well. The SHA-256 comes from the same place as the
jar, so it finds damaged downloads, not an attacker. The wiki says
[what you gain and what you risk](https://ericlmao.github.io/hawkeye/admin/automatic-updates/).

| `auto-update-type` | What it downloads |
|---|---|
| `release` | The latest [GitHub release](https://github.com/ericlmao/hawkeye/releases), never a pre-release |
| `dev` | The latest build of `main` on [Jenkins](https://ci.moonrise.gg/job/hawkeye/job/main/) that passed its tests. For test servers |

- Upper and lower case do not matter in `auto-update-type`.
- A download is checked against the published SHA-256 first. A build that needs a newer Minecraft or Java than the
  server has is skipped, and the console says so.
- When you turn updates off or change the type and run `/he reload`, Hawkeye takes a jar it downloaded back out of
  `plugins/update`. If you edit the file without a reload, stop the server and then delete the jar yourself.
- When you switch from `dev` to `release`, the running development build stays until a release with later code is out.
- Before you install a jar by hand, delete any Hawkeye jar in `plugins/update`. The server installs that one over yours,
  even when it is older.
- A new version replaces any Hawkeye jar in `plugins/update`, also one you put there. To install your own that way,
  turn `auto-update` off and run `/he reload` first.
- An update can upgrade the database, and an older Hawkeye then refuses it. Keep backups. If servers share a
  database, leave updates off and update them by hand, all together: the first one with the new version can upgrade the
  database for all.
- Nothing is downloaded when `settings.update-folder` in `bukkit.yml` is empty or the plugins folder itself.

## ► Error and crash files

Hawkeye shows each warning or error **once** in the console, as one line without the stack trace that
names the file holding the details:

```
[14:03:05 ERROR]: [gg.moonrise.hawkeye.core.queue.event.EventWriter] The writer loop failed (attempt 1), retrying: SQLException: database is locked (details in plugins/Hawkeye/errors/Error-2026-11-25-14-03.txt)
```

The stack trace and every repeat go only to that file, so a database that is down or a listener that fails
on every event no longer floods the console or `logs/latest.log`.

| File | Holds |
|---|---|
| `plugins/Hawkeye/errors/Error-<year>-<month>-<day>-<hour>-<minute>.txt` | Warnings and errors while Hawkeye runs |
| `plugins/Hawkeye/crash/Crash-<year>-<month>-<day>-<hour>-<minute>.txt` | Hawkeye could not load or enable, or one of its threads stopped |

- Every file starts with the Minecraft version, the server type (Paper, Folia, Purpur, Leaf, ...), Java and
  the plugin list: attach it when you report a problem.
- Problems first seen in the same minute share a file. Repeats go into the file of the first one: one line
  each for the first 100, then one line a minute that counts them.
- "Once" means once per server start. A Hawkeye that cannot start writes a crash file, prints one line and
  disables itself.

### ➥ Review

Players with `hawkeye.errors` (operators by default) see on join how many files wait, for example
`2 crash report(s) and 1 error report(s) wait to be reviewed: /hawkeye errors`. `/he errors` lists them with
the first problem of each, and `/he errors reviewed` moves them to `errors/reviewed/` and `crash/reviewed/`.
Repeats of a reviewed problem go to its reviewed file; only a new problem waits again. Set
`error-reports.join-notice: false` to turn the notice off.

### ➥ Discord webhook

```yaml
error-reports:
  webhook-url: '${HAWKEYE_WEBHOOK_URL}'   # or the URL itself; empty for none
  webhook-errors: true
  webhook-crashes: true
```

The first time of every problem (never its repeats) is posted to the channel with its file attached. The URL
holds the webhook's token: keep it in an environment variable, Hawkeye never logs it. Mentions are off, so
text from the game cannot ping anyone. A failed start is posted too, and `/he reload` applies a change at
once.

## ► Disk space

Hawkeye watches the disk its home database is on and tells players with `hawkeye.disk` (operators by default) in chat,
and on join, before it is full:

- at `disk-monitor.warn-percent` (90) percent, for every further 2 percent, and every `reminder-hours` (12);
- earlier, when it will be full within `forecast-hours` (72) at the rate it fills up. A forecast reaches three times as
  far as the history behind it, which `plugins/Hawkeye/disk-history.txt` keeps across restarts;
- when there is space again.

`disk-monitor.webhook-url` posts the same to a Discord channel (one server per database does). `/he status` always shows
the disk: `Database disk (/var/lib/mysql): 62.4% used, 188.0 GB of 500.0 GB free, +1.2 GB a day, full in about 22w2d`.

| Database | How Hawkeye measures its disk |
|---|---|
| SQLite | The file system of the file. In a container this is the machine's disk, not a panel's disk limit |
| MariaDB | Its `DISKS` plugin, which needs the `FILE` privilege; a view with `disk-query` does without |
| PostgreSQL | The `system_stats` extension (`monitor_system_stats` and `pg_read_all_settings`), or `disk-query` |
| MySQL | Has no figure of its own: `disk-query` |
| Any of them on this machine | Its data folder, with no setup (PostgreSQL: `pg_read_all_settings`) |

`storage.disk-query` is a query whose first row gives the size and the free bytes of the disk. The
[wiki](https://ericlmao.github.io/hawkeye/admin/disk/) has one for each engine and for rented databases. Hawkeye never
runs a program on the database server by itself. When the disk is not known, `/he status` and one console line say why.

## ► Running several servers

1. **One shared database.** Point every server's `storage` at the same MySQL, MariaDB or PostgreSQL
   database with the same `table-prefix`, and give each a unique `server.name`. Each server sees the
   others' events within one flush (what hoppers move: up to `logging.hopper-merge-seconds` later). `/he lookup s:#network u:Alex` searches everywhere;
   `/he rollback s:#network u:Alex t:1h` rolls Alex back everywhere.
2. **Shards (optional).** Split a large network over several databases: each server writes to its own
   `storage` and lists the others under `network.shards`. Network lookups read every shard in parallel.
   Keep every `server.name` unique across all shards: `s:<server>` and the `[give]` button address a server
   by its name.
3. **Redis (optional).** With `network.bus: REDIS`, network rollbacks start at once. Without it, servers
   poll the database every `network.poll-interval-seconds`.
4. **Shared worlds.** Give instances serving one logical world the same `server.world-scope` and home database.
   A lookup without `s:` then sees all those instances, including imported history. Keep independent copies
   separate even if the seed and the world names match. A network rollback picks one replica per shared scope
   unless you configure separate zones.

For a network with a world split across servers, see the [zone and migration guide](docs/multi-instance.md).
To route coordinate clicks through your existing cross-server command, put this in `config.yml` on each instance
and run `/he reload`.

```yaml
lookup:
  teleport-command: 'tppos {x} {y} {z} {world}'
```

Clicks run as the player, including local results, inspector lines, dialogs and CoreProtect imports. X and Z
are block centres. Use `{server}` for a router that takes the owner explicitly. A command with this placeholder
is unavailable when ownership is unknown. The player needs `hawkeye.teleport` to see configured links and
the router's permission to execute them. Blank keeps the message templates' own clicks.

Automatic purging and archiving run once per database. Use consistent retention and archive settings throughout.

## ► Importing from CoreProtect

```
/he import coreprotect [source]
```

`[source]` is CoreProtect's folder, its `config.yml`, or a `.db`/`.duckdb` file (default
`plugins/CoreProtect`). The import runs in the background while players stay online and reports progress
every 30 seconds; `/he import status` shows it any time.

- **Shared history.** Import once per shared database prefix and world scope. Configure [zones](docs/multi-instance.md)
  to show the correct server on old and new results. Existing imports require no re-import.
- **Any CoreProtect database:** SQLite, MySQL/MariaDB, DuckDB and ClickHouse. The connection comes from
  CoreProtect's `config.yml`, so you never type a password into a command.
- **Read-only.** Your CoreProtect database is never changed, and nothing in Hawkeye is deleted.
- **Cancel and resume.** `/he import cancel` stops after the current batch; run the command again to
  continue, also after a crash.
- **Catch up later.** Run it again after removing CoreProtect and only the new rows come over. No row is
  ever imported twice.
- **Import right after installing Hawkeye.** If both plugins logged the same period, it is stored twice.
- **DuckDB needs CoreProtect disabled.** The other database types can be read while CoreProtect runs.
- **Same Minecraft version.** Import on a server running the version CoreProtect wrote the history on, so
  item data reads back exactly.

<details>
<summary>What comes over and what doesn't</summary>

**Carried over:** block breaks, places and interactions with full block states, container and item
transactions (with names, enchantments and other components), spawner mobs, head owners and skins, banner
patterns, the contents of broken and placed shulker boxes, command-block commands, sign text, kills, entity
spawns, paintings, item frames, armour stands, end crystals, chat, commands, sessions, shearing, leashing,
and which rows CoreProtect had already rolled back.

**Not carried over:** killed entities' data (an imported kill can't be respawned), sign colours, glow and wax,
the username log, rows from before 2025-01-01, and actions Hawkeye has no equivalent for. The final reply
counts every skipped row by reason. CoreProtect does not store everything about a block either: a shulker box's
items have no slots there (they come back from the first slot on), and versions before 23 kept no head skins,
only owners (a player's head shows today's skin, a decorative head none).

**Imported with release 26.4?** That history has plain spawners, heads, banners and shulker boxes, and running the
import again only adds new rows.

**Offline servers:** the DuckDB and ClickHouse drivers are downloaded on first use into
`plugins/Hawkeye/drivers/`. Without internet access, put them there yourself:
`duckdb_jdbc-1.4.5.0.jar` (`org.duckdb:duckdb_jdbc:1.4.5.0`) and `clickhouse-jdbc-0.10.0-all.jar`
(`com.clickhouse:clickhouse-jdbc:0.10.0`, classifier `all`).

</details>

## ► WorldEdit and FastAsyncWorldEdit

Install either one next to Hawkeye; there is nothing to set up. Each changed block is one event (two when a block
that held something is replaced: broken with its contents, then placed), so you look an edit up and roll it back like
anything else: `/he rollback u:Alex t:10m r:#world`. Good to know:

- When edited blocks fill more than half of the write queue (`writer.queue-capacity`), a FastAsyncWorldEdit edit
  continues at the speed the database writes, instead of losing events. Only edits that change blocks wait, not
  `//copy` and not the server, and a queue full of what hoppers move doesn't start a wait. (Before FastAsyncWorldEdit
  2.12.3, or with its `queue.parallel-threads` at 1, `//copy` waits for edited blocks too.) If the database stops
  answering, the edit goes on after five seconds and events that no longer fit are dropped and counted in `/he status`.
- What a mask, a region or a limit refuses isn't recorded, except the contents of a container a FastAsyncWorldEdit
  mask keeps: the edit still puts the pasted contents into it, so that is an event like any other.
- WorldEdit works on the server thread, where Hawkeye never waits. One edit larger than the queue has room for
  (1,000,000 blocks by default) loses the rest, counted the same way. The console says when the queue is full, and
  afterwards how many events weren't logged.
- Entities and biomes an edit pastes or removes aren't recorded.
- With `fast-placement: false` in FastAsyncWorldEdit's `config.yml`, its edits aren't recorded; the console says so.
- Turn it off with `logging.worldedit: false`.

## ► Server versions

One jar runs on every supported version. Everything is recorded in full from 26.3 on; older servers record the
same actions with these differences:

| What | Full from | On older servers |
|---|---|---|
| Mobs released from a bucket by a dispenser | 1.21.4 | Recorded under `#spawn_egg` instead of `#dispenser` |
| Lookup dialog (`experimental.dialog-lookup`) | 1.21.7 | Lookups stay in chat |
| Items on shelves | 1.21.9 | Shelves don't exist |
| Crafted items | 1.21.11 | Counted from the click; a shift-click is an estimate |
| Boats and minecarts destroyed without an attacker | 26.1.2 | Blamed on `#unknown` instead of the cause (`#lava`) |
| Golems and withers built by a player | 26.2 | The used-up pattern blocks aren't recorded as broken |
| Cushions | 26.3 | Cushions don't exist |

Item and entity data are upgraded when a newer server reads them, but an older server can't read data from
a newer one. On a mixed-version network, roll back items and entities on a server at least as new as the
one that recorded them.

## ► API for other plugins

```java
HawkeyeApi hawkeye = Bukkit.getServicesManager().load(HawkeyeApi.class);
hawkeye.logPlacement(Actor.player(player.getUniqueId(), player.getName()), replacedState, placedData);
if (hawkeye.parse("u:Alex t:2h r:10", player.getLocation()) instanceof HawkeyeApi.QueryParse.Parsed parsed) {
    hawkeye.lookup(parsed.query(), 0, 20).thenAccept(events -> { /* newest first */ });
}
```

Record placements, removals, container moves and messages for a player or your own source
(`Actor.source("myplugin")`), and run lookups and counts without blocking. `HawkeyeApi.VERSION` changes on
incompatible changes.

## ► Contributing

```bash
./gradlew build                          # compile, test and check the plugin jar
./gradlew test --tests '<TestClass>'     # one test class
```

The jar lands in `build/libs/`. The test suite has about 700 tests and takes about 2½ minutes (median of
`./gradlew test --rerun`, down from about 5 minutes and 1,324 tests before the December 2026 cleanup). Line coverage
is 90% and branch coverage 82%. Before adding a test, read [docs/testing.md](docs/testing.md): a test has to catch
a bug that no other test catches.

Before changing anything, read:

- [AGENTS.md](AGENTS.md): the rules every change follows.
- [docs/knowledge/README.md](docs/knowledge/README.md): verified project facts, testing against real
  databases, smoke tests, benchmarks and releases.
- [docs/architecture.md](docs/architecture.md): storage format, threading and the multi-server design.
- [CHANGELOG.md](CHANGELOG.md): changes per release.

### ➥ Dev mode

Dev mode is made for developing Hawkeye: experimenting with storage, baking fake data to try lookups,
rollbacks and the archive at scale, and other experiments. It is not meant to be used on any real server, for
any purpose. It is off by default; to turn it on, set this in `config.yml` and run `/he reload` (with
[global settings](#global-settings) on, switch `enabled` in the `dev-mode` section of `/he settings` instead):

```yaml
dev-mode:
  enabled: true
```

`/he dev generate <count> [days]` (permission `hawkeye.dev`) then writes `count` fake events spread over the
last `days` days (30 by default): fake players (one per 2,000 events, 8 to 8,000) joining and quitting with
their inventories, building, mining, using containers, fighting, trading, chatting, teleporting and dying, and
the world growing, flowing and exploding around them, with every kind of action, around each world's spawn (or
around you, in your own world). A progress line arrives every 10 seconds until it is done; `/he dev status`
shows how far it is and `/he dev cancel` stops it after the current batch (so does turning dev mode off).
While dev mode is on, `/he help` lists these commands for anyone with `hawkeye.dev`.

- Each run goes straight into the archive under its own server entry, `<server.name>-dev`, then `-dev-2`, ...
  (a database has at most 1023 entries), so its lines show `(x/y/z/world@<server.name>-dev)`.
- Fake data cannot be removed on its own: purge by time or world, or delete the database.
- A rollback over it runs, but builds a world that never existed.

Found a bug or have an idea? [Open an issue](https://github.com/ericlmao/hawkeye/issues). Hawkeye is free
software under the [GNU General Public License v3.0](LICENSE).
