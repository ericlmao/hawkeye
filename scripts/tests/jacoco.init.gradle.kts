// Adds JaCoCo coverage to the test task without touching the build: docs/testing.md "Evidence".
//   ./gradlew -I scripts/tests/jacoco.init.gradle.kts test --rerun
// The XML and CSV reports land in build/reports/jacoco/test/.
allprojects {
    apply(plugin = "jacoco")
    extensions.configure<JacocoPluginExtension> { toolVersion = "0.8.14" }
    tasks.withType<Test>().configureEach {
        finalizedBy("jacocoTestReport")
    }
    tasks.withType<JacocoReport>().configureEach {
        reports {
            xml.required.set(true)
            csv.required.set(true)
            html.required.set(false)
        }
    }
    // pit.sh reads the test class path from here.
    tasks.register("printTestClasspath") {
        val sourceSets = project.extensions.getByType<SourceSetContainer>()
        val classpath = sourceSets["test"].runtimeClasspath
        val out = project.layout.buildDirectory.file("test-classpath.txt")
        dependsOn("testClasses")
        doLast { out.get().asFile.writeText(classpath.asPath + "\n") }
    }
}
