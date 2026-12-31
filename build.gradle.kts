import com.sun.management.OperatingSystemMXBean
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.lang.management.ManagementFactory
import java.security.MessageDigest
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.HexFormat
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.process.ExecOperations
import org.w3c.dom.Element

plugins {
    java
    `maven-publish`
    alias(libs.plugins.shadow)
    alias(libs.plugins.modrinthMinotaur)
}

group = "gg.moonrise.hawkeye"
description = "Hawkeye Paper plugin"

// Versions are year.quarter (docs/knowledge/README.md "Release facts"), and paper-plugin.yml, /he help and the
// startup line all show this one string:
//   stable release   26.4      -Pversion from the GitHub release tag (CI); a second release that quarter is 26.4.1
//   pre-release      27.1.0-rc.1  the same, from the tag of a GitHub pre-release
//   Jenkins build    26.4.B25  the quarter of the commit plus Jenkins' BUILD_NUMBER
//   any other build  26.4-SNAPSHOT
// The quarter comes from the commit date (UTC), so rebuilding an old commit gives it the same version.
val versionPattern = Regex("""\d{2}\.[1-4]((\.\d+)?(-rc\.\d+)?|\.B\d+|-SNAPSHOT)""")
if (version == Project.DEFAULT_VERSION) {
    val commitDate = providers.exec {
        commandLine("git", "log", "-1", "--format=%cd", "--date=format-local:%Y-%m-%d")
        environment("TZ", "UTC")
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim()
    val date = if (commitDate.isEmpty()) LocalDate.now(ZoneOffset.UTC) else LocalDate.parse(commitDate)
    val quarter = "%02d.%d".format(date.year % 100, (date.monthValue - 1) / 3 + 1)
    val jenkinsBuild = providers.environmentVariable("BUILD_NUMBER").orNull?.takeIf { it.isNotBlank() }
    version = if (jenkinsBuild != null) "$quarter.B$jenkinsBuild" else "$quarter-SNAPSHOT"
}
require(versionPattern.matches(version.toString())) {
    "Version '$version' is not year.quarter (26.4), year.quarter.hotfix (26.4.1), a release candidate " +
        "(27.1.0-rc.1), a Jenkins build (26.4.B25) or a snapshot (26.4-SNAPSHOT)"
}

val pluginName = "Hawkeye"
val basePackage = "gg.moonrise.hawkeye"

// One jar for Paper 1.21.1 to 26.4 (docs/knowledge/README.md "Version support"). Paper 1.21.x runs on Java 21, so
// every class in the jar is Java 21 bytecode; Gradle, javac and the tests run on the Java 25 toolchain.
val pluginRelease = 21
// paper-plugin.yml's api-version: the Minecraft version of the oldest API main compiles against.
val oldestMinecraft = libs.versions.paperOldest.get().substringBefore("-")

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

// Classes that need a newer Paper API than the oldest supported one. They compile against the newest API, ship in
// the same jar, and each carries util.compat.ConditionalOnApi, so Spring registers it only on a server that has the
// classes it names (on an older one the class is never loaded); a fallback in main carries ConditionalOnMissingApi.
val newerApi: SourceSet = sourceSets.create("newerApi") {
    compileClasspath += sourceSets.main.get().output
}
sourceSets.test {
    compileClasspath += newerApi.output
    runtimeClasspath += newerApi.output
}
// The check of the test reports (verifyTestReports). Its JUnit extension skips the body of every test it sees, so it is
// on the class path of that task alone and never on one that runs tests.
val testInventory: SourceSet = sourceSets.create("testInventory") {
    compileClasspath += sourceSets.test.get().compileClasspath
    runtimeClasspath += sourceSets.test.get().runtimeClasspath
}
// paper-api 26.3 declares Java 25; newerApi still compiles for Java 21 (--release) and uses no newer JDK API.
configurations.named(newerApi.compileClasspathConfigurationName) {
    attributes.attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 25)
}

