#!/usr/bin/env bash
# Publishes the Knotengruen libraries to <repo>/build/repo, then builds this standalone consumer with the reference
# consumer toolchain (Gradle 8.4, AGP 7.4.0, Kotlin 2.0.21, Java 8 bytecode, compileSdk 33, minSdk 31, its
# pinned kotlinx/Ktor 2/Koin/OkHttp versions): dependency check (no pinned version raised, no Ktor 3 / OkHttp 5,
# Knotengruen and its dependencies Java 8 bytecode), AAR metadata check, compilation, debug APK and R8 release APK, and
# a unit test with the published test support.
# Usage: samples/android-compat-consumer/verify.sh [extra Gradle args for the consumer build]
# (or ./gradlew compatConsumerCheck from the checkout root)
# Gradle 8.4 runs on JDK 11..20: set KNOTENGRUEN_CONSUMER_JAVA_HOME, otherwise tools/gradle-jdk.sh looks one up.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"

# the consumer is a separate build: reuse the checkout's SDK location unless one is configured for it
if [ -z "${ANDROID_HOME:-}" ] && [ ! -f "$here/local.properties" ] && [ -f "$root/local.properties" ]; then
    sdk_dir="$(sed -n 's/^sdk.dir=//p' "$root/local.properties")"
    [ -n "$sdk_dir" ] && export ANDROID_HOME="$sdk_dir"
fi

consumer_java="${KNOTENGRUEN_CONSUMER_JAVA_HOME:-$("$root/tools/gradle-jdk.sh")}"

# KNOTENGRUEN_SKIP_PUBLISH=1: the caller already published (root task compatConsumerCheck depends on the publish tasks)
if [ "${KNOTENGRUEN_SKIP_PUBLISH:-}" != 1 ]; then
    JAVA_HOME="$consumer_java" "$root/gradlew" -p "$root" publishAllPublicationsToLocalRepoRepository
fi
# SNAPSHOTs from a file repository: always re-resolve so the consumer sees what was just published
JAVA_HOME="$consumer_java" "$here/gradlew" -p "$here" --refresh-dependencies \
    :app:verifyConsumerDependencies \
    :app:checkDebugAarMetadata :app:checkReleaseAarMetadata :app:assembleDebug :app:assembleRelease \
    :app:testDebugUnitTest "$@"

ls -l "$here"/app/build/outputs/apk/*/*.apk
