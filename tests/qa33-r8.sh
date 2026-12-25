#!/usr/bin/env bash
# QA-33: R8 compatibility of the packaged SDK, without consumer keep rules for the library.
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
 d=.deps
 klib="$(dirname "$(realpath "$(command -v kotlinc)")")/../lib"
 # kotlin-stdlib's own Maven dependency, which Gradle resolves for every consumer.
 annotations=$d/annotations-13.0.jar
 if [[ ! -f $annotations ]]; then
   # Maven Central answers CI runners with 429 at busy times: try Google's mirror of it as well. The digest below decides.
   for maven in ${QA33_MAVEN:-https://maven-central.storage-download.googleapis.com/maven2 https://repo.maven.apache.org/maven2}; do
     curl -fsSL --retry 3 "$maven/org/jetbrains/annotations/13.0/annotations-13.0.jar" -o "$annotations" && break
   done
 fi
 echo "ace2a10dc8e2d5fd34925ecac03e4988b2c0f851650c94b8cef49ba1bd111478  $annotations" | sha256sum -c -
 aar=$scratch/aar
 mkdir "$aar"; unzip -q sdk/build/carlinkpro.aar -d "$aar"
 sdk=("$aar/classes.jar" "$aar/libs/carlinkpro.jar" "$aar/libs/device.jar")
 kotlinc tests/qa33/Consumer.kt -jvm-target 17 -cp "$d/api35.jar:$(IFS=:; echo "${sdk[*]}")" -d "$scratch/consumer.jar"
 for api in 29 35; do
   java -cp $d/r8.jar com.android.tools.r8.R8 --release --min-api $api --lib $d/api35.jar \
     --pg-conf tests/qa33/consumer.pro --pg-map-output "$scratch/map$api.txt" --output "$scratch/app$api.zip" \
     "$scratch/consumer.jar" "${sdk[@]}" "$klib/kotlin-stdlib.jar" $d/kotlinx-coroutines-core-jvm-1.10.1.jar "$annotations" \
     2> "$scratch/r8-$api.log" || { cat "$scratch/r8-$api.log"; exit 1; }
   if grep -i 'missing class\|error' "$scratch/r8-$api.log"; then exit 1; fi
   unzip -tq "$scratch/app$api.zip"
   grep -q 'carlinkpro.sdk.ProjectionSession' "$scratch/map$api.txt"
   grep -q 'carlinkpro.PhoneEngine\$Attempt -> ' "$scratch/map$api.txt"
   echo "QA-33 CarLink: minified release consumer at min API $api built with no SDK keep rules or missing classes"
 done
 # Run the original JVM suite against the R8-shrunk, optimized and obfuscated library classes.
 libs=()
 for jar in $d/junit-4.13.2.jar $d/hamcrest-core-1.3.jar $d/kotlinx-coroutines-test-jvm-1.10.1.jar $d/protobuf-java-3.25.5.jar \
     "$klib/kotlin-stdlib.jar" $d/kotlinx-coroutines-core-jvm-1.10.1.jar $d/json-20240303.jar "$annotations"; do libs+=(--lib "$jar"); done
 java -cp $d/r8.jar com.android.tools.r8.R8 --release --classfile --lib "$JAVA_HOME" "${libs[@]}" \
   --pg-conf tests/qa33/engine-suite.pro --output "$scratch/minified.jar" build/tests.jar build/carlinkpro.jar 2> "$scratch/r8-suite.log" \
   || { cat "$scratch/r8-suite.log"; exit 1; }
 cp="$(cut -c67- dependencies.sha256 | paste -sd:)"
 mapfile -t tests < <(find android engine -path '*/test/*.kt' | sort)
 classes=()
 for f in "${tests[@]}"; do classes+=("$(awk '/^package /{print $2}' "$f").$(basename "$f" .kt)"); done
 timeout 300s kotlin -cp "$scratch/minified.jar:$cp" org.junit.runner.JUnitCore "${classes[@]}" | tee "$scratch/suite.log"
 grep -q '^OK (129 tests)' "$scratch/suite.log"
 echo "QA-33 CarLink: 129/129 original JVM tests passed against the R8-minified library"
 echo "QA-33 LIMITATION: no AGP/Gradle APK, device or emulator run; Robolectric SDK tests not run on minified classes"
 echo "QA-33 PASS: R8 compatibility at JVM and dex-compilation scope"
)
./project check
git diff --exit-code HEAD
