# Test policy

Every test costs run time on every build and maintenance on every change. A test earns its place only by failing
on a plausible bug that nothing else catches. This policy comes from the December 2026 purge, which took the suite
from 1,324 test methods to about 650 (ledgers below). The purge kept line and branch coverage within a few tenths
of a percent of the old suite, and a mutation comparison checked it. `AGENTS.md` holds the binding rules; this
file explains them and shows what was removed.

## What earns a test

- **A behaviour with branches that nothing else exercises:** codecs and round trips, the archive, segment and index
  formats, SQL on each dialect, query parsing, rollback planning, id assignment, concurrency and ordering, version
  gating.
- **A real bug.** A regression test fails on the commit before the fix. Name the bug in the test or the commit.
- **An operator contract:** config keys (pinned once in `written-keys.txt`), commands and their permissions (one
  table-driven `CommandPermissionsTest`), placeholders, stored data and the multi-server protocol.
- **A build or architecture guard:** `ArchitectureTest`, `PaperPluginYmlTest`, the loader coordinates and newerApi
  gating.

A new feature needs tests for the behaviour it adds, not one test per method. One scenario that walks the feature
end to end and asserts each outcome usually replaces five unit tests of its parts.

## What never earns a test

Each kind below was removed in the purge (the ledger code is in brackets; the counts cover removals and merges).

- **Redundant (R4, 186):** the same code path and branch is already asserted by another test. Typical cases:
  - a command test that repeats what the service test proves;
  - another input permutation that takes the same branch;
  - a unit test fully covered by a round-trip test.
  Before adding a test, find the test that already walks the path and add your assertion there.
- **Mirror of the implementation (R3, 37):** the test restates a default value, a constant, message text, SQL text,
  a generator's naming scheme or a cache detail. It fails only when someone changes that line on purpose.
- **Trivial (R1, 24):** record or Lombok accessors, constructors, `equals`/`hashCode`/`toString`, enum lists,
  one-line wrappers (`Cache.invalidate`, a count guard).
- **Library, framework or MockBukkit behaviour (R2, 20):** `Map.copyOf`, ConfigLib defaults, Cloud's `@Permission`
  enforcement per class, sqlite-jdbc quirks. Write a test that calls no Hawkeye code only to pin a version-specific
  library fact that Hawkeye relies on. Prefer recording such facts in `docs/knowledge/README.md`.
- **Trivial delegation or wiring (R6, 49):** a 1-3 line pass-through, a switch arm that only forwards, "the plugin
  enables". A wiring mistake fails at startup and in every plugin-boot test anyway.
- **Mock-only (R5):** the assertion checks that a mock was called or returned what it was stubbed with.
- **Cosmetic (R7):** ordering, colour or whitespace of player-facing text with no contract behind it.

## How to write the tests that stay

- **Merge before you add.** About 540 removed methods were folded into neighbours: one `@ParameterizedTest` or
  table instead of one method per row, and one scenario with steps instead of one plugin boot per assertion. Keep
  every distinct assertion that carried signal.
- **Boot once.** A plugin boot (`TestPlugins.load()`: MockBukkit, Spring and SQLite) costs about a second the first
  time in a JVM and tens of milliseconds after that. Listener and command tests run their cases as steps on one boot,
  each case at its own position or with its own actor. Build plain objects (`new WorldWriter(...)`, a
  `HawkeyeConfigProvider` on a `@TempDir`) whenever the code under test needs no server.
- **Share expensive fixtures.** Pack an 80-segment database once per class and copy the file for each test
  (`SqliteFiles.copy`). Start each read with fresh caches, so a "reads only N segments" assertion cannot pass on a
  warm cache.
- **No fixed sleeps.** Wait for a condition: `AwaitReplies.quiet`/`settled`, or a tick loop with a timeout.
- **Small data that still crosses the boundary.** Use the fewest rows that still cross `UNIT_ROWS`,
  `MASKED_UNITS`, `WALK_ROWS`, `EXACT_SEGMENTS` and the like. Read the constant and assert the fixture still crosses
  it (for example "3 units, 2 placed").
- **Benchmarks are opt-in.** They are gated by an environment variable (`HAWKEYE_BENCH_*`), never run in the normal
  suite, and record their figures in `docs/knowledge/README.md`.

## Evidence before removing or weakening a test

Removing a test, merging it or shrinking its data must not lose signal. Prove it with the tools in `scripts/tests/`:

1. **Coverage:** run `./gradlew -I scripts/tests/jacoco.init.gradle.kts test --rerun` before and after, then
   `python3 scripts/tests/coverage_diff.py <before.xml> <after.xml>`. Restore every lost line or branch unless it
   is a trivial accessor, a guard against programmer error, or timing-dependent coverage.
2. **Mutation testing on the classes you touched:** `scripts/tests/pit.sh <out-dir> '<classes glob>' '<tests glob>'`
   on both commits. A mutant killed before and surviving after is lost signal: restore the assertion that killed it.
   A full-codebase run is impractical: every surviving mutant re-runs every covering test, and plugin-boot tests
   cover most classes. Scope the run to the classes the changed tests cover.
3. **Time:** `python3 scripts/tests/test_times.py build/test-results/test` lists the per-class time. This host is
   shared and noisy, so alternate runs before comparing them.