// The Netty of the oldest and of the newest supported server, each apart from the tests' own (ServerNettyTest).
val nettyOldest: Configuration = configurations.create("nettyOldest")
val nettyNewest: Configuration = configurations.create("nettyNewest")

dependencies {
    // Moonrise plugin-engine: shaded and relocated (see shadowJar). Its runtime libraries (Spring, Moss,
    // Cloud, ConfigLib) are resolved by the engine's PaperPluginLoader at server start, so compileOnly here.
    implementation(libs.engine)
    compileOnly(libs.bundles.engineRuntime)
    // main compiles against the oldest supported API, so it can use nothing newer; newerApi and the tests against
    // the newest.
    compileOnly(libs.paperOldest)
    // Hawkeye's own runtime libraries: resolved by HawkeyePluginLoader at server start, never shaded.
    compileOnly(libs.bundles.hawkeyeRuntime)
    // The error log's log4j filter: the server's log4j-core, as the oldest supported Paper ships it.
    compileOnly(libs.log4jCore)
    // The WorldEdit integration, only registered when the server has WorldEdit or FastAsyncWorldEdit.
    compileOnly(libs.fawe) { isTransitive = false }
    compileOnly(libs.faweLibs) { isTransitive = false }

    "newerApiCompileOnly"(libs.paper)
    "newerApiCompileOnly"(libs.engine)
    "newerApiCompileOnly"(libs.bundles.engineRuntime)
    "newerApiCompileOnly"(libs.bundles.hawkeyeRuntime)

    // java-development skill: Lombok and @NotNull/@Nullable in main and test code.
    compileOnly(libs.lombok)
    annotationProcessor(libs.lombok)
    compileOnly(libs.jetbrainsAnnotations)
    "newerApiCompileOnly"(libs.lombok)
    "newerApiAnnotationProcessor"(libs.lombok)
    "newerApiCompileOnly"(libs.jetbrainsAnnotations)
    testCompileOnly(libs.lombok)
    testAnnotationProcessor(libs.lombok)
    testCompileOnly(libs.jetbrainsAnnotations)

    testImplementation(libs.paper)
    testImplementation(libs.bundles.engineRuntime)
    testImplementation(libs.bundles.hawkeyeRuntime)
    testImplementation(libs.mockbukkit)
    // A real log4j behind SLF4J, so the tests log through the error log's filter as a server does.
    testImplementation(libs.log4jCoreTest)
    testRuntimeOnly(libs.log4jSlf4jTest)
    testImplementation(libs.archunit)
    testImplementation(libs.junitJupiter)
    testRuntimeOnly(libs.junitPlatformLauncher)
    "testInventoryImplementation"(libs.junitPlatformLauncher)

    "nettyOldest"(libs.nettyHandlerOldest)
    "nettyOldest"(variantOf(libs.nettyEpollOldest) { classifier("linux-x86_64") })
    "nettyNewest"(libs.nettyHandlerNewest)
    "nettyNewest"(variantOf(libs.nettyEpollNewest) { classifier("linux-x86_64") })
}

/**
 * How far along main this build is: when the last commit on main's own line (first parents) was made up to which it
 * holds everything, in epoch seconds. A hotfix committed on top of an old tag keeps the tag's time, also once it is
 * merged into main, so it never passes for newer than a later development build. Without origin/main (Jenkins's branch
 * builds, a shallow checkout of a tag) it is the time of HEAD, without git 0.
 */
abstract class MainCommitTime : ValueSource<String, ValueSourceParameters.None> {
    @get:Inject
    abstract val execOperations: ExecOperations

    override fun obtain(): String {
        if (git("rev-parse", "--verify", "origin/main").isEmpty()) {
            return git("log", "-1", "--format=%ct", "HEAD").ifEmpty { "0" }
        }
        val firstMissing = git("rev-list", "--first-parent", "origin/main", "^HEAD").lines().last()
        return git("log", "-1", "--format=%ct", if (firstMissing.isEmpty()) "origin/main" else "$firstMissing^1")
            .ifEmpty { "0" }
    }

