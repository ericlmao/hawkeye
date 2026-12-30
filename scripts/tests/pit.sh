#!/usr/bin/env bash
# Mutation testing on chosen classes (docs/testing.md "Evidence"). Run it on the commit before and after a test
# change and compare the KILLED mutants in the two mutations.csv files.
#   scripts/tests/pit.sh <out-dir> '<target classes glob>' '<target tests glob>' [threads] [extra PIT args...]
#   scripts/tests/pit.sh ~/.cache/pit/after 'gg.moonrise.hawkeye.core.storage.segment.*' 'gg.moonrise.hawkeye.*'
# On a shared host wrap it like any heavy command (rtk proxy t3-build scripts/tests/pit.sh ...).
# The tests get the JDK, class path, system properties and other JVM arguments of the build's `test` task
# (pit.init.gradle.kts), and Gradle fails here when it cannot build them. More JVM arguments: --jvmArgs at the end.
# PIT and its runner come from Maven Central into ~/.cache/hawkeye-pit. Scope the classes: every surviving mutant
# re-runs every covering test, and plugin-boot tests cover most classes, so a whole-codebase run takes many hours.
set -euo pipefail
OUT=$1; CLASSES=$2; TESTS=$3; THREADS=${4:-2}; shift $(( $# < 4 ? $# : 4 ))
REPO=$(cd "$(dirname "$0")/../.." && pwd)
LIB=~/.cache/hawkeye-pit
mkdir -p "$LIB" "$OUT"
OUT=$(cd "$OUT" && pwd)
PIT=
for path in org/pitest/pitest/1.30.2/pitest-1.30.2.jar \
  org/pitest/pitest-entry/1.30.2/pitest-entry-1.30.2.jar \
  org/pitest/pitest-command-line/1.30.2/pitest-command-line-1.30.2.jar \
  org/pitest/pitest-junit5-plugin/1.2.3/pitest-junit5-plugin-1.2.3.jar \
  org/apache/commons/commons-text/1.13.1/commons-text-1.13.1.jar \
  org/apache/commons/commons-lang3/3.18.0/commons-lang3-3.18.0.jar; do
  jar=$LIB/$(basename "$path")
  if [ ! -f "$jar" ]; then
    curl -sSfL -o "$jar.$$" "https://repo1.maven.org/maven2/$path"
    mv "$jar.$$" "$jar"
  fi
  PIT+=$jar:
done
cd "$REPO"
./gradlew -q --no-configuration-cache -I scripts/tests/pit.init.gradle.kts writeTestJvm
# PIT splits its options at commas, so the arguments go in by file, and a comma in a path becomes the glob "?".
CODE=${REPO//,/?}/build/classes/java
exec "$(cat build/pit/java)" -cp "$PIT$(cat build/pit/classpath)" \
  org.pitest.mutationtest.commandline.MutationCoverageReport \
  --reportDir "$OUT" --targetClasses "$CLASSES" --targetTests "$TESTS" --threads "$THREADS" \
  --sourceDirs src/main/java,src/newerApi/java --mutableCodePaths "$CODE/main,$CODE/newerApi" \
  --excludedTestClasses "*Benchmark*,$(cat build/pit/not-tests)" \
  --timeoutConst 8000 --outputFormats XML,CSV --timestampedReports=false \
  --jvmArgs -Xmx1g,@build/pit/jvm.args "$@"
