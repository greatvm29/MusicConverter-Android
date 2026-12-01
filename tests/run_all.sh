#!/usr/bin/env bash
# Runs every check that does not need an Android SDK.
set -u
cd "$(dirname "$0")/.."
JAVAC="javac"; command -v javac >/dev/null 2>&1 || JAVAC="java -m jdk.compiler/com.sun.tools.javac.Main"
rc=0
echo "### 1. Kotlin static analysis"
python3 tests/kcheck.py app/src/main/java/com/musicconverter/app | sed -n '/^WARN\|^ERROR\|error(s)/p'
python3 tests/kcheck.py app/src/main/java/com/musicconverter/app >/dev/null || rc=1
echo; echo "### 2. Java core unit tests"
OUT=$(mktemp -d)
$JAVAC -encoding UTF-8 -d "$OUT" app/src/main/java/com/musicconverter/app/core/*.java \
      tests/java/com/musicconverter/app/core/CoreTests.java 2>&1 | grep -v JAVA_TOOL
java -Dfile.encoding=UTF-8 -cp "$OUT" com.musicconverter.app.core.CoreTests 2>&1 | grep -v JAVA_TOOL || rc=1
echo; echo "### 3. Real-MP3 integration tests (needs ffmpeg + ffprobe)"
if command -v ffmpeg >/dev/null && command -v ffprobe >/dev/null; then bash tests/integration.sh || rc=1; else echo "skipped: ffmpeg/ffprobe not installed"; fi
exit $rc