    private fun git(vararg arguments: String): String {
        val output = ByteArrayOutputStream()
        val result = execOperations.exec {
            commandLine("git", *arguments)
            standardOutput = output
            errorOutput = OutputStream.nullOutputStream()
            isIgnoreExitValue = true
        }
        return if (result.exitValue == 0) output.toString().trim() else ""
    }
}

// What auto-update (config.yml) knows about a build: its version, how far it is on main (a development build and a
// release are compared by that) and the oldest Minecraft and Java it runs on. It lies in the jar, and with the jar's
// SHA-256 next to it (updateManifest). Only shadowJar takes it: as a resource it would change the tests' class path,
// and so rerun every test, with each commit.
val buildInfo = tasks.register("buildInfo") {
    description = "Writes hawkeye-build.json, the jar's description of itself."
    val pluginVersion = project.version.toString()
    val minecraft = oldestMinecraft
    val java = pluginRelease
    val committed = providers.of(MainCommitTime::class) {}
    val file = layout.buildDirectory.file("buildInfo/hawkeye-build.json")
    inputs.property("version", pluginVersion)
    inputs.property("minecraft", minecraft)
    inputs.property("java", java)
    inputs.property("committed", committed)
    outputs.file(file)
    doLast {
        file.get().asFile.writeText("""{"version":"$pluginVersion","committed":${committed.get()},""" +
            """"minecraft":"$minecraft","java":$java}""" + "\n")
    }
}

// Published next to every jar: Jenkins archives it (Jenkinsfile), release.yml attaches it to the GitHub release.
// Servers read it from there (core.update.PublicSources), so its name, folder and keys are a contract with them.
val updateManifest = tasks.register("updateManifest") {
    description = "Writes build/libs/hawkeye-update.json, which servers with auto-update compare themselves with."
    group = "build"
    val jar = tasks.shadowJar.flatMap { it.archiveFile }
    val info = buildInfo.map { it.outputs.files.singleFile }
    val file = layout.buildDirectory.file("libs/hawkeye-update.json")
    inputs.file(jar)
    inputs.file(info)
    outputs.file(file)
    doLast {
        val sha256 = HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256").digest(jar.get().asFile.readBytes()))
        file.get().asFile.writeText(info.get().readText().trim().removeSuffix("}") + ""","sha256":"$sha256"}""" + "\n")
    }
}

val pluginClasses = SystemPropertyClasses("hawkeye.plugin.classes",
    sourceSets.main.get().output.classesDirs + newerApi.output.classesDirs)

// Tests that only count when they are asked for; benchmarkSmoke runs all of them.
val benchmarkClasses = listOf("**/*Benchmark.class", "**/ReplayCodecCheckTest.class")

