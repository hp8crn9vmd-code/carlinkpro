#!/usr/bin/env bash
# RT-01: approved runtime optimization of the TS/RTP media path. Differential test against the pinned
# original streamer, table CRC equivalence and an interleaved before/after benchmark.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd -P)
cd "$root"
./project check
scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
source tools/targets.sh
work="$scratch/build"
mkdir "$work"
git archive HEAD | tar -xf - -C "$work"
mkdir -p "$work/$(dirname "$cache")"
cp -a --reflink=auto "$cache" "$work/$cache"
(
 cd "$work"
 python3 tools/dependency_cache.py --offline
 ./build.sh
 cp="build/carlinkpro.jar:$(cut -c67- dependencies.sha256 | paste -sd:)"
 kotlinc -jvm-target 17 -cp "$cp" tests/RT01Streamer.kt tests/RT01Bench.kt tests/reference/TsRtpStreamer.kt -d rt01.jar
 timeout 300s kotlin -J-Xmx512m -cp "rt01.jar:$cp" RT01StreamerKt "${RT01_CASES:-600}"
 timeout 300s kotlin -J-Xmx256m -cp "rt01.jar:$cp" RT01BenchKt
)
./project check
git diff --exit-code HEAD
