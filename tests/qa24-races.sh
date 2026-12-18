#!/usr/bin/env bash
# QA-24 close races and QA-25 fault injection share this runner: bash tests/qa24-races.sh [races|faults|all]
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd -P)
cd "$root"
what=${1:-races}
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
 kotlinc -jvm-target 17 -cp "$cp" -Xfriend-paths=build/carlinkpro.jar,build/tests.jar tests/QA24Races.kt tests/QA25Faults.kt -d qa24.jar
 if [[ $what != faults ]]; then timeout 900s kotlin -J-Xmx256m -cp "qa24.jar:$cp" carlinkpro.QA24RacesKt "${QA24_CYCLES:-1000}"; fi
 if [[ $what != races ]]; then timeout 900s kotlin -J-Xmx256m -cp "qa24.jar:$cp" carlinkpro.QA25FaultsKt "${QA25_ROUNDS:-25}"; fi
)
./project check
git diff --exit-code HEAD
