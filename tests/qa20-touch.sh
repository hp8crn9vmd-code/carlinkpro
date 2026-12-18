#!/usr/bin/env bash
# QA-20 / QA-21: touch geometry against an exact-fraction oracle and UIBC multi-touch parsing.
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
 unset ANDROID_HOME
 python3 tools/dependency_cache.py --offline
 ./sdk/build.sh
 sha256sum -c "$root/tools/artifacts.sha256"
 mkdir aar; unzip -q sdk/build/carlinkpro.aar -d aar
 cp="aar/classes.jar:build/carlinkpro.jar"
 kotlinc -jvm-target 17 -cp "$cp" tests/QA20Touch.kt -d qa20.jar
 timeout 300s kotlin -J-Xmx256m -cp "qa20.jar:$cp" QA20TouchKt "${QA20_POINTS:-10000}"
)
./project check
git diff --exit-code HEAD
