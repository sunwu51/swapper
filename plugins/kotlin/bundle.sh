#!/usr/bin/env bash
# Use a clean, isolated staging area, never the build user's installed plugins.
set -euo pipefail
cd "$(dirname "$0")/../.."
out="$PWD/plugins/kotlin/target"
stage="$out/bundle"
./mvnw -B -ntp -f plugins/kotlin/pom.xml clean package "-Dswapper.kotlin.dir=$stage"
test -s "$stage/plugins/swapper-classpath.jar"
test -s "$stage/kotlin-compiler-embeddable-2.4.21.jar"
test -s "$stage/kotlin-stdlib-2.4.21.jar"
jar c0f "$out/swapper-kotlin.jar" -C "$stage" .
