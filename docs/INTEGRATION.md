# Integrate CarLinkPro into an Android app

A checklist from nothing to a running projection, in order. The [SDK guide](../sdk/README.md) has the full contract of every call. The [example app](../example) is this guide as working code.

## 1. Add the library

Use compile SDK 35, min SDK 29 and JVM target 17. Pick one source.

**Local build:** run `./gradlew publishToMavenLocal`, add `mavenLocal()` to the repositories of `settings.gradle.kts`, then:

```kotlin
dependencies {
    implementation("carlinkpro:carlinkpro-sdk:0.1.1")   // brings carlinkpro-engine, coroutines and kotlin-stdlib
}
```

**GitHub Packages:** the same dependency, with this repository. GitHub requires a token with `read:packages`, even for public packages.

```kotlin
maven("https://maven.pkg.github.com/hp8crn9vmd-code/carlinkpro") {
    credentials {
        username = providers.gradleProperty("gpr.user").get()
        password = providers.gradleProperty("gpr.key").get()
    }
}
```

**JitPack** (no token, not tested yet): add `maven("https://jitpack.io")` and use `com.github.hp8crn9vmd-code.carlinkpro:carlinkpro-sdk:v<version>`.

**Two files:** download `carlinkpro-sdk-<version>.aar` and `carlinkpro-engine-<version>.jar` from the same release, copy both to `app/libs/` and add the dependencies listed below.

**One file:** `./project build <new directory>` stages a self-contained `carlinkpro.aar` with the engine inside, and releases attach the same file as `carlinkpro-<version>.aar`. Copy it to `app/libs/` and add its dependencies. Do not combine it with the Maven artifacts: the classes would be duplicated.

```kotlin
dependencies {
    implementation(files("libs/carlinkpro.aar"))
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.1.20")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.1")
}
```

A desktop JVM program uses `carlinkpro:carlinkpro-engine` and adds `org.json:json:20240303`, which Android supplies itself. No keep rules are needed for R8.

## 2. Declare what the host app needs

The library declares only the optional `android.hardware.usb.accessory` feature. Your app adds what its routes use. The [example manifest](../example/src/main/AndroidManifest.xml) has all of it.

| Need | Manifest entries |
| --- | --- |
| Every route | `INTERNET`. USB sessions run over local sockets too |
| Screen capture | A `service` with `android:foregroundServiceType="mediaProjection"`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION` |
| Playback audio | `RECORD_AUDIO`, granted at run time before `playback = true` |
| USB accessory | An activity `intent-filter` for `USB_ACCESSORY_ATTACHED` with an [accessory filter](../example/src/main/res/xml/accessory_filter.xml) for `ICCOA` / `CarLink` / `1.0.0` |
| Wireless, Android 12+ | `BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT` at run time |
| Wireless, Android 13+ | `NEARBY_WIFI_DEVICES` at run time |
| Wireless, Android 12 and older | `ACCESS_FINE_LOCATION` at run time, with `ACCESS_COARSE_LOCATION`. Up to Android 11 also `BLUETOOTH` and `BLUETOOTH_ADMIN` |
| Wireless, all versions | `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `ACCESS_NETWORK_STATE`, `CHANGE_NETWORK_STATE` |

A missing permission does not crash the search. It reports `onUnavailable(mode)` for that route.

## 3. Decide how to pair

`Routes` asks your `authorize` callback before every attempt, retries included. Return a fresh `Grant`, or null to end the session with `DENIED`.

**One session.** The user types the PIN the head unit shows:

```kotlin
val routes = Routes({ Grant(pin.toByteArray(), clientId.toByteArray(), "Phone model") })
```

**Stored trust.** Create two keys in Android Keystore once: an AES-256 GCM key for the records and a P-256 signing key as the phone's identity. [`Pairing.kt`](../example/src/main/java/carlinkpro/example/Pairing.kt) shows both.

