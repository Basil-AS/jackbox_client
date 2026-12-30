#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
javac --release 17 -encoding UTF-8 -d "$tmp" app/src/main/java/org/jackboxcheck/availability/core/*.java tests/CoreTest.java
java -cp "$tmp" org.jackboxcheck.availability.core.CoreTest