tasks {
    withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        // -classfile: log4j-core's class files carry SpotBugs and bnd annotations whose classes it does not ship.
        options.compilerArgs.add("-Xlint:all,-processing,-classfile")
    }
    compileJava {
        options.release.set(pluginRelease)
    }
    named<JavaCompile>(newerApi.compileJavaTaskName) {
        options.release.set(pluginRelease)
    }
    withType<Javadoc>().configureEach {
        options.encoding = "UTF-8"
    }
    jar {
        enabled = false
    }
    build {
        dependsOn(shadowJar)
    }
    processResources {
        val props = mapOf("version" to project.version.toString())
        inputs.properties(props)
        filesMatching("paper-plugin.yml") {
            expand(props)
        }
    }
    withType<Test>().configureEach {
        useJUnitPlatform()
        // MockBukkit builds a Bukkit LibraryLoader on every registerEvents call, and its Maven resolver asks
        // InetAddress.getLocalHost(). On macOS a host name missing from /etc/hosts makes each lookup wait 5 s
        // for mDNS, so the test JVM resolves names from this file only (docs/knowledge "Environment facts").
        // Paths reach the tests through argument providers that declare them as inputs by content, so the
        // checkout's location is not part of the build cache key.
        jvmArgumentProviders.add(SystemPropertyFile("jdk.net.hosts.file",
            layout.projectDirectory.file("src/test/hosts")))
        // @TempDir folders (SQLite files, MockBukkit's data folders) go under build/tmp/<task> rather than the system
        // temporary folder, which is often memory (tmpfs) and then hides what fsync costs on a disk.
        jvmArgumentProviders.add(TemporaryFolder(temporaryDir))
    }
    test {
        // The opt-in benchmarks, and the check that replays an exported history, only count as tests when one of
        // their variables is set; so do the integration tests that need a database engine (@Tag("engines")). A
        // skipped test is therefore always one that should have run.
        val benchmarks = variableNames("HAWKEYE_BENCH_") + variableNames("HAWKEYE_REPLAY_")
        if (benchmarks.isEmpty()) {
            exclude(benchmarkClasses)
            // A test that hangs fails the build instead of holding the machine.
            timeout.set(Duration.ofMinutes(30))
        }
        val servers = variableNames("HAWKEYE_TEST_") - setOf("HAWKEYE_TEST_FORKS", "HAWKEYE_TEST_HEAP")
        if (servers.isEmpty()) {
            useJUnitPlatform { excludeTags("engines") }
        }
        // Gradle cannot see whether a server, an export or a kept database is still the same, so a run that was given
        // one is never answered by the results of an earlier run, nor kept for a later one.
        val external = benchmarks.isNotEmpty() || servers.isNotEmpty()
        outputs.upToDateWhen { !external }
        outputs.doNotCacheIf("it reads what HAWKEYE_* variables name") { external }
        // HAWKEYE_TEST_ALL=1 (Jenkins, scripts/tests/engines.sh): no test may be skipped, whether for a missing server
        // or because MockBukkit lacks a method.
        val all = providers.environmentVariable("HAWKEYE_TEST_ALL").map { it == "1" }.orElse(false)
        doLast(FailOnSkipped(reports.junitXml.outputLocation, all))
        // Test classes run in parallel worker JVMs (MockBukkit and Moss's context are static, so one JVM runs one
        // class at a time). A worker peaks at about 1.1 GiB resident with the default 512 MiB heap, mostly class
        // metadata and native SQLite and zstd memory: half the cores, at most 4 workers and at most one per
        // 1.5 GiB of memory beyond 3 GiB for Gradle itself (docs/knowledge "Build facts"). Every worker pays the
        // cold MockBukkit and Spring start (about 15 s of CPU) once, so forkEvery stays 0. HAWKEYE_TEST_FORKS=1
        // runs everything in one JVM, as the opt-in benchmarks want.
        maxParallelForks = providers.environmentVariable("HAWKEYE_TEST_FORKS").orNull?.toInt() ?: testForks()
        // The opt-in storage benchmarks hold whole segments of events in memory: HAWKEYE_TEST_HEAP=3g.
        maxHeapSize = providers.environmentVariable("HAWKEYE_TEST_HEAP").orNull ?: "512m"
        // HawkeyePluginLoaderTest compares the loader's coordinates with the catalog.
        val runtimeLibraries = listOf(libs.hikari, libs.sqlite, libs.mariadb, libs.postgresql, libs.caffeine,
            libs.lettuce, libs.zstd, libs.re2j).joinToString(",") { library -> library.get().toString() }
        inputs.property("hawkeyeRuntimeLibraries", runtimeLibraries)
        systemProperty("hawkeye.runtime.libraries", runtimeLibraries)
        // ServerNettyTest runs the Redis client on the Netty of the servers.
        jvmArgumentProviders.add(SystemPropertyClasses("hawkeye.netty.oldest", nettyOldest))
        jvmArgumentProviders.add(SystemPropertyClasses("hawkeye.netty.newest", nettyNewest))
        // ApiConditionTest checks that every newerApi class is gated.
        jvmArgumentProviders.add(SystemPropertyClasses("hawkeye.newerApi.classes", newerApi.output.classesDirs))
        // ArchitectureTest and ApiConditionTest import the classes the jar ships from these directories
        // (support.PluginClasses) instead of searching the whole test class path.
        jvmArgumentProviders.add(pluginClasses)
    }
    // The shipped jar: build/libs/<pluginName>-<version>.jar (Hawkeye-26.4.jar, Hawkeye-26.4.B12.jar) with our
    // classes and the relocated engine only.
    shadowJar {
        archiveBaseName.set(pluginName)
        archiveClassifier.set("")
        from(newerApi.output)
        from(buildInfo)

        // Paper provides itself and the loader resolves the engine's libraries: only the engine is bundled.
        dependencies {
            include(dependency("gg.moonrise.engine:plugin-engine-paper:.*"))
        }

        // The engine moves under our package so Moss's scan (main class package only) finds its beans; its
        // async command registry is replaced by command.registry.HawkeyeCommandRegistry.
        exclude("gg/moonrise/engine/paper/command/PaperCommandRegistry.class")
        relocate("gg.moonrise.engine", "$basePackage.libs.engine")
    }
}

