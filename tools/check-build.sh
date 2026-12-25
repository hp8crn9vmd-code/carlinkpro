#!/usr/bin/env bash
# Checks the Gradle outputs: the SDK AAR, the example APKs (debug and R8-minified release), their manifests and the
# published POMs. Run after:
#   ./gradlew :sdk:assembleRelease :example:assembleDebug :example:assembleRelease publishToMavenLocal
# Pass the Gradle log as an argument to also reject R8 and missing-class warnings.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?set ANDROID_HOME}"
bt="$ANDROID_HOME/build-tools/35.0.0"
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
if [[ -n ${1:-} ]] && grep -Ei 'missing class|warning: .*r8' "$1"; then echo "R8 or missing-class warnings"; exit 1; fi

aar=sdk/build/gradle/outputs/aar/sdk-release.aar
unzip -q "$aar" -d "$tmp/aar"
if grep -q uses-permission "$tmp/aar/AndroidManifest.xml"; then echo "the SDK asks for a permission"; exit 1; fi
unzip -Z1 "$tmp/aar/classes.jar" > "$tmp/classes"
# The same Android classes as the script build ships in classes.jar and device.jar, and no engine class twice.
for class in carlinkpro/sdk/ScreenCapture carlinkpro/AndroidTrust carlinkpro/WirelessLink org/aionlink/wifi/P2pConnector; do
    grep -qx "$class.class" "$tmp/classes" || { echo "$class is missing from the AAR"; exit 1; }
done
if grep -qx carlinkpro/PhoneEngine.class "$tmp/classes"; then echo "the AAR repeats the engine"; exit 1; fi
echo "SDK AAR: $(grep -c '\.class$' "$tmp/classes") classes, no permission"

for kind in debug release; do
    apk=example/build/outputs/apk/$kind/example-$kind.apk
    "$bt/apksigner" verify "$apk"
    "$bt/aapt2" dump xmltree --file AndroidManifest.xml "$apk" > "$tmp/manifest"
    grep -q 'minSdkVersion(0x0101020c)=29' "$tmp/manifest"
    grep -A3 'uses-feature' "$tmp/manifest" | grep -q 'usb.accessory'
    { "$bt/dexdump" "$apk" 2>/dev/null || true; } | grep "Class descriptor" > "$tmp/dex"
    grep -q "'Lcarlinkpro/example/MainActivity;'" "$tmp/dex"
    n=$(grep -cE "Lcarlinkpro/|Lorg/aionlink/" "$tmp/dex" || true)
    if [[ $kind == debug ]]; then (( n > 200 )); fi
    echo "Example $kind: $(stat -c %s "$apk") bytes, signed, minSdk 29, USB accessory optional, $n CarLinkPro classes keep their names"
done

repo=~/.m2/repository/carlinkpro
version=$(sed -n 's/^VERSION_NAME=//p' gradle.properties)
for file in "carlinkpro-sdk/$version/carlinkpro-sdk-$version".{aar,pom} "carlinkpro-sdk/$version/carlinkpro-sdk-$version-sources.jar" \
    "carlinkpro-engine/$version/carlinkpro-engine-$version".{jar,pom} "carlinkpro-engine/$version/carlinkpro-engine-$version-sources.jar"; do
    test -f "$repo/$file" || { echo "not published: $file"; exit 1; }
done
grep -q '<artifactId>carlinkpro-engine</artifactId>' "$repo/carlinkpro-sdk/$version/carlinkpro-sdk-$version.pom"
grep -q '<artifactId>kotlinx-coroutines-core' "$repo/carlinkpro-engine/$version/carlinkpro-engine-$version.pom"
if grep -q '<groupId>org.json</groupId>' "$repo/carlinkpro-engine/$version/carlinkpro-engine-$version.pom"; then
    echo "org.json must not reach Android apps, where the platform supplies it"; exit 1
fi
echo "Maven: carlinkpro:carlinkpro-sdk:$version (AAR, depends on carlinkpro-engine) and carlinkpro:carlinkpro-engine:$version, both with sources"
