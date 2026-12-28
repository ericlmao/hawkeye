---
name: java-development
description: >
  Java engineering baseline: imports, dependency injection, code structure, Lombok,
  logging, unit testing, visibility, commands for Paper plugins, null safety, records,
  threading, explicit results, and layered package structure. Use this automatically
  for every task that reads, writes, edits, reviews, refactors, or tests Java source in
  any repository — services, libraries, Paper/Bukkit/Velocity/BungeeCord plugins, bots,
  and test sources alike.
  Load it before writing the first line of Java, not after.
user-invocable: false
---

## Scope and activation

This skill is model-activated, not a slash command. Apply it whenever a task touches
`*.java`, including small edits, generated code, and test sources.

**Project rules win.** If the repository's `CLAUDE.md`, `AGENTS.md`, `docs/knowledge/`,
or a project skill sets a different Java convention, follow the project and treat this
file as the fallback for everything the project leaves unsaid. Some sections below apply
only when the project uses that technology (Spring, Lombok, Paper, Cloud); skip a section
whose stack the project does not use rather than introducing that stack.

When delegating Java work to a subagent, restate the rules that govern the delegated
change in the subagent prompt, or tell the subagent to read
`~/.claude/skills/java-development/SKILL.md` first.

# Java Development

All new and modified Java code must follow these rules. Match existing code only when it
already satisfies this baseline; do not preserve an outdated pattern merely for local
consistency.

# No Inline Imports
Do not use fully qualified class names inline. Always import classes at the top of the
file. The only exception is a genuine name clash between two imported types.

Bad:
```java
public class Example {
    public void doSomething() {
        java.util.List<String> list = new java.util.ArrayList<>();
    }
}
```

Good:
```java
import java.util.ArrayList;
import java.util.List;

public class Example {
    public void doSomething() {
        List<String> list = new ArrayList<>();
    }
}
```

