#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
./verify.sh
sha256sum -c dependencies.sha256
if [[ ! -f .deps/android.jar ]]; then
  curl -fsSL https://repo.maven.apache.org/maven2/org/robolectric/android-all/15-robolectric-12650502/android-all-15-robolectric-12650502.jar -o .deps/android.jar
fi
echo "6c0670454f6fcee9f1b17aa393e81d71bf26e7e6ae7c5777ed3924b062191d5b  .deps/android.jar" | sha256sum -c -
kotlinc device engine/device -Xfriend-paths=build/carlinkpro.jar -cp "build/carlinkpro.jar:.deps/android.jar:$(cut -c67- dependencies.sha256|paste -sd:)" -d build/device.jar
