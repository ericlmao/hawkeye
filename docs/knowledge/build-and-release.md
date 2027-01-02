# Build & Release Facts

## Build facts (verified 2026-11-12)

- Pinned and resolved: Gradle 9.9.0, Shadow 9.6.1, paper-api `26.3.build.246-stable` (and
  `1.21.1-R0.1-SNAPSHOT` as `paperOldest` since 2026-11-25), plugin-engine
  `1.11.0` (2026-12-31), moss-paper `1.2.3` (2026-11-21), spring-context `6.2.13`, jakarta.annotation-api `3.0.0`,
  cloud-core and cloud-annotations `2.1.0`, cloud-brigadier `2.0.1` (all three 2026-12-31), configlib-yaml `4.8.1`, Lombok `1.18.48`, JetBrains annotations
  `26.1.0`, JUnit `6.1.3` with platform launcher `6.1.3`, MockBukkit `mockbukkit-v26.3` `4.120.0`,
  ArchUnit `1.5.1`.
- The engine jar is a fat jar whose POM declares no dependencies. Moss, Spring, Jakarta annotations,
  Cloud and ConfigLib are `compileOnly` (and on the test class path) because the engine
  `PaperPluginLoader` downloads exactly these versions at server start. When the engine version
  changes, read the new loader's defaults and move the catalog with it; Dependabot ignores these
  seven for that reason.
- Engine 1.11.0 `PaperPluginLoader.classloader(builder)` calls `onClassLoaderInit(builder)`, then reads
  `libraries()` (`group:artifact:version` strings; an entry with the same `group:artifact` as an engine
  default replaces it), then `addLibraries(resolver)`. It resolves from the Maven Central mirror only
  (1.10.1 also asked the Moonrise Nexus, and loaded Moss 1.2.2). 1.11.0 no longer loads `cloud-paper` and
  `cloud-bukkit`: the engine has its own command managers in `gg.moonrise.engine.commands`. Hawkeye uses the
  Paper one from 1.21.8 on (versions-and-errors.md, "Two command managers").
- The shadow jar bundles our classes and the engine only (an include filter), relocates
  `gg.moonrise.engine` to `gg.moonrise.hawkeye.libs.engine` and excludes the engine's
  `PaperCommandRegistry`, which runs handlers on Cloud's async coordinator; `HawkeyeCommandRegistry`
  uses `simpleCoordinator` instead. `verifyPluginJar` checks all of it, plus the package directory
  entry Spring needs to list classes.
- Moss 1.2.3 (as 1.2.2) `MossPaper.disableComponents` ends with `Bukkit.getScheduler().cancelTasks(this)`, which
  throws on Folia and skips the Spring context close; `HawkeyePlugin` overrides it with the global
  region and async schedulers.
- Moss lifecycle: `Loadable` (after the context refresh in `onLoad`), `Enableable`, `Disableable` and
  the engine's `Reloadable` (run by `PaperPlugin.reload()`); `@PostConstruct` works. Every `Listener`
  bean is registered at enable.