// What the benchmarks of benchmarkSmoke read, made up on the spot: a CoreProtect database and an export of one.
val syntheticHistory = tasks.register<JavaExec>("syntheticHistory") {
    description = "Writes the made-up CoreProtect history that benchmarkSmoke replays and imports."
    val folder = layout.buildDirectory.dir("benchmark-smoke/history")
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("$basePackage.core.storage.benchmark.replay.SyntheticHistory")
    args(folder.get().asFile.path)
    outputs.dir(folder)
    doFirst { folder.get().asFile.deleteRecursively() }
}

val benchmarkSmoke = tasks.register<Test>("benchmarkSmoke") {
    description = "Runs every benchmark once on small made-up data, to see that it works. Its figures mean nothing."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    include(benchmarkClasses)
    dependsOn(syntheticHistory)
    mustRunAfter(tasks.test)
    // One JVM: a benchmark that needs another's database runs after it (@Order).
    maxParallelForks = 1
    maxHeapSize = "2g"
    timeout.set(Duration.ofMinutes(20))
    val run = layout.buildDirectory.dir("benchmark-smoke/run").get().asFile
    val history = syntheticHistory.get().outputs.files.singleFile
    val settings = mapOf(
        "HAWKEYE_BENCH_ROUNDS" to 1,
        "HAWKEYE_BENCH_DIR" to run,
        // One full segment of 262,144 is packed while the events come in.
        "HAWKEYE_BENCH_EVENTS" to 270_000,
        "HAWKEYE_BENCH_DAYS" to 1,
        "HAWKEYE_BENCH_ITEM_EVENTS" to 150_000,
        "HAWKEYE_BENCH_ITEM_DB" to run.resolve("item-text"),
        "HAWKEYE_BENCH_ARCHIVE" to run,
        "HAWKEYE_BENCH_ARCHIVE_SEGMENTS" to 3,
        "HAWKEYE_BENCH_REPACK" to run.resolve("archive-read/hawkeye.db"),
        "HAWKEYE_BENCH_REPACK_SEGMENTS" to 2,
        "HAWKEYE_BENCH_REPACK_OUT" to run,
        "HAWKEYE_BENCH_SEGMENT" to run,
        "HAWKEYE_BENCH_LOCKS" to run.resolve("locks"),
        "HAWKEYE_BENCH_LOCKS_SEGMENTS" to 8,
        "HAWKEYE_BENCH_TEXT_PACK" to run.resolve("text-pack"),
        "HAWKEYE_BENCH_TEXT_PACK_SEGMENTS" to 500,
        "HAWKEYE_BENCH_TEXT_PACK_TRIGRAMS" to 2_000,
        "HAWKEYE_BENCH_TEXT_PACK_PASSES" to 2,
        "HAWKEYE_BENCH_CAPTURE" to run.resolve("capture.txt"),
        "HAWKEYE_BENCH_WRITER" to run.resolve("writer.txt"),
        "HAWKEYE_BENCH_COREPROTECT" to history.resolve("coreprotect/database.db"),
        "HAWKEYE_REPLAY_DUMP" to history.resolve("dump"),
        "HAWKEYE_REPLAY_KEEP" to 1,
        "HAWKEYE_REPLAY_LOOKUPS" to 1,
        "HAWKEYE_REPLAY_THREADS" to 2,
        "SQLITE_TMPDIR" to temporaryDir,
    )
    outputs.upToDateWhen { false }
    outputs.doNotCacheIf("a smoke run is only worth what it runs") { true }
    doFirst {
        run.deleteRecursively()
        run.mkdirs()
        // Only now: set earlier, the whole environment would go into the configuration cache, passwords too.
        (this as Test).environment.keys.removeIf { it.startsWith("HAWKEYE_BENCH_") || it.startsWith("HAWKEYE_REPLAY_") }
        environment(settings)
    }
    doLast(FailOnSkipped(reports.junitXml.outputLocation, provider { true }))
    // What each benchmark writes at its end.
    val figures = listOf("report.json", "item-text-report.json", "item-search.tsv", "archive-read.tsv",
        "rollback-plan.tsv", "segment-repack.tsv", "segment-codec.tsv", "locks/report.txt", "text-pack/report.txt",
        "capture.txt", "writer.txt", "import-report.json", "replay-report.json", "lookup-report.json")
    doLast {
        val missing = figures.filter { run.resolve(it).length() == 0L }
        if (missing.isNotEmpty()) {
            throw GradleException("no figures in $missing of $run")
        }
        run.deleteRecursively()
    }
}

