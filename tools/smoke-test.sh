#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
scratch_dir=$(mktemp -d)
trap 'rm -rf "$scratch_dir"' EXIT
mkdir -p "$scratch_dir/frames" "$scratch_dir/classes"
python3 tools/tests/make_frames.py "$scratch_dir/frames"
java_sources=app/src/main/java/fr/elotoha/coinche
javac -d "$scratch_dir/classes" "$java_sources/"{Game,CardReader,CardLocator,CardOutlines,CardVision,PrintedIndices,CardTracker}.java tools/tests/Smoke.java
java -cp "$scratch_dir/classes" fr.elotoha.coinche.Smoke app/src/main/assets/glyphs.bin "$scratch_dir/frames"
