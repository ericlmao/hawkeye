#!/usr/bin/env bash
# Builds HopperBench.jar against the paper-api jar Gradle resolved for Hawkeye (1.21.1).
# Usage: scripts/bench/hopper-bench/build.sh <out-dir>
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
out="${1:?out dir}"
api="$(find ~/.gradle/caches/modules-2 -name 'paper-api-1.21.1-R0.1-SNAPSHOT.jar' | head -1)"
cp="$api"
for dep in adventure-api adventure-key examination-api annotations bungeecord-chat; do
  cp="$cp:$(find ~/.gradle/caches/modules-2 -name "${dep}-*.jar" ! -name '*sources*' | head -1)"
done
work="$(mktemp -d "${out}/hopper-bench.XXXX")"
javac --release 21 -nowarn -cp "$cp" -d "$work" "$here"/src/gg/moonrise/hawkeye/bench/HopperBench.java
cp "$here/plugin.yml" "$work/"
jar cf "$out/HopperBench.jar" -C "$work" .
rm -rf "$work"
echo "$out/HopperBench.jar"
