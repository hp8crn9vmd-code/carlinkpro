#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
if [[ ! -f .deps/r8.jar ]]; then
    curl -fsSL --retry 2 https://dl.google.com/dl/android/maven2/com/android/tools/r8/8.7.18/r8-8.7.18.jar -o .deps/r8.jar.tmp
    mv .deps/r8.jar.tmp .deps/r8.jar
fi
echo '58366f77067207c39a17d469de7b05701d2877212a9c55201bcb0af43e59e903  .deps/r8.jar' | sha256sum -c -
echo '4566663c3876e022b4fa4ced8c8697c4ab1688267f090114fd92d027b32e619b  .deps/api35.jar' | sha256sum -c -
sha256sum -c dependencies.sha256
klib="$(dirname "$(realpath "$(command -v kotlinc)")")/../lib"
java -cp .deps/r8.jar com.android.tools.r8.D8 --release --min-api 29 --lib .deps/api35.jar \
    --output build/android-check.zip build/carlinkpro.jar build/device.jar \
    "$klib/kotlin-stdlib.jar" .deps/kotlinx-coroutines-core-jvm-1.10.1.jar
unzip -t build/android-check.zip
