#!/usr/bin/env bash
# Installs the example app on a running emulator and drives it from the head units on this host. Build first:
#   ./sdk/receiver.sh && ./gradlew :headunit:installDist :example:assembleDebug
# EXAMPLE_VARIANT=release runs the R8-minified build instead (:example:assembleRelease).
set -euo pipefail
cd "$(dirname "$0")/../.."
variant=${EXAMPLE_VARIANT:-debug}
receiver=sdk/build/receiver
[[ -x $receiver ]] || { echo "Build the C receiver first: ./sdk/receiver.sh" >&2; exit 2; }
adb wait-for-device
adb uninstall carlinkpro.example > /dev/null 2>&1 || true
adb install "example/build/outputs/apk/$variant/example-$variant.apk"
echo "Example app: $variant build"
status=0
timeout 900s tools/emulator/build/install/headunit/bin/headunit "$receiver" || status=$?
if (( status )); then
    echo "Emulator test FAILED; app log:"
    adb logcat -d -v brief | grep -E 'CarLinkExample|AndroidRuntime' | tail -80 || true
    echo "Media log:"
    adb logcat -d -v brief | grep -E 'ACodec|MediaCodec|CCodec|Codec2|C2|OMX|h264|SurfaceFlinger|VirtualDisplay|MediaProjection|keystore' | tail -120 || true
    echo "Error log:"
    adb logcat -d -v brief | grep -E '^[EF]/' | tail -60 || true
fi
exit "$status"
