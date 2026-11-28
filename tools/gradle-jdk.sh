#!/usr/bin/env bash
# Prints a JAVA_HOME that can run Gradle 8.4 (JDK 11..20; Gradle 8.4's Kotlin DSL fails on JDK 21 with
# "Unknown Kotlin JVM target: 21"). Order: KNOTENGRUEN_GRADLE_JAVA_HOME, JAVA_HOME, then JDK 17 / 11 installs
# (sdkman, /usr/lib/jvm). Usage: JAVA_HOME="$(tools/gradle-jdk.sh)" ./gradlew ...
set -euo pipefail
java_major() { "$1/bin/java" -version 2>&1 | sed -n 's/.*version "\([0-9]*\)\(\.[0-9]*\)*.*/\1/p' | head -1; }
for candidate in "${KNOTENGRUEN_GRADLE_JAVA_HOME:-}" "${JAVA_HOME:-}" "$HOME"/.sdkman/candidates/java/17* /usr/lib/jvm/*17* \
    "$HOME"/.sdkman/candidates/java/11* /usr/lib/jvm/*11*; do
    [ -n "$candidate" ] && [ -x "$candidate/bin/java" ] || continue
    major="$(java_major "$candidate")"
    if [ -n "$major" ] && [ "$major" -ge 11 ] && [ "$major" -le 20 ]; then echo "$candidate"; exit 0; fi
done
echo "gradle-jdk.sh: no JDK 11..20 found for Gradle 8.4 (set KNOTENGRUEN_GRADLE_JAVA_HOME)" >&2
exit 1
