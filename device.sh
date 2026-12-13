#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
./verify.sh
sha256sum -c dependencies.sha256
api=.deps/api35.jar
if [[ ! -f $api ]]; then
    sdk="${ANDROID_HOME:-}/platforms/android-35/android.jar"
    if [[ -n ${ANDROID_HOME:-} && -f $sdk ]]; then
        cp "$sdk" "$api.tmp"
    else
        curl -fsSL --retry 2 https://dl.google.com/android/repository/platform-35_r02.zip -o .deps/platform.zip
        echo '0988cacad01b38a18a47bac14a0695f246bc76c1b06c0eeb8eb0dc825ab0c8e0  .deps/platform.zip' | sha256sum -c -
        unzip -p .deps/platform.zip android-35/android.jar > "$api.tmp"
    fi
    mv "$api.tmp" "$api"
fi
echo "4566663c3876e022b4fa4ced8c8697c4ab1688267f090114fd92d027b32e619b  $api" | sha256sum -c -
kotlinc device engine/device -Xfriend-paths=build/carlinkpro.jar -cp "build/carlinkpro.jar:$api:$(cut -c67- dependencies.sha256|paste -sd:)" -d build/device.jar
