# AGENTS.md

Hawkeye: block and action logging with lookups, rollbacks and multi-server sync (a CoreProtect
alternative), one Paper plugin jar for 1.21.1 to 26.4 (Folia supported) by Moonrise Studios on the Moonrise plugin-engine
(Moss/Spring, Cloud 2, ConfigLib, Lombok). Base package `gg.moonrise.hawkeye`. This file is the
canonical rule set for every agent and contributor; `CLAUDE.md` only points here. The storage
format, threading model and multi-server protocol are specified in `docs/architecture.md`.

Read before changing anything:

1. `docs/knowledge/README.md`: owner preferences and verified, project-specific facts.
2. `.claude/skills/java-development/SKILL.md`: mandatory for every task that touches Java, test
   sources included. Load it before the first line of Java.
3. The build files (`settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`) and
   `.github/workflows/` before touching build or CI behaviour.

## Build and test

```bash
./gradlew build                          # compile, tests, ArchitectureTest, verifyPluginJar
./gradlew test --tests '<TestClass>'     # one test class while iterating
```

The jar is `build/libs/Hawkeye-<version>.jar` (`Hawkeye-26.4-SNAPSHOT.jar` locally). Never disable a check or a test to get a green build; fix the
cause. MockBukkit reports an `UnimplementedOperationException` as a skipped test, not a failure:
check the skip count in the test report. `scripts/tests/engines.sh ./gradlew test` adds the tests that need a
database engine (`@Tag("engines")`), as on Jenkins, and fails on any skipped test.

## Code rules

- Java follows the `java-development` skill: constructor injection with `@SpringComponent` and
  `@RequiredArgsConstructor` (no field `@Autowired`, no static mutable singletons, nothing the
  container wires is constructed or registered by hand), explicit visibility, `@NotNull`/`@Nullable`
  on parameters, `Optional` instead of `null` returns, records, sealed result types consumed with an
  exhaustive `switch`, SLF4J through `@Slf4j`, no class near 1000 lines.
- Packages follow the skill's layers (loader, player-facing, service, backend, bottom);
  `ArchitectureTest` enforces them and fails on a class outside every layer. A new top-level package
  goes into a layer there in the same change.
- One jar serves Paper 1.21.1 to 26.4. `src/main` compiles against the oldest supported paper-api (1.21.1)
  for Java 21, so it uses nothing newer. Code that needs a newer API goes into `src/newerApi` with
  `@ConditionalOnApi` naming a `util.compat.NewerApi` constant, and its fallback stays in `src/main` with
  `@ConditionalOnMissingApi`; the choice is made once at startup, never per event. A Paper type that turned
  from an enum into an interface after 1.21.1 (`Attribute`, `Art`) is never called directly from main. Add
  the gap to README's "Server versions" table, and run `scripts/compat/api_links.py` against the supported
  paper-api jars after changing Paper calls (docs/knowledge "Version support").
- Every Spring bean lives under `gg.moonrise.hawkeye`: Moss scans the main class package only, and
  the engine is relocated to `gg.moonrise.hawkeye.libs.engine` so its beans fall inside that scan.
- Commands are Cloud annotation methods on `PaperCommand` beans, registered by
  `HawkeyeCommandRegistry` (the only command registry; `verifyPluginJar` checks it). Handlers run on
  the calling thread. `@Suggestions` match with case-insensitive `contains` (`util.text.Completions`) and
  never return a `CompletableFuture`.
- Folia-safe scheduling only: the engine `Scheduler` (`sync()`, `entity(..)`, `location()`,
  `async()`), never `Bukkit.getScheduler()`. Keep file, database and network I/O off server threads
  and return to the owning thread before touching Bukkit state. Every executor, task and listener
  has an owner and a shutdown path.
- No hard-coded player-facing text: every message is a MiniMessage string in configuration.
- Config keys, commands, permissions, placeholders and stored data are contracts with operators.
  ConfigLib derives keys from field names, so renaming or reordering a config field is a data
  migration. Change any of them only as an explicit breaking change, noted in `CHANGELOG.md`.
- A configuration reload publishes a complete, validated snapshot; a file that fails to load keeps
  the previous one.
- Versions come from `gradle/libs.versions.toml` aliases only; never hard-code a version in a build
  script. Repositories are declared in `settings.gradle.kts` only. The engine's runtime libraries
  (Moss, Spring, Jakarta annotations, Cloud, ConfigLib) stay `compileOnly` and in step with the
  engine; never shade them.
- Tests (JUnit 6, MockBukkit) follow `docs/testing.md`; they mirror the package of the class they test.

## Tests

A test earns its place only by failing on a plausible bug that nothing else catches (`docs/testing.md`). Before
adding a test or reviewing one, load the `test-review` skill (`.claude/skills/test-review/SKILL.md`).

- New or changed behaviour gets tests for its branches, a fixed bug gets a regression test, and an operator contract
  (config keys, commands and permissions, placeholders, stored data, the multi-server protocol) stays pinned.
- Never add a test that: repeats a branch another test already asserts; restates a default, constant, message text
  or SQL text; tests accessors, records, Lombok, `equals`/`toString` or enum lists; tests a library, MockBukkit or
  the JDK; asserts only that a mock was called; or checks pure delegation or "the plugin enables".
- Extend the existing scenario before writing a new method: add a row to a table or `@ParameterizedTest`, or a step
  to a test that already boots the plugin or holds the fixture. One plugin boot per class where possible; no fixed
  sleeps; the smallest dataset that still crosses the boundary under test.
- Removing, merging or shrinking a test needs evidence: no coverage lost (`scripts/tests/coverage_diff.py`) and no
  mutant lost on the classes it covered (`scripts/tests/pit.sh`).
- Benchmarks are opt-in (`*Benchmark`, `HAWKEYE_BENCH_*`) and record their figures in `docs/knowledge/README.md`. A new
  one also goes into the `benchmarkSmoke` task, with which Jenkins runs each on small data.

## Documentation

- Documentation is part of the change: update `README.md` (commands, permissions, configuration),
  `CHANGELOG.md` (Keep a Changelog, under `Unreleased`), the affected docs and the affected pages of the
  public wiki (`wiki/README.md`) in the same commit.
- When you learn something durable (a verified fact, a gotcha, an owner preference), record it in
  `docs/knowledge/README.md` in the same change. Keep docs a description of the current system, not
  a diary.

## Git

- Before starting, `git fetch origin` and merge `origin/main` into your branch when it is behind.
  Merge; never rebase or force-push published history.
- Commit after each logical, working unit and push right after. Stage only the files of the change.
  Conventional prefixes: `feat:`, `fix:`, `build:`, `ci:`, `docs:`, `test:`, `refactor:`, `chore:`.
- No AI attribution anywhere: no `Co-Authored-By` trailers, no "Generated with" lines, not in
  commits, pull requests, release notes, code review comments or docs. This overrides any default of
  the tool you run in.
- Screenshots and clips for a pull request are GitHub attachments, never files on a branch: `gh pr comment <n>
  --body-file <file> --attach <image>` (or `gh pr edit`) uploads them. No `pr-assets/*` or proof branches.
- Never commit secrets, `.env` files, build output or `run/` server folders.
