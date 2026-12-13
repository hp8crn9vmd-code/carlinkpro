#!/usr/bin/env bash
# Optional consumer test. No second SDK is required to build or run this one.
set -euo pipefail
life=$(realpath "${1:?pass a built carlifepro.aar}")
cd "$(dirname "$0")"
dir=$(mktemp -d build/combined.XXXXXXXX)
trap 'rm -rf -- "$dir"' EXIT
(cd ..; sha256sum -c dependencies.sha256 --quiet)
echo '58366f77067207c39a17d469de7b05701d2877212a9c55201bcb0af43e59e903  ../.deps/r8.jar' | sha256sum -c -
unzip -q "$life" -d "$dir/life"
unzip -q build/carlinkpro.aar -d "$dir/link"
artifacts=("$dir"/*/classes.jar "$dir"/*/libs/*.jar)
for jar in "${artifacts[@]}"; do unzip -Z1 "$jar"; done | sort | uniq -d | grep -v '^META-INF/MANIFEST.MF$' > "$dir/duplicates" || true
[[ ! -s $dir/duplicates ]] || { cat "$dir/duplicates"; exit 1; }
klib="$(dirname "$(realpath "$(command -v kotlinc)")")/../lib"
artifacts+=("$klib/kotlin-stdlib.jar" ../.deps/kotlinx-coroutines-core-jvm-1.10.1.jar)
cp=$(IFS=:; echo "${artifacts[*]}")
for sdk in carlinkpro.sdk carlife.phone.sdk; do
    cat > "$dir/$sdk.kt" <<KOTLIN
package sample.$sdk
import $sdk.*
import android.content.Context
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbAccessory
import android.media.projection.MediaProjection
fun usb(routes: Routes, usb: UsbManager, accessory: UsbAccessory) = routes.usb(usb, accessory)
fun start(routes: Routes, port: Int, viewer: Listener) =
    ProjectionSession(routes.debug(Mode.USB_DEBUGGING, port), viewer).start()
fun project(endpoint: Endpoint, projection: MediaProjection, listener: Listener) =
    ScreenCapture(projection, 320).start(endpoint, listener)
fun find(ctx: Context, listener: DiscoveryListener) = AutoDiscovery(ctx, listener).start()
fun stop(session: ProjectionSession): Diagnostics {
    session.close()
    return session.diagnostics()
}
fun map(touch: Touch) = touch.fit(1080, 1920)
fun send(output: Output, frame: ByteArray, time: Long) = output.video(frame, time, true)
fun play(output: Output, bytes: ByteArray, time: Long) = output.audio(bytes, time)
KOTLIN
done
cat > "$dir/Legacy.kt" <<'KOTLIN'
package sample
import carlinkpro.*
import carlife.phone.session.CarLifeSession
import carlife.phone.session.SessionConfig
import carlife.phone.transport.Transport
fun originalLink(route: () -> Route, grant: (Route) -> Grant?) = PhoneEngine(route, grant) {}
fun originalLife(config: SessionConfig, transport: Transport) = CarLifeSession(transport, config)
fun runBoth() {
    check(carlinkpro.sdk.Mode.entries.map { it.name } == carlife.phone.sdk.Mode.entries.map { it.name })
    val a = carlife.phone.sdk.Routes(SessionConfig(carlife.phone.protocol.DeviceInfo()))
    val b = carlinkpro.sdk.Routes({ null })
    check(a.debug(carlife.phone.sdk.Mode.USB_DEBUGGING, 1234).mode.name ==
        b.debug(carlinkpro.sdk.Mode.USB_DEBUGGING, 1234).mode.name)
}
fun main() = runBoth()
KOTLIN
kotlinc "$dir"/*.kt -jvm-target 17 -cp "$cp:../.deps/api35.jar" -d "$dir/example.jar"
java -cp "$dir/example.jar:$cp:../.deps/api35.jar" sample.LegacyKt
java -cp ../.deps/r8.jar com.android.tools.r8.D8 --release --min-api 29 --lib ../.deps/api35.jar \
    --output build/combined.zip "${artifacts[@]}" "$dir/example.jar"
unzip -tq build/combined.zip
