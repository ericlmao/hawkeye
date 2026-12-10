#!/usr/bin/env bash
# Mutation testing on chosen classes (docs/testing.md "Evidence"). Run it on the commit before and after a test
# change and compare the KILLED mutants in the two mutations.csv files.
#   scripts/tests/pit.sh <out-dir> '<target classes glob>' '<target tests glob>' [threads] [extra PIT args...]
#   scripts/tests/pit.sh ~/.cache/pit/after 'gg.moonrise.hawkeye.core.storage.segment.*' 'gg.moonrise.hawkeye.*'
# On a shared host wrap it like any heavy command (rtk proxy t3-build scripts/tests/pit.sh ...).
# PIT and its runner come from Maven Central into ~/.cache/hawkeye-pit. Scope the classes: every surviving mutant
# re-runs every covering test, and plugin-boot tests cover most classes, so a whole-codebase run takes many hours.
set -euo pipefail
OUT=$1; CLASSES=$2; TESTS=$3; THREADS=${4:-2}; shift $(( $# < 4 ? $# : 4 ))
REPO=$(cd "$(dirname "$0")/../.." && pwd)
LIB=~/.cache/hawkeye-pit
mkdir -p "$LIB" "$OUT"
fetch() { [ -f "$LIB/$(basename "$1")" ] || curl -sfL -o "$LIB/$(basename "$1")" "https://repo1.maven.org/maven2/$1"; }
fetch org/pitest/pitest/1.30.2/pitest-1.30.2.jar
fetch org/pitest/pitest-entry/1.30.2/pitest-entry-1.30.2.jar
fetch org/pitest/pitest-command-line/1.30.2/pitest-command-line-1.30.2.jar
fetch org/pitest/pitest-junit5-plugin/1.2.3/pitest-junit5-plugin-1.2.3.jar
fetch org/apache/commons/commons-text/1.13.1/commons-text-1.13.1.jar
fetch org/apache/commons/commons-lang3/3.18.0/commons-lang3-3.18.0.jar
cd "$REPO"
./gradlew -q --no-configuration-cache -I scripts/tests/jacoco.init.gradle.kts printTestClasspath newerApiClasses
CP=$(cat build/test-classpath.txt)
# A Java 25 runtime: JAVA_HOME, else the one on PATH (the Gradle toolchain JDK lives under ~/.gradle/jdks).
JAVA=${JAVA_HOME:+$JAVA_HOME/bin/}java
# The same system properties the test task sets (build.gradle.kts); PIT's --jvmArgs splits on commas.
LIBS=$(sed -n 's/^\(hikari\|sqlite\|mariadb\|postgresql\|caffeine\|lettuce\|zstd\) = "\(.*\)"/\1 \2/p' gradle/libs.versions.toml \
  | while read -r name version; do sed -n "s/^$name = { module = \"\([^\"]*\)\".*/\1:$version/p" gradle/libs.versions.toml; done | paste -sd,)
export JAVA_TOOL_OPTIONS="-Djdk.net.hosts.file=$REPO/src/test/hosts -Dhawkeye.runtime.libraries=$LIBS -Dhawkeye.newerApi.classes=$REPO/build/classes/java/newerApi -Dhawkeye.plugin.classes=$REPO/build/classes/java/main:$REPO/build/classes/java/newerApi"
exec "$JAVA" -cp "$(ls "$LIB"/*.jar | paste -sd:):$CP" org.pitest.mutationtest.commandline.MutationCoverageReport \
  --reportDir "$OUT" --targetClasses "$CLASSES" --targetTests "$TESTS" --threads "$THREADS" \
  --sourceDirs src/main/java,src/newerApi/java \
  --mutableCodePaths "$REPO/build/classes/java/main,$REPO/build/classes/java/newerApi" \
  --excludedTestClasses '*Benchmark*' --timeoutConst 8000 --outputFormats XML,CSV --timestampedReports=false \
  --jvmArgs -Xmx1g "$@"