// Not part of `check`: it only holds after a run of everything, with the servers of scripts/tests/engines.sh.
tasks.register<JavaExec>("verifyTestReports") {
    jvmArgumentProviders.add(pluginClasses)
    // As in the run it checks: every engine is a row of its own, and no variable of the machine sets up a benchmark.
    // Set late for the same reason as in benchmarkSmoke.
    doFirst {
        (this as JavaExec).environment.keys
            .removeIf { it.startsWith("HAWKEYE_BENCH_") || it.startsWith("HAWKEYE_REPLAY_") }
        environment("HAWKEYE_TEST_ALL", 1)
    }
    description = "Checks that every test and benchmark is in the reports of `test` and `benchmarkSmoke`, and passed."
    group = "verification"
    mustRunAfter(tasks.test, benchmarkSmoke)
    dependsOn(tasks.testClasses)
    classpath = testInventory.runtimeClasspath
    mainClass.set("$basePackage.support.reports.TestReports")
    args(sourceSets.test.get().java.classesDirectory.get().asFile.path)
    args(listOf("test", "benchmarkSmoke").map { layout.buildDirectory.dir("test-results/$it").get().asFile.path })
}

/** The names of the environment variables that begin with [prefix] and are set: neither blank nor 0. */
fun variableNames(prefix: String): List<String> =
    providers.of(VariableNames::class) { parameters.prefix.set(prefix) }.get()

/** Names only: a value may be an address with a password, and Gradle keeps the values that a build script reads. */
abstract class VariableNames : ValueSource<List<String>, VariableNames.Parameters> {
    interface Parameters : ValueSourceParameters {
        val prefix: Property<String>
    }

    override fun obtain(): List<String> =
        System.getenv().filter { (name, value) ->
            name.startsWith(parameters.prefix.get()) && value.isNotBlank() && value != "0"
        }.keys.sorted()
}

