# Knowledge base

Read this before working in this repository. It records the owner's preferences and verified,
project-specific know-how that the code does not make obvious. Keep entries short and factual, and
update them in the same change when you learn something durable or an entry stops being true.

## Knowledge index (read on demand)

| Page | Read when |
|---|---|
| [architecture.md](architecture.md) | Core Hawkeye facts, capture cost on server thread, concurrency, item, text and container searches, read/write paths |
| [storage-and-archive.md](storage-and-archive.md) | SQLite transactions, a full disk or locked database, how full a database server's disk is, Archive format 3, SQLite space and WAL behavior |
| [rollback.md](rollback.md) | Changing rollback, restore, preview or undo: item rules, container lifetimes, known limits |
| [multi-instance.md](multi-instance.md) | Shared startup, event identity, ownership, routing and multi-instance checks |
| [coreprotect-import.md](coreprotect-import.md) | CoreProtect import mapping, its block data formats and migration quirks |
| [versions-and-errors.md](versions-and-errors.md) | MC version support matrix and error-log handling |
| [dev-and-environment.md](dev-and-environment.md) | Dev mode, credentials, global settings YAML gotchas, host environment |
| [build-and-release.md](build-and-release.md) | Gradle build (`ai-brief`), test forks, release workflow |
| [../benchmarks/README.md](../benchmarks/README.md) | What the audit of December 2026 made faster and slower (`28f74bb` against `dc6c06ec`), how it was measured and what the numbers do not show |
| [wiki.md](wiki.md) | Changing the wiki (`wiki/`), its look, its screenshots and clips, or how it is published |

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
- Worlds are filtered with their own list parameter `w:` (2026-12-19), not by stretching `r:#world`: `w:` narrows
  whatever area `r:` gives (alone: those whole worlds), and an `r:` area outside every listed world is refused
  (`AREA_OUTSIDE_WORLDS`) instead of silently matching nothing. One world builds `Area.World`, several
  `Area.Worlds`, so a single-world job stays readable by older servers.
