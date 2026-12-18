#!/usr/bin/env bash
# QA-23 / QA-26 / QA-27: deterministic recovery cycles with thread, descriptor and heap accounting.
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
 cp="build/carlinkpro.jar:build/tests.jar:$(cut -c67- dependencies.sha256 | paste -sd:)"
 kotlinc -jvm-target 17 -cp "$cp" -Xfriend-paths=build/carlinkpro.jar,build/tests.jar tests/QA23Recovery.kt -d qa23.jar
 timeout 900s kotlin -J-Xmx256m -cp "qa23.jar:$cp" carlinkpro.QA23RecoveryKt "${QA23_CYCLES:-1000}"
)
./project check
git diff --exit-code HEAD