# Dependency Injection
Use constructor injection with `final` fields, preferably generated with Lombok's
`@RequiredArgsConstructor`. In Spring projects, mark beans with a stereotype annotation
(`@Component`, `@Service`, or the project's own meta-annotation if it defines one).
Never use `@Autowired` field injection, never manually construct or register objects the
container already discovers and wires (beans, listeners, commands), and never use static
mutable singletons.

Bad:
```java
@Component
public class Example {
    @Autowired
    private SomeService someService;
}
```

Good:
```java
@Component
@RequiredArgsConstructor
public class Example {
    private final SomeService someService;
}
```

Do not create multiple constructors for container-managed beans, and do not `new` up a
dependency inside a constructor when it can be injected.

Bad:
```java
@Component
public class Example {
    private final SomeService someService;
    private final AnotherService anotherService;

    public Example(SomeService someService) {
        this.someService = someService;
        this.anotherService = new AnotherService();
    }

    public Example(SomeService someService, AnotherService anotherService) {
        this.someService = someService;
        this.anotherService = anotherService;
    }
}
```

Good:
```java
@Component
@RequiredArgsConstructor
public class Example {
    private final SomeService someService;
    private final AnotherService anotherService;
}
```

# Boilerplate Avoidance
Avoid boilerplate code. Use the following practices to reduce boilerplate and improve
code readability.

Before writing a utility at all, check whether it already exists: search the codebase,
its shared modules, and the libraries it already depends on (including whether a newer
release of one of those libraries provides it). If the project has a shared library or
common module, a helper that more than one module needs belongs there, not copied between
modules, and a bug in a shared library is fixed in that library rather than worked around
in a consumer.

## Utility Classes
Use utility classes for common operations instead of duplicating code. Utility classes
live in a `util` package, are `final`, and have a private constructor to prevent
instantiation.

Bad:
```java
public class Example {
    public void doSomething() {
        // Some common operation
    }
}
public class AnotherExample {
    public void doSomethingElse() {
        // Same common operation duplicated
    }
}
```

Good:
```java
public class Example {
    public void doSomething() {
        CommonUtils.commonOperation();
    }
}
public class AnotherExample {
    public void doSomethingElse() {
        CommonUtils.commonOperation();
    }
}
public final class CommonUtils {
    private CommonUtils() {
    }

    public static void commonOperation() {
        // Implementation of the common operation
    }
}
```

## Inheritance and Composition
Favor composition over inheritance. Use interfaces to define common behavior, and
delegate to composed objects rather than extending classes unnecessarily.

Bad:
```java
public class Example extends BaseClass {
    // Some specific behavior
}
public class AnotherExample extends BaseClass {
    // Some other specific behavior
}
```

Good:
```java
public interface CommonBehavior {
    void performAction();
}

@RequiredArgsConstructor
public class Example implements CommonBehavior {
    private final SomeService someService;

    @Override
    public void performAction() {
        someService.doSomething();
    }
}

@RequiredArgsConstructor
public class AnotherExample implements CommonBehavior {
    private final AnotherService anotherService;

    @Override
    public void performAction() {
        anotherService.doSomethingElse();
    }
}
```

## Lombok
When the project uses Lombok, use its annotations to remove hand-written getters,
setters, constructors, and loggers. Do not add Lombok to a project that does not already
use it without asking.

Bad:
```java
public class Example {
    private String name;
    public String getName() {
        return name;
    }
    public void setName(String name) {
        this.name = name;
    }
}
```

Good:
```java
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class Example {
    private String name;
}
```

## Logging

- Use SLF4J / plugin logger with parameterized `{}` placeholders; never `System.out`, `printStackTrace()`, or string concatenation in logs.
- Log at the boundary where an exception is handled (never log-and-rethrow); keep hot paths quiet.
- Full logging rules, logger setup, and examples: [references/logging.md](references/logging.md) (read when adding or reviewing logging).

## Scheduling (Paper and Folia)
On Paper, schedule work tied to an entity or a location on the region-aware schedulers,
not the legacy `BukkitScheduler`, so the code is also correct on Folia. If the project
wraps these in its own scheduler utility, use the wrapper.

Bad:
```java
public class Example {
    public void scheduleTask() {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            player.sendMessage("Hello world!");
        }, 20L); // always the main thread; wrong region on Folia
    }
}
```

Good:
```java
public class Example {
    public void scheduleTask() {
        // Global work not tied to an entity or location
        Bukkit.getGlobalRegionScheduler().run(plugin, task -> Bukkit.broadcast(Component.text("Hello world!")));

        // Runs on the thread that owns this entity; the second callback runs if the
        // entity is removed before the task executes.
        player.getScheduler().run(plugin, task -> player.sendMessage("Hello world!"), () -> {
            // Player left; nothing else needs this message.
        });

        // Work tied to a block or location
        Bukkit.getRegionScheduler().run(plugin, location, task -> location.getBlock().setType(Material.STONE));
    }
}
```

## CompletableFuture Usage

- Never call `.join()` / `.get()` on gameplay/main threads; always supply an explicit executor for blocking I/O and hop back to the region/main thread before touching Bukkit/Paper state.
- Always handle completion errors (`handle`/`whenComplete`/`exceptionally`) so failures are never swallowed.
- Full async patterns, exception handling, and examples: [references/completable-future.md](references/completable-future.md) (read when writing or reviewing async code).

## Hawkeye's layers

In this repository the layers are these packages under `gg.moonrise.hawkeye`.
`ArchitectureTest` encodes exactly this table and fails on a class outside every layer, so a
new top-level package (or a new `core.*` package) goes into a layer there in the same change.

| Layer | Packages | Holds |
|---|---|---|
| Plugin | the root package | `HawkeyePlugin` only; may use any layer |
| Loader | `loader` | `HawkeyePluginLoader` (runtime libraries) |
| Player-facing | `command` (`command.registry`, `command.query`), `listener.<family>`, `ui.<feature>`, `integration.api` (`type`, `indicator` are reserved) | Cloud commands, Bukkit listeners, chat output, the `HawkeyeApi` implementation other plugins call |
| Service | `core.service.<feature>` (`capture`, `dev`, `diagnostic`, `disk`, `give`, `importer`, `inspect`, `lookup`, `network`, `purge`, `query`, `rollback`, `settings`, `status`, `thread`, `update`) | Use cases: recording, imports, fake data (dev mode), lookups, giving a logged item back, rollbacks, purges, network jobs, the disk monitor, status |
| Backend | `core.repository.<table group>`, `core.sql`, `core.storage.<part>`, `core.queue.<part>`, `core.bus`, `core.scheduler`, `core.time`, `core.diagnostic`, `core.update` | Repositories and SQL, the storage engine, the write queue and spool, the cross-server bus, executors, the clock, the error and crash files, published builds and the update folder |
| Bottom | `entity.<concept>`, `config.<part>` (`env`, `file`, `message`, `provider`, `permission`), `util.<part>` (`codec`, `codec.binary`, `compat` (server API gates, server software), `event`, `log` (log markers), `nbt`, `position`, `redact`, `serialize`, `text`), `api` | Data model, config model, pure helpers, the public API types |

Packages split by concern, never a flat mix (a package with classes and subpackages keeps only
the feature's entry points and its own result types at its root). `core`, `core.service`, `core.storage`,
`core.repository`, `core.repository.coreprotect`, `core.queue`, `config` and `util` hold only
subpackages; `ArchitectureTest` checks that list:

| Package | Subpackages |
|---|---|
| `core.storage` | `shard` (`StorageManager`, `StorageState`, `Shard`, `Dictionaries`), `event` (`EventStore`, `QueryResolver`), `archive` (`Archive`, `SegmentReader`, `Archiver`, `SegmentCache`), `segment` (archive format 2 codec), `index` (`SegmentIndex`, `PlaceIndex`, `ActorIndex`), `index.place` (place index row codecs), `importer` (`ImportStore`), `dev` (`DevDataStore`), `disk` (`DiskProbe`, `DiskHistoryFile`) |
| `core.repository` | one per table group: `event`, `dictionary`, `archive` (`segment`, `segment_flag`), `index` (segment index tables), `network` (`server`, `job`, `lease`), `importer` (`import_state`), `settings` (`setting`); plus `coreprotect` (reading a CoreProtect database, split below) |
| `core.repository.coreprotect` | `source` (`CoreProtectSources`, `CoreProtectSource`, `SourceLocator`), `schema` (`SourceDialect`, `SourceSchema`), `driver` (`DriverArtifact`, `DriverResolver`, `SourceDrivers`), `reader` (`TableScan`, `RowidScan`, `TimeScan`, `SourceRowMapper`, `SourceNamesReader`, `SpawnUuids`) |
| `core.queue` | `event` (`EventQueue`, `EventWriter`, `EventIntake`, `DatabaseCalls`, `MoveMerger`), `spool` (`EventSpool`, `SpoolBacklog`), `id` (`IdAssigner`) |
| `core.service.capture` | root: `EventRecorder`, `Actors`, `CauseTracker`, `KillCauses`; `block`, `container`, `text` |
| `core.service.importer` | root: `ImportService` and its outcome, progress, listener; `pipeline` (the run loop, table merge, segment writer), `mapping` (root: `RowMapper`, `RowBase`, `MappedRow`, `SourceNameResolver`; `block`, `item`, `sign`) |
| `core.service.dev` | root: `DevDataService` and its request, world, outcome, progress, listener; `pipeline` (the run loop); `fake` (the fake server model, no server or database) |
| `core.service.lookup` | root: `LookupService`, `LookupMerge` and the shard results, outcome, total, warning; `page` (`LookupPager`, sessions, page views) |
| `core.service.query` | root: `QueryBuilder`, `QueryContext`, `QueryTargets`, `BuildResult`; `syntax` (`QuerySyntax`, `QueryParameters`, `QueryFlag`, `QueryError`, `ActionAliases`), `catalog` (`TypeCatalog`) |
| `command` | root: the `PaperCommand` beans only; `registry` (`HawkeyeCommandRegistry`), `query` (`QueryInput`). Permission nodes are `config.permission.Permissions` (also used by listeners) |
| `entity.importer` | root: `ImportState`, `CheckpointResult`, `SkipReason`; `source` (the CoreProtect side: `SourceRow`, `SourceTable`, `SourceSettings`, ...) |
| `core.service.rollback` | root: `RollbackService` and its request, outcome, mode, issuer, listener, previews, confirmations; `plan` (planning, no server or database), `apply` (writing a plan into the world) |

A binary format codec is not a repository: it lives with the storage part that owns it
(`core.storage.segment`, `core.storage.index.place`). Test-only benchmarks live in
`core.storage.benchmark` (test sources).

Hawkeye specifics:
- **Services use backend components, not backend data types.** A service may call a backend
  bean (`StorageManager`, `EventStore`, `EventWriter`, `JobRepository`) and catch its
  `SQLException`. A plain value it receives or passes (a count, a scope, totals, writer
  counters) is an entity: `entity.query.EventCount`, `entity.query.ShardScope`,
  `entity.storage.SegmentTotals`, `entity.storage.WriterStats`. Only a type that carries a
  backend handle stays in the backend (`core.storage.shard.Shard` and `StorageState` hold a
  `Database` and `Dictionaries`). `ArchitectureTest` checks this too.
- **Player-facing code reaches storage through a service.** No class in `command`,
  `listener`, `ui` or `integration` imports a `core.*` package other than `core.service`.
- **A callback a service drives is a service-layer interface** implemented above it:
  `core.service.rollback.RollbackListener` is implemented by `RollbackCommand`. Despite the
  name it is not a Bukkit listener.
