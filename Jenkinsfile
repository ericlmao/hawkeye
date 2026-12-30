pipeline {
    agent any

    options {
        skipDefaultCheckout(true)
        buildDiscarder(logRotator(numToKeepStr: '25'))
        // A build takes about 10 minutes, the first one on an agent some more to download the database servers.
        timeout(time: 60, unit: 'MINUTES')
    }

    stages {
        stage('Checkout') {
            steps {
                checkout scm
                // Whatever fails from here on, no report of an earlier build is taken for one of this build.
                sh 'rm -rf build/test-results/test build/test-results/benchmarkSmoke'
            }
        }

        stage('Verify Java 25') {
            steps {
                sh '''
                    set -eu

                    if ! command -v java >/dev/null 2>&1; then
                        echo "Hawkeye requires Java 25, but Java is not installed on this Jenkins agent." >&2
                        exit 1
                    fi

                    java_major="$(java -XshowSettings:properties -version 2>&1 \
                        | sed -n 's/^[[:space:]]*java.version = \\([0-9][0-9]*\\).*/\\1/p')"

                    if [ "$java_major" != "25" ]; then
                        echo "Hawkeye requires Java 25. The Jenkins agent reports:" >&2
                        java -version
                        exit 1
                    fi

                    java -version
                '''
            }
        }

        // Jenkins sets BUILD_NUMBER, so build.gradle.kts versions the jar year.quarter.B<build> (26.4.B25):
        // paper-plugin.yml, /he help and the startup line show it.
        // The jar is built and archived first, without tests, so it is available within seconds.
        // The stages share one Gradle daemon instead of each starting a cold one (gradle.properties sets JVM
        // arguments, so --no-daemon started a single-use daemon per stage anyway); it stops itself after two idle
        // minutes, so nothing outlives the job for long.
        // No `clean`: Gradle's up-to-date checks, the build cache and the configuration cache
        // (gradle.properties) keep incremental builds correct and skip work that did not change.
        // The jar is named after its version (Hawkeye-26.4.B12.jar). Every jar already in build/libs is deleted
        // first: an earlier build's Hawkeye jar, or another project's (a Jenkins job once archived another
        // plugin's jars from a reused workspace), so only this build's jar is archived; archiving fails if it is missing.
        // hawkeye-update.json describes that jar: servers with auto-update-type dev read it and the jar from the last
        // stable build of main (core.update.PublicSources), so neither may move or change its name.
        stage('Build') {
            steps {
                sh '''
                    set -eu
                    if [ -d build/libs ]; then
                        find build/libs -maxdepth 1 -type f -name '*.jar' -print -delete
                    fi
                    ./gradlew --console=plain -Dorg.gradle.daemon.idletimeout=120000 shadowJar updateManifest
                '''
                archiveArtifacts artifacts: 'build/libs/Hawkeye-*.jar, build/libs/hawkeye-update.json', fingerprint: true
            }
        }

        // Everything else `build` does: the tests, the ArchUnit layer check and verifyPluginJar.
        // engines.sh starts the database servers of the integration tests as plain processes of this build and stops
        // them afterwards. It keeps the unpacked servers in ~/.cache/hawkeye-engines, so only the first build
        // downloads them. A failure or a skipped test fails the build; the benchmarks still run then, for their reports.
        // A benchmark variable of the agent would make this stage run the benchmarks too, on whatever it names, and
        // without a time limit: they are for the next stage, which sets its own.
        stage('Test') {
            steps {
                catchError(buildResult: 'FAILURE', stageResult: 'FAILURE', catchInterruptions: false) {
                    sh '''
                        unset $(env | grep -oE '^HAWKEYE_(BENCH|REPLAY)_[A-Za-z0-9_]*')
                        scripts/tests/engines.sh ./gradlew --console=plain -Dorg.gradle.daemon.idletimeout=120000 build
                    '''
                }
            }
        }

        // Every benchmark once on small made-up data, then the check that each test and benchmark there is has a report
        // of this build and passed.
        stage('Benchmarks') {
            steps {
                sh './gradlew --console=plain -Dorg.gradle.daemon.idletimeout=120000 --continue benchmarkSmoke verifyTestReports'
            }
        }
    }

    post {
        always {
            // No reports at all fail the build too.
            junit testResults: 'build/test-results/test/TEST-*.xml, build/test-results/benchmarkSmoke/TEST-*.xml'
        }
    }
}
