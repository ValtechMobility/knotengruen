#!/usr/bin/env bash
# Publishes the Knotengruen libraries to <repo>/build/repo (unless KNOTENGRUEN_SKIP_PUBLISH=1), then builds
# this standalone Kotlin/JS consumer with the baseline toolchain (Gradle 8.4, Kotlin 2.0.21, JS IR executable on
# Node.js with TypeScript definitions, its pinned kotlinx/KotlinCrypto/Ktor 2.1.3 versions): dependency check, jvm and
# js compilation, the jvm and js tests of the published test support, then runs the Node.js program
# (inject -> change -> debug flow from our js klibs; prints CONSUMER OK).
# Usage: samples/js-compat-consumer/verify.sh [extra Gradle args] (or ./gradlew compatConsumerCheck from the root)
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
consumer_java="${KNOTENGRUEN_CONSUMER_JAVA_HOME:-$("$root/tools/gradle-jdk.sh")}"

if [ "${KNOTENGRUEN_SKIP_PUBLISH:-}" != 1 ]; then
    JAVA_HOME="$consumer_java" "$root/gradlew" -p "$root" publishAllPublicationsToLocalRepoRepository
fi
out="$(mktemp)"
trap 'rm -f "$out"' EXIT
# SNAPSHOTs from a file repository: always re-resolve so the consumer sees what was just published
JAVA_HOME="$consumer_java" "$here/gradlew" -p "$here" --refresh-dependencies \
    verifyConsumerDependencies compileKotlinJvm jvmTest jsNodeTest jsNodeProductionRun "$@" | tee "$out"
grep -q '^CONSUMER OK$' "$out" || { echo "js-compat-consumer: the Node.js program did not print CONSUMER OK" >&2; exit 1; }
ls "$here"/build/compileSync/js/main/productionExecutable/kotlin/*.d.ts
