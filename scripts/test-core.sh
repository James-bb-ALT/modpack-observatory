#!/usr/bin/env bash
# Run observatory-core tests: builds (javac, stdlib only) then runs the
# JUnit-free CoreTests harness. Exits non-zero on any test failure.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
"$ROOT/scripts/build-core.sh"

echo "Running CoreTests..."
java -cp "$ROOT/core/build/classes:$ROOT/core/build/test-classes" dev.observatory.core.CoreTests

echo "Running WorldgenTests..."
java -cp "$ROOT/core/build/classes:$ROOT/core/build/test-classes" dev.observatory.core.WorldgenTests

echo "Running MemoryTests..."
java -cp "$ROOT/core/build/classes:$ROOT/core/build/test-classes" dev.observatory.core.MemoryTests

echo "Running M6Tests..."
java -cp "$ROOT/core/build/classes:$ROOT/core/build/test-classes" dev.observatory.core.M6Tests
