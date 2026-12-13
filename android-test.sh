#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
./verify.sh
sha256sum -c dependencies.sha256
mkdir -p .deps/robo
libs=""
while read -r hash url; do
    f=".deps/robo/${url##*/}"
    if [[ ! -f $f ]]; then
        curl -fsSL --retry 2 "$url" -o "$f.tmp"
        mv "$f.tmp" "$f"
    fi
    echo "$hash  $f" | sha256sum -c - --quiet
    if [[ $f == *.aar ]]; then
        unzip -p "$f" classes.jar > "$f.jar"
        f="$f.jar"
    fi
    libs="$libs:$f"
done < integration/robolectric.lock
if [[ ! -f .deps/android.jar ]]; then
  curl -fsSL https://repo.maven.apache.org/maven2/org/robolectric/android-all/15-robolectric-12650502/android-all-15-robolectric-12650502.jar -o .deps/android.jar
fi
echo "6c0670454f6fcee9f1b17aa393e81d71bf26e7e6ae7c5777ed3924b062191d5b  .deps/android.jar" | sha256sum -c -
ln -sf ../android.jar .deps/robo/android-all-15-robolectric-12650502.jar
klib="$(dirname "$(realpath "$(command -v kotlinc)")")/../lib"
cp=build/device.jar:build/carlinkpro.jar:.deps/android.jar:$(cut -c67- dependencies.sha256|paste -sd:)$libs
kotlinc integration/android -cp "$cp" -Xfriend-paths=build/device.jar -d build/android-tests.jar
java --add-opens=java.base/java.io=ALL-UNNAMED -Drobolectric.offline=true -Drobolectric.usePreinstrumentedJars=false \
    -Drobolectric.dependency.dir="$PWD/.deps/robo" \
    -cp "build/android-tests.jar:$cp:$klib/kotlin-stdlib.jar:$klib/kotlin-reflect.jar" \
    org.junit.runner.JUnitCore carlinkpro.AdapterTest
