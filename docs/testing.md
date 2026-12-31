# Test policy

Every test costs run time on every build and maintenance on every change. A test earns its place only by failing
on a plausible bug that nothing else catches. This policy comes from the December 2026 purge, which took the
existing suite from 1,324 test methods to 652 (ledgers below). `AGENTS.md` holds the binding rules; this file
explains them and shows what was removed.

How the purge was checked, comparing commit `5b138d8` with the final purged branch:
- **Coverage did not drop.** Line coverage went from 89.8% to 90.3% and branch coverage from 81.3% to 82.1%. Every
  line or branch the purge lost was restored. The exceptions, each accepted with a written reason, are: guards
  against programmer error, unreachable checks, trivial accessors, dev-mode randomness and timing-dependent paths.
- **Mutation testing found no lost signal.** PIT sampled 516 mutants found in both commits, across 84 classes. The
  old suite detected 330 and the new one 333. Nine mutants were detected only by the old suite. Eight were trivial,
  dead or equivalent; the ninth (the `ItemTexts` depth guard) now has a test.
- **Why the cut stopped at half.** The removals were limited to tests whose signal another test provably still
  carries. Most of the remaining tests are the only check on a branch or a contract. Removing them would lose
  coverage or let mutants survive.
- **Runtime fell by half.** Over three alternating runs each of `./gradlew test --rerun`, the median wall time went
  from 303 s to 143 s on the same shared 6-core host. Later work added 33 regression and format tests and 14
  opt-in benchmarks, and the 143 s includes them.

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
- **No fixed sleeps.** Wait for a condition: `AwaitReplies.quiet`, or a tick loop with a timeout.
- **Small data that still crosses the boundary.** Use the fewest rows that still cross `UNIT_ROWS`,
  `MASKED_UNITS`, `WALK_ROWS`, `EXACT_SEGMENTS` and the like. Read the constant and assert the fixture still crosses
  it (for example "3 units, 2 placed"). To fill the write queue, set `writer.queue-capacity: 2000` (no less than
  `writer.batch-size`) instead of offering the million events of the default.
- **Benchmarks are opt-in.** They are named `*Benchmark` and gated by an environment variable (`HAWKEYE_BENCH_*`). The
  `test` task leaves them out while none of those is set, so they are not reported as skipped tests. They record their
  figures in `docs/knowledge/README.md`.
- **Every benchmark still has to work.** `./gradlew benchmarkSmoke` runs each once, in one JVM and in two to three
  minutes, on small data it makes up itself (`SyntheticHistory` for the replay and the import). Its figures mean nothing
  and no time is checked. A new benchmark goes into its list of variables and output files in `build.gradle.kts`. Give
  one that needs another's database an `@Order`, and let it fail, not skip, when that database is missing.
- **Tests that need a database engine carry `@Tag("engines")`.** `scripts/tests/engines.sh <command>` starts MySQL,
  MariaDB, PostgreSQL and ClickHouse for one command, without Docker or root, sets the `HAWKEYE_TEST_*` variables of
  these tests and stops the servers afterwards. Run a change to SQL, a dialect or the import with it:
  `scripts/tests/engines.sh ./gradlew test`. While none of the variables is set (a blank one or `0` is not), the `test`
  task leaves these tests out, also with `--tests`, and a table of engines keeps its SQLite row. A test reads the
  address with `ServerDatabases.uri`, which follows the same rule.
- **No test is skipped on Jenkins.** `engines.sh` also sets `HAWKEYE_TEST_ALL=1`. The `test` task then fails and names
  every skipped test. With a server or benchmark variable set it also always runs, whatever an earlier run left, since
  Gradle cannot see whether what the variable names is still the same. After it and `benchmarkSmoke`, the
  `verifyTestReports` task compares the XML reports with the compiled tests: JUnit lists every method and every row of
  a parameterized test without running it, a disabled one too, and each must have exactly one report and have passed.
  It also names a `*Test` class without a test, and a method that is public or has an annotation of JUnit but that
  JUnit takes neither for a test nor for its setup, such as one that kept its `@ValueSource` and lost its
  `@ParameterizedTest`. So keep helpers in tests private, and parameters printable and the same in every run.
- **The code of that check never joins a test run.** It skips the body of every test it lists, through a JUnit
  extension that JUnit finds by itself where autodetection is on. It therefore lives in `src/testInventory`, which only
  `verifyTestReports` has on its class path, and skips nothing unless that task's own JUnit parameter is set. Never add
  that source set to `test`, `benchmarkSmoke` or `pit.sh`, and never move its service file to `src/test/resources`.
- **One name per case.** `src/test/resources/junit-platform.properties` puts the method's name into a parameterized
  case's, since the XML reports list it by nothing else. Never put a URL or password into an argument: it is printed.

## Evidence before removing or weakening a test

Removing a test, merging it or shrinking its data must not lose signal. Prove it with the tools in `scripts/tests/`:

1. **Coverage:** run `./gradlew -I scripts/tests/jacoco.init.gradle.kts test --rerun` before and after, then
   `python3 scripts/tests/coverage_diff.py <before.xml> <after.xml>`. Restore every lost line or branch unless it
   is a trivial accessor, a guard against programmer error, or timing-dependent coverage.
2. **Mutation testing on the classes you touched:** `scripts/tests/pit.sh <out-dir> '<classes glob>' '<tests glob>'`
   on both commits. The tests get the settings of Gradle's `test` task, and benchmarks never run. All tests must pass
   without a mutant first. A mutant killed before and surviving after is lost signal: restore the assertion that
   killed it.
   A full-codebase run is impractical: every surviving mutant re-runs every covering test, and plugin-boot tests
   cover most classes. Scope the run to the classes the changed tests cover.
3. **Time:** `python3 scripts/tests/test_times.py build/test-results/test` lists the per-class time. This host is
   shared and noisy, so alternate runs before comparing them.