/** Fails a run whose reports hold no test, or a skipped one, and names each. */
class FailOnSkipped(private val results: Provider<Directory>, private val enabled: Provider<Boolean>) : Action<Task> {
    override fun execute(task: Task) {
        if (!enabled.get()) {
            return
        }
        val parser = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }.newDocumentBuilder()
        val tests = results.get().asFileTree.matching { include("TEST-*.xml") }.flatMap { file ->
            val cases = parser.parse(file).getElementsByTagName("testcase")
            (0 until cases.length).map { cases.item(it) as Element }
        }
        if (tests.isEmpty()) {
            throw GradleException("no test in the reports of ${results.get()}")
        }
        val skipped = tests.filter { it.getElementsByTagName("skipped").length > 0 }
            .map { "${it.getAttribute("classname")}: ${it.getAttribute("name")}" }
        if (skipped.isNotEmpty()) {
            throw GradleException("${skipped.size} skipped test(s):\n" + skipped.joinToString("\n"))
        }
    }
}

/** Test workers for this machine: half the cores, at most 4, and at most one per 1.5 GiB beyond 3 GiB. */
fun testForks(): Int {
    val memory = (ManagementFactory.getOperatingSystemMXBean() as OperatingSystemMXBean).totalMemorySize
    val byMemory = ((memory - (3L shl 30)) / (3L shl 29)).toInt()
    return minOf(Runtime.getRuntime().availableProcessors() / 2, 4, byMemory).coerceAtLeast(1)
}

/** `-D<name>=<absolute path>` for a test JVM, with the file an input by content only (relocatable). */
class SystemPropertyFile(
    @get:Input val name: String,
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) val file: RegularFile,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf("-D$name=${file.asFile.absolutePath}")
}

/** `-D<name>=<class directories>` for a test JVM, with the classes an input by content only (relocatable). */
class SystemPropertyClasses(
    @get:Input val name: String,
    @get:Classpath val classes: FileCollection,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf("-D$name=${classes.asPath}")
}

/** `-Djava.io.tmpdir=<folder>` for a test JVM; where temporary files go does not change the results. */
class TemporaryFolder(@get:Internal val folder: File) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf("-Djava.io.tmpdir=${folder.absolutePath}")
}

val verifyPluginJar = tasks.register("verifyPluginJar") {
    description = "Checks the plugin jar: entry points, relocated engine, expanded descriptor, one command registry, " +
        "Java $pluginRelease bytecode and the oldest supported api-version."
    group = "verification"
    val artifact = tasks.shadowJar.flatMap { it.archiveFile }
    val expectedVersion = project.version.toString()
    val expectedApiVersion = oldestMinecraft
    val release = pluginRelease
    val maxClassMajor = 44 + release
    val ours = basePackage.replace('.', '/') + "/"
    val mainClass = "$basePackage.${pluginName}Plugin"
    val loaderClass = "$basePackage.loader.${pluginName}PluginLoader"
    val registryClass = "${ours}command/registry/${pluginName}CommandRegistry.class"
    inputs.file(artifact)
    val marker = layout.buildDirectory.file("verifyPluginJar/ok")
    outputs.file(marker)

    doLast {
        val file = artifact.get().asFile
        ZipFile(file).use { jar ->
            val names = jar.entries().asSequence().map { it.name }.toList()
            listOf(
                mainClass.replace('.', '/') + ".class",
                loaderClass.replace('.', '/') + ".class",
                "${ours}libs/engine/paper/PaperPlugin.class",
                "${ours}libs/engine/paper/loader/PaperPluginLoader.class",
                "paper-plugin.yml",
                "hawkeye-build.json",
                // Spring lists a package's classes through its directory entry.
                ours,
            ).forEach { require(it in names) { "${file.name} is missing $it" } }

            val classes = names.filter { it.endsWith(".class") }
            val foreign = classes.filter { !it.startsWith(ours) }
            require(foreign.isEmpty()) {
                "only our classes and the relocated engine may be bundled, found ${foreign.take(5)}"
            }
            require(names.none { it.startsWith("gg/moonrise/engine/") }) { "the engine must be relocated" }
            val registries = classes.filter { it.endsWith("CommandRegistry.class") }
            require(registries == listOf(registryClass)) {
                "expected exactly our command registry $registryClass, found $registries"
            }
            // Paper 1.21.x runs on Java 21: a newer class file would fail to load there.
            val tooNew = classes.filter { name ->
                val header = jar.getInputStream(jar.getEntry(name)).use { it.readNBytes(8) }
                ((header[6].toInt() and 0xff) shl 8 or (header[7].toInt() and 0xff)) > maxClassMajor
            }
            require(tooNew.isEmpty()) { "classes newer than Java $release: ${tooNew.take(5)}" }

            val yml = jar.getInputStream(jar.getEntry("paper-plugin.yml")).use { it.readBytes().decodeToString() }
            require("version: '$expectedVersion'" in yml) { "paper-plugin.yml version not expanded" }
            require("main: $mainClass" in yml) { "paper-plugin.yml main is not $mainClass" }
            require("loader: $loaderClass" in yml) { "paper-plugin.yml loader is not $loaderClass" }
            require("api-version: '$expectedApiVersion'" in yml) {
                "paper-plugin.yml api-version is not '$expectedApiVersion', the oldest API main compiles against " +
                    "(paperOldest in gradle/libs.versions.toml); move both together"
            }
        }
        marker.get().asFile.writeText("ok\n")
    }
}