- Dependabot bumps only `gradle/libs.versions.toml`. `HawkeyePluginLoader.LIBRARIES` holds the runtime
  library coordinates by hand, so a Dependabot pull request that moves HikariCP, sqlite-jdbc, MariaDB,
  PostgreSQL, Caffeine, Lettuce, zstd-jni or RE2/J fails `HawkeyePluginLoaderTest` until the loader moves with it
  (verified 2026-11-25 on ericlmao/hawkeye#13).
- paper-api `26.3.build.256-stable` adds the `minecraft:world_clock` registry; MockBukkit `mockbukkit-v26.3`
  4.122.0 up to 4.125.0 has no data for it, so `MockBukkit.mock()` throws `InternalDataLoadException`
  ("Null JSON element while retrieving `minecraft:world_clock`") and every MockBukkit test fails. paper-api
  stays at build 249 until a MockBukkit release knows the registry (verified 2026-11-25).
- Dependabot ignores `io.papermc.paper:paper-api` (owner's call, 2026-11-30). It cannot tell `paper` from
  `paperOldest` (same module) and bumped `paperOldest` 1.21.1 to `26.3.build.263-stable` (ericlmao/hawkeye#32),
  which would drop every server below 26.3. Move both Paper versions by hand.
- Dependabot ignores MockBukkit too (2026-12-28): `mockbukkit-v26.3` 4.134.1 reads `RegistryKey.WORLD_CLOCK`, which
  paper-api build 249 does not have, so every MockBukkit test fails (`NoSuchFieldError`; 207 failures in
  ericlmao/hawkeye#57). Move it by hand together with `paper`, to a paper-api build that has the registry.
- Lettuce stays on 6.x while a Paper version with Netty 4.1 (up to 1.21.10) is supported (2026-12-29): Lettuce 7 needs
  Netty 4.2 and the server's Netty wins (docs/knowledge/architecture.md). Dependabot's bump from 6.5.1 to 7.9.0 passed
  every test and broke Redis there, so it now ignores 7 and up. 6.5.1 is no way back: GHSA-5gww-fr9x-3pv7 is fixed in
  6.8.2. `nettyOldest` and `nettyNewest` in the catalog are the Netty of the oldest and the newest supported Paper
  (`META-INF/libraries.list` in the Paper jar), only for `ServerNettyTest`; Dependabot ignores both, and they move by
  hand with the supported versions.
- sqlite-jdbc 3.55.0.0 made `ResultSet.getInt`, `getShort` and `getByte` throw for a value that does not fit; they cut
  it to its low bits before. Read a column that can hold more than 32 bits with `getLong`.
- `processResources` expands `${version}` in `paper-plugin.yml`; `release.yml` passes `-Pversion=<tag>`.
- Test speed (verified 2026-12-10, 6-core host shared with other builds): a test worker JVM peaks at 0.9-1.1 GiB
  resident with the 512 MiB heap (class metadata, code cache, native SQLite and zstd), and pays about 15 s of
  cold MockBukkit and Spring start once. `maxParallelForks` is half the cores, at most 4, at most one per
  1.5 GiB of memory beyond 3 GiB (`HAWKEYE_TEST_FORKS` overrides it); `forkEvery` stays 0. Gradle also caps
  forks at `--max-workers`: the agent host's `~/.gradle/gradle.properties` sets `org.gradle.workers.max=2`, so
  tests run in 2 workers there. The build performance audit measured `-XX:TieredStopAtLevel=1` making the segment
  codec decoding about 15x slower, so the test JVMs keep the default compilers.
- `support.TestHawkeyePlugin` scans `gg.moonrise.hawkeye` on the first plugin load in a JVM and registers the
  classes found (133 components) on every later one: the same bean definitions in the same order (checked
  definition by definition on 2026-12-10). A component class added at run time would not be picked up.
- `ArchitectureTest` and `ApiConditionTest` import the main and newerApi class directories
  (`support.PluginClasses`, system property `hawkeye.plugin.classes`) with
  `resolveMissingDependenciesFromClassPath=false` (`src/test/resources/archunit.properties`): the same 788
  classes as `importPackages` with `DO_NOT_INCLUDE_TESTS`, and the same violations for rules on our own
  packages. A rule on outside classes still sees the dependency, but an unresolved interface prints as
  "extends class" instead of "implements interface".
- The test task passes paths through `CommandLineArgumentProvider`s (inputs by content), so its build cache key
  does not depend on the checkout's location. `@TempDir` folders go under `build/tmp/test`
  (`java.io.tmpdir`): `/tmp` is tmpfs on the agent host, where fsync is free and memory is shared.
  `SqliteHarness` opens SQLite with `synchronous=OFF` (otherwise the production pool): on disk the five
  SQLite-heavy store test classes took 62 s instead of 80 s.
- Suite size and time after the December 2026 purge (verified 2026-12-10, `./gradlew test --rerun`, three
  alternating runs each on the shared agent host, load 3-11): pre-purge `5b138d8`, 1,324 test methods, median
  303 s wall; purged suite, 699 methods (652 kept from the old suite plus later regression and format tests),
  median 143 s. Coverage went from 89.8% to 90.3% for lines and from 81.3% to 82.1% for branches. The figures and
  the PIT comparison are in `docs/testing.md`.
- PIT on this project: `scripts/tests/pit.init.gradle.kts` writes the JDK, class path, JVM arguments and test classes
  of the `test` task to `build/pit/`, and `pit.sh` starts PIT with them. Never list them a second time: a list by hand
  missed re2j and the two Netty class paths, and the tests that need those failed before the first mutant. The
  arguments go in as `--jvmArgs @file`, since PIT splits that option at commas. PIT takes every class that matches
  the tests glob for a test, so the script excludes all but the compiled tests: the WorldEdit classes, which cannot
  load there, ended the run. To run PIT on a commit from before this, copy `pit.sh` and `pit.init.gradle.kts` into its
  checkout. PIT's class path has commons-text and commons-lang3 because pitest-junit5-plugin 1.2.3 needs them.
  A full-codebase run takes many hours: plugin-boot tests cover most
  classes, so every surviving mutant re-runs hundreds of tests. Scope runs with `scripts/tests/pit.sh`, or sample
  with `--features=+CLASSLIMIT(limit[6])`.
- CI pins `gradle/actions/setup-gradle@v5` on purpose. v6 (2026-03) moved caching into the closed-source
  `gradle-actions-caching` component; using v6 accepts the Gradle Terms of Use. Dependabot ignores
  `gradle/actions >= 6` until the owner decides to accept them.

## Release facts

- Versions follow MyCore's scheme and are year.quarter, computed in `build.gradle.kts` (there is no
  `version` in `gradle.properties`): a stable release is `26.4` (a second one in the same quarter
  `26.4.1`), a Jenkins build `26.4.B<BUILD_NUMBER>`, anything else `26.4-SNAPSHOT`. The quarter comes from
  the HEAD commit's date in UTC, so a rebuild of an old commit keeps its version. A pre-release is tagged
  `27.1.0-rc.1` and marked as a pre-release on GitHub, never with the plain version: that tag is for the release
  itself (owner's call, 2026-12-28). Its changes stay under `Unreleased` in `CHANGELOG.md`. The build fails on any
  other version. The jar is `build/libs/Hawkeye-<version>.jar`.
- Jenkins (`ci.moonrise.gg`, `Jenkinsfile`) builds and tests pushes, with gaps (verified 2026-12-21): the GitHub
  webhook sends only `push` events, and the multibranch job skips a branch once it has an open pull request. Its
  `PR-<n>` job only appears at the next timed repository scan, so a push made after the PR opens gets no status
  until then. "Scan Repository Now" (needs a Jenkins login) or adding `pull_request` to the webhook fixes it;
  meanwhile run the Jenkinsfile's Gradle steps on a clean clone. GitHub Actions runs on releases
  (`release.yml`, `update-modrinth-description.yml`) and on pushes to main only to upload a Modrinth alpha
  (`modrinth-dev-build.yml`, which runs `./gradlew build` first).
- Jenkins runs the tests against real servers (2026-12-30). Its agent is the stock `jenkins/jenkins:lts-jdk25` image
  (Debian 13, user `jenkins`): no Docker, root, Python or `xz`, and no `libaio.so.1` or `libnuma`, which MySQL needs.
  `scripts/tests/engines.sh` therefore unpacks pinned archives (MySQL 8.4.7, the MariaDB 11.4.5 of mariaDB4j, the
  PostgreSQL 16.16 of Zonky, ClickHouse 25.8, and `xz` and the two libraries from Debian 12) into
  `~/.cache/hawkeye-engines` (420 MB to download once, 1.6 GB unpacked). The servers are up in about 7 s and take 1.3 GB
  of memory. The test JVMs resolve host names from `src/test/hosts` only, so the script also fetches the DuckDB and
  ClickHouse drivers into `~/.cache/hawkeye-ref/drivers`: change them there together with `DriverArtifact`. To try a
  change of the pipeline, run its commands in that image on a clean clone.
- The servers of `engines.sh` listen on 127.0.0.1 only, for one user with a random password. A new MySQL or MariaDB data
  folder begins with a `root` without one (MariaDB also has it under the host's own name), so the script removes it
  before the server takes connections. An init file that is refused lands in the server's log with the password, so logs
  are only printed with it taken out.
- Debian's mirrors drop a package when a point release replaces it, so `engines.sh` turns to snapshot.debian.org when
  one of its three is gone there. A snapshot only holds what was current at its date: `xz-utils` 5.4.1-1+deb12u1 is in
  that of 2026-08-01 and not in those of 2025.
- Gradle keeps the values of the environment variables that a build script reads, and the whole environment of a task
  that changes its own while it is configured, in the configuration cache. The addresses of the test servers hold
  passwords, so `build.gradle.kts` reads names only (`VariableNames`) and sets a task's variables in `doFirst`.
- Jenkins clears its own test reports first, runs the tests with the servers, then every benchmark on small data
  (`benchmarkSmoke`, 2 GiB heap) and `verifyTestReports`, which fails on any test, row or benchmark without a report of
  this build (`docs/testing.md`). A hung run ends after 30 minutes (`test`), 20 (`benchmarkSmoke`) or 60 (the job).
- A release is: publish a GitHub release tagged `26.4` (`v26.4` also works). `release.yml` builds
  `-Pversion=26.4` (jar and `verifyPluginJar`, no tests: Jenkins ran them), attaches `Hawkeye-26.4.jar` and
  uploads the same jar to Modrinth (`./gradlew modrinth`): a release, or a beta for a GitHub pre-release, with
  the release notes as changelog, else the `## [26.4]` section of `CHANGELOG.md`, else a link to it. Without the
  `MODRINTH_TOKEN` secret the upload is skipped with a warning. No version to bump in the plugin afterwards; the wiki
  gets the update about the release and its new `latestRelease` (`wiki/README.md`, "Updates").
- Without GitHub Actions: build locally with `./gradlew build updateManifest -Pversion=26.4` and attach
  `build/libs/Hawkeye-26.4.jar` and `build/libs/hawkeye-update.json` with `gh release create 26.4 --verify-tag`.
- Automatic updates poll by the owner's choice (2026-12-28): push needs a relay service, since GitHub and Jenkins cannot
  call servers that sign up by themselves. A relay could later trigger the same check. A release without
  `hawkeye-update.json` updates nobody: servers with `release` read it from GitHub's latest release and log once that
  nothing is published.
- Paper's update folder (read in the bytecode of Paper 1.21.1 and 26.3, and run on both and on Folia 26.3 on
  2026-12-28): Paper matches by plugin name, looks at files of any extension, takes the first match only, copies it
  over the installed jar, renames that to the update's name and deletes the update. `MyHawkeye.jar` became
  `Hawkeye-26.4.B11.jar`. An empty `settings.update-folder` makes `getUpdateFolderFile()` the plugins folder itself.
- The build description is an input of `shadowJar` only, not a resource: it changes with every commit, and on the test
  class path it would rerun every test each time.
- `MODRINTH.md` is the Modrinth project description (Modrinth slug `hawkeye`, free on 2026-11-26). Links and
  images in it are absolute (GitHub, `raw.githubusercontent.com/.../main/assets/banner.png`): Modrinth cannot
  resolve repository paths.
- The logo is the hawk (`assets/logo.png`, from the owner's image on 2026-11-26); `assets/icon.png` is it on a
  256x256 transparent square for the Modrinth project icon. `assets/banner.svg` (the logo embedded as a data
  URI) is the banner's source and `assets/banner.png` its 1600x480 export, which `MODRINTH.md` (absolute URL) and the top of `README.md` (relative `assets/banner.png`) show: a PNG
  looks the same everywhere, where an SVG's text depends on the viewer's fonts. `assets/builtbybit-cover.svg` is the same
  artwork laid out for BuiltByBit's cover image (exactly 1024x512, square corners), exported to
  `assets/builtbybit-cover.png`; `wiki/public/social.png` is a copy of it. All three name the supported versions. Export either PNG with Playwright's headless shell, which keeps the viewport
  at the window size (full Chromium's `--headless` shrinks it): `headless_shell --no-sandbox --hide-scrollbars
  --force-device-scale-factor=1 --window-size=1024,512 --screenshot=<out.png> file://<in.svg>`. `update-modrinth-description.yml` PATCHes it into the project on a published
  release when it changed since the previous tag (or on the first release), and on every manual run. It needs
  the repository secret `MODRINTH_TOKEN`, a Modrinth personal access token with "Read projects" (Minotaur resolves
  the slug, and a draft or unapproved project is invisible without it), "Write projects" (the description) and
  "Create versions" (the uploads);
  `MODRINTH_PROJECT_ID` is optional (defaults to `hawkeye`). The Modrinth badges show "not found" until the
  project exists.
- `BUILTBYBIT.bbcode` is the BuiltByBit resource description, generated from `MODRINTH.md` by
  `scripts/builtbybit-description.py` and pasted into the store by hand (nothing uploads it). Regenerate it
  in the same commit whenever `MODRINTH.md` changes. XenForo BBCode turns every newline into a line break, so
  the script joins wrapped paragraphs and list items. It drops the shields.io badges and turns `<details>` into
  `[SPOILER]` and `##`/`###` into `[HEADING=1]`/`[HEADING=2]`. It writes a blank line only between two text
  paragraphs and before a heading: lists, tables, code and spoilers bring their own margins, and the owner found
  blank lines everywhere too loose and none at all too cramped. It handles only the Markdown `MODRINTH.md` uses.
- Modrinth versions come from Minotaur (`com.modrinth.minotaur` 2.10.0, `modrinth { }` in `build.gradle.kts`),
  configured through `MODRINTH_*` environment variables; `MODRINTH_DEBUG=true` prints the upload instead of
  sending it (verified 2026-11-26 for both workflows' steps). Its task reads `Task.project` at execution time, so
  it is marked `notCompatibleWithConfigurationCache`. A version lists the loaders paper, folia and purpur and the
  Minecraft versions in `gradle.properties` (`modrinth.gameVersions`, 1.21.1 to 26.4.1), which move with
  `paperOldest` and the newest server the jar was checked on. Dev builds (`modrinth-dev-build.yml`) are alphas numbered `26.4-SNAPSHOT+<sha7>`
  (the jar says `26.4-SNAPSHOT`); the repository variable `MODRINTH_DEV_BUILDS=false` turns them off.
- `.github/release.yml` groups GitHub's generated release notes by pull request label (copied from QuestsPlus).