```kotlin
val trust = AndroidTrust(context, "record-key-alias")
val routes = Routes(::grant)

fun grant(route: Route): Grant? = trust.authorize(receiverId, route, "signing-key-alias") { request, key ->
    // A stored USB pairing resumes without a PIN. The first pairing and every Wi-Fi session need it.
    val pin = if (request.authorization == Authorization.RESUME_USB) null else askedPin() ?: return@authorize null
    Provision(key, clientId.toByteArray(), "Phone model", pin?.toByteArray(), System.currentTimeMillis() + 60_000)
}
```

- `receiverId` is your stable name for this head unit, never an IP address.
- Keep the client id for the life of the pairing. For wireless it must be exactly six ASCII letters or digits.
- The pairing is stored only after the first session actually plays.
- `PAIR_AGAIN` means the head unit forgot the phone. Call `trust.forget(receiverId, TransportKind.USB)`, then pair again with the PIN after telling the user. The SDK never re-pairs on its own.

## 4. Discover, ask, connect

```kotlin
val discovery = AutoDiscovery(context, object : DiscoveryListener {
    override fun onUsb(accessory: UsbAccessory, permitted: Boolean) { offer(accessory, permitted) }
    override fun onWireless(target: WirelessTarget) { offer(target) }
    override fun onUnavailable(mode: Mode) { explain(mode) }
}).start(wireless = true)   // main thread; the wireless search lasts about 15 s

// After the user picked a head unit:
val usb = routes.usb(usbManager, accessory)                                 // needs Android's USB permission
val wifi = routes.wireless(context, target, bootstrap = { bleGrant() })     // a second, independent grant for BLE

// Inside the foreground service, with a fresh MediaProjection consent:
val session = ScreenCapture(projection, densityDpi, playback = true).start(usb, listener, retries = 2)
```

One consent serves one `ScreenCapture`, across its retries. Ask again for the next one.

If your app owns its encoder, use `ProjectionSession(endpoint, listener, retries).start()`. Feed the `Output` you get in `onStream` from your own thread:

```kotlin
override fun onStream(output: Output) = startEncoder(output.format) // width, height, fps, bitrate, audio codec
// producer thread
output.configure(spsPps)                       // Annex B, before the first key frame
output.video(accessUnit, ptsUs, keyFrame)      // Annex B, microseconds
output.audio(packet, ptsUs)                    // AAC with ADTS header or stereo PCM16, as output.format.audio says
```

`false` means the frame was not accepted. Stop using an output once `output.active` is false.

## 5. React to events

- `onEvent` reports `CONNECTING → NEGOTIATING → CONNECTED → PLAYING`, then `RETRYING` or `CLOSED` with a `Reason`.
- Only `LOST` and `TIMEOUT` are retried. `retries` counts for the whole session, not per outage: start a new session when it is used up.
- `onKeyFrameRequest`: have your encoder produce a key frame. `ScreenCapture` does it for you.
- `onTouch`: map with `touch.fit(contentWidth, contentHeight)`. Null means the touch hit a black bar.
- Callbacks run on I/O threads. Return quickly and post UI work to the main thread.

| Reason | Tell the user |
| --- | --- |
| `DENIED` | Access or pairing was refused on the phone |
| `REJECTED` | The PIN was wrong or the head unit is not the paired one |
| `PAIR_AGAIN` | The head unit forgot this phone |
| `APPROVAL_REQUIRED` | Confirm the phone on the head unit |
| `LOST`, `TIMEOUT` | The connection dropped and the retries are used up |
| `DISCONNECTED` | The head unit ended the session |
| `INVALID` | The head unit speaks something this version does not understand |

## 6. Tear down

```kotlin
discovery.close()          // main thread
session.close()            // idempotent
session.diagnostics()      // phases, timings, frame and drop counters; no PIN, identity or payload
```

## 7. Test without a car

`tools/emulator` drives an app through `adb reverse` with a head unit on your computer. Start an emulator, or connect a phone with USB debugging, and run:

```sh
./sdk/receiver.sh
./gradlew :headunit:installDist :example:assembleDebug
tools/emulator/run.sh
```

It proves the app side: permissions, lifecycle, pairing storage and capture. It does not prove that a particular head unit accepts the phone. Test that on a bench before any claim of compatibility.
