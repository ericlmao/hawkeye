// Writes down how the build starts the test JVM, for pit.sh: the JDK, class path, JVM arguments and test classes of
// the `test` task itself, so a property or library that build.gradle.kts gives the tests needs no second list here.
// It is separate from jacoco.init.gradle.kts because JaCoCo adds its agent to those arguments.
rootProject {
    tasks.register("writeTestJvm") {
        val test = project.tasks.named<Test>("test").get()
        val folder = project.layout.buildDirectory.dir("pit").get().asFile
        // All that the tests need, without running them.
        dependsOn(test.taskDependencies)
        doLast {
            folder.mkdirs()
            folder.resolve("java").writeText(test.javaLauncher.get().executablePath.asFile.path + "\n")
            folder.resolve("classpath").writeText(test.classpath.asPath + "\n")
            // A Java argument file, quoted: a value can have spaces and commas. PIT keeps its own heap size.
            folder.resolve("jvm.args").writeText(test.allJvmArgs.filterNot { it.startsWith("-Xmx") }
                .joinToString("") { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"\n" })
            // A glob for everything but the compiled tests ("~" starts a regular expression). '*' as the tests to run
            // would else have JUnit open the plugin's own classes too, some of which need a plugin the tests lack.
            val tests = sortedSetOf<String>()
            test.testClassesDirs.asFileTree.visit {
                if (name.endsWith(".class") && '$' !in name) {
                    tests.add(relativePath.pathString.removeSuffix(".class").replace("/", "\\."))
                }
            }
            folder.resolve("not-tests").writeText("~(?!(${tests.joinToString("|")})(\\$.*)?$).*\n")
        }
    }
}
