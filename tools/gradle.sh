#!/bin/sh
# Runs Gradle offline with a Gradle home of its own. Never point this at ~/.gradle: Gradle's cleanup
# deletes entries there that other projects still use.
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
export GRADLE_USER_HOME="$ROOT/.gradle-home"
export JAVA_HOME="${FINGERSONFIRE_JAVA_HOME:-/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home}"
exec "${FINGERSONFIRE_GRADLE:-$ROOT/../gradle-9.9.4/bin/gradle}" --offline -p "$ROOT" "$@"