tasks.check {
    dependsOn(verifyPluginJar)
}

// Publishes the plugin jar to the Moonrise Nexus on request (`./gradlew publish -Pversion=26.4` with
// nexusUsername/nexusPassword); no CI does it. Snapshot versions go to maven-snapshots.
publishing {
    publications {
        create<MavenPublication>("plugin") {
            from(components["shadow"])
        }
    }
    repositories {
        maven {
            name = "nexus"
            val repository = if (version.toString().endsWith("-SNAPSHOT")) "maven-snapshots" else "maven-releases"
            url = uri("https://repo.moonrise.gg/repository/$repository/")
            credentials {
                username = findProperty("nexusUsername") as String?
                password = findProperty("nexusPassword") as String?
            }
        }
    }
}

// Uploads the plugin jar to Modrinth as a version of the project `hawkeye` (docs/knowledge/README.md "Release facts"):
// release.yml for every GitHub release, modrinth-dev-build.yml for every push to main. By hand:
// `MODRINTH_TOKEN=... ./gradlew modrinth -Pversion=26.4`; MODRINTH_DEBUG=true prints the upload instead of sending it.
// A release or hotfix (26.4, 26.4.1) is a Modrinth release, anything else an alpha; the workflows set the type,
// number, name and changelog through the MODRINTH_* variables.
val stableVersion = Regex("""\d{2}\.[1-4](\.\d+)?""").matches(version.toString())
modrinth {
    token.set(providers.environmentVariable("MODRINTH_TOKEN"))
    projectId.set(providers.environmentVariable("MODRINTH_PROJECT_ID").orElse("hawkeye"))
    versionNumber.set(providers.environmentVariable("MODRINTH_VERSION_NUMBER").orElse(version.toString()))
    versionName.set(providers.environmentVariable("MODRINTH_VERSION_NAME").orElse("$pluginName $version"))
    versionType.set(providers.environmentVariable("MODRINTH_VERSION_TYPE").orElse(if (stableVersion) "release" else "alpha"))
    changelog.set(providers.environmentVariable("MODRINTH_CHANGELOG")
        .orElse("See [CHANGELOG.md](https://github.com/ericlmao/hawkeye/blob/main/CHANGELOG.md)."))
    uploadFile.set(tasks.shadowJar)
    gameVersions.addAll(providers.gradleProperty("modrinth.gameVersions")
        .map { versions -> versions.split(",").map(String::trim).filter(String::isNotEmpty) })
    // paper-plugin.yml: Paper and its forks only, Folia included (folia-supported: true).
    loaders.addAll("paper", "folia", "purpur")
    debugMode.set(providers.environmentVariable("MODRINTH_DEBUG").map { it == "true" }.orElse(false))
}

tasks.named("modrinth") {
    dependsOn(verifyPluginJar)
    // Minotaur 2.10.0 reads Task.project while it runs.
    notCompatibleWithConfigurationCache("Minotaur reads Task.project at execution time")
}
