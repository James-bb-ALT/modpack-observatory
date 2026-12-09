#!/usr/bin/env bash
# Build observatory-core: compile main + test sources with javac (Java 17,
# stdlib only) and package the core jar. No Gradle / no network required.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CORE="$ROOT/core"
BUILD="$CORE/build"
CLASSES="$BUILD/classes"
TEST_CLASSES="$BUILD/test-classes"
JAR="$BUILD/libs/observatory-core-0.1.0.jar"

if ! command -v javac >/dev/null 2>&1; then
  echo "ERROR: javac not found. Install JDK 17 (e.g. apt install openjdk-17-jdk-headless)." >&2
  exit 1
fi

JAVA_VER="$(javac -version 2>&1 | grep -o '[0-9]*' | head -1)"
if [ "${JAVA_VER:-0}" -lt 17 ]; then
  echo "ERROR: javac $JAVA_VER found, Java 17+ required." >&2
  exit 1
fi

mkdir -p "$CLASSES" "$TEST_CLASSES" "$(dirname "$JAR")"

echo "Compiling core main sources..."
find "$CORE/src/main/java" -name '*.java' > "$BUILD/main-sources.txt"
javac -encoding UTF-8 --release 17 -d "$CLASSES" @"$BUILD/main-sources.txt"

echo "Compiling core test sources..."
find "$CORE/src/test/java" -name '*.java' > "$BUILD/test-sources.txt"
javac -encoding UTF-8 --release 17 -cp "$CLASSES" -d "$TEST_CLASSES" @"$BUILD/test-sources.txt"

echo "Packaging $JAR ..."
jar --create --file "$JAR" --main-class dev.observatory.core.CoreTests -C "$CLASSES" .

echo "OK: $JAR"
