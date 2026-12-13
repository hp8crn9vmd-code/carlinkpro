# CarLinkPro Android SDK

This phone-side ICCOA adapter targets API 29 and later. It packages the existing JVM and device modules and a Kotlin API in `carlinkpro.sdk`. The protocol remains experimental. Use an authorized bench receiver. Read [the engine limits](../README.md), [license](../LICENSE) and [test record](VERIFICATION.md) before integration. The inherited GPL-3.0-or-later terms apply. No app, private key or credential is provided.

## Build and consume

Use Linux, Bash, Git, curl, unzip, Python 3, JDK 21 and Kotlin CLI 2.1.20. Allow local sockets for tests. The build checks the existing source lock and dependencies and uses a hash-checked Android 35 revision 2 platform. The C peer test additionally needs GCC and access to the pinned upstream source.

```sh
./sdk/build.sh
./android-test.sh
./sdk/receiver.sh  # alternatively pass the path to the pinned receiver git checkout
./sdk/test.sh
# Optional simultaneous consumer check
./sdk/coexist.sh /path/to/carlifepro.aar
```

Copy `sdk/build/carlinkpro.aar` into the app's libs directory. Use Android compile SDK 35, min SDK 29, Java/Kotlin target 17 and a Kotlin 2.1.20 compatible toolchain. The local AAR has no Maven dependency metadata.

```kotlin
dependencies {
    implementation(files("libs/carlinkpro.aar"))
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.1.20")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.1")
}
```

Android supplies org.json. The legacy USB observation client alone needs coroutines-android if used separately. Keep its descriptor separate. The AAR already includes the original classes. Remove separate copies of the same JARs from the app. Existing PhoneEngine, AndroidTrust, AndroidProjection, UsbRoute and low-level APIs remain accessible.

## Create approved routes

```kotlin
import carlinkpro.*
import carlinkpro.sdk.Routes

fun routes(trust: AndroidTrust, receiverId: String, signingAlias: String,
           issue: (ProvisionRequest, java.security.KeyPair) -> Provision?) =
    Routes(authorize = { route -> trust.authorize(receiverId, route, signingAlias, issue) })
```

Use an app-private AES record alias and an authorized EC signing alias in Android Keystore. The issuer must use the supplied handle, provide fresh buffers and an expiry, and return null to decline. Use stable OEM receiver IDs. Isolate bench peer records from actual receivers. The mux inside a debug tunnel uses the underlying engine's USB trust policy. Never forward production credentials into test fixtures. A SessionOptions instance may be supplied to Routes to choose WFD preference and negotiation deadlines.

* `routes.usb(manager, accessory)` checks the observed ICCOA / CarLink / 1.0.0 identity, rechecks permission on each open and uses the existing USB mux. No radio fallback occurs.
* Use `routes.wireless(context, target, bootstrap = issueBootstrap)` for a selected BLE result. Supply a fresh authorized bootstrap grant on the main thread with the approved six-character client identity. The subsequent AUTH grant is independent. Supply an explicit accessPointPeer on a receiver AP if required. The existing WirelessLink handles BLE and Wi-Fi setup. For an already approved network, `routes.wireless(peer)` connects to the known IPv4 receiver. A socket binding callback is optional.
* The local tunnel peer for either debugging mode must terminate the ICCOA USB multiplexer. A generic RTSP or ADB socket cannot do this.

For sockets declare INTERNET, including the local sockets used by USB mux routing. For BLE and native Wi-Fi declare and request the appropriate Bluetooth scan/connect, nearby Wi-Fi, location, Wi-Fi state, network state and network-change permissions for the Android release. The manifest leaves runtime permission and foreground service choices to the host.

## Session lifecycle

Both SDKs expose this API under their own namespace. Import the selected SDK's classes. Resolve same-name imports with Kotlin aliases when using both libraries.

```kotlin
val discovery = AutoDiscovery(context, object : DiscoveryListener {
    override fun onUsb(accessory: UsbAccessory, permitted: Boolean) {
        // Present this candidate. Ask Android for permission if needed.
    }
    override fun onWireless(target: WirelessTarget) {
        // Present the candidate to the user before selecting a route.
    }
}).start(wireless = true)

// After permission and selection
val endpoint = routes.usb(manager, accessory)
val listener = object : Listener {
    override fun onEvent(event: Event) { /* post a status update */ }
    override fun onTouch(touch: Touch) {
        val mapped = touch.fit(contentWidth, contentHeight) ?: return
        // Deliver the points to the consenting app's own UI.
    }
}
val session = ScreenCapture(projection, densityDpi, playback = true)
    .start(endpoint, listener, retries = 2)

// During teardown
discovery.close()
session.close()
```

* Call discovery on the main thread. It enumerates attached accessories and watches for changes. Forward an Activity's accessory attach intent or an Android USB permission result by calling `refreshUsb()`. Use `start(wireless = false)` for USB-only discovery. Wireless search is bounded to about 15 seconds. Create a new discovery instance for another search.
* The host obtains Android permission for the chosen accessory and uses a fresh MediaProjection consent token. Run a compliant foreground service of type mediaProjection. Declare FOREGROUND_SERVICE and, on applicable releases, FOREGROUND_SERVICE_MEDIA_PROJECTION. Obtain RECORD_AUDIO before enabling playback capture. Only eligible media/game playback is captured. Protected content and other apps' capture policies still apply.
* A ScreenCapture consumes one projection, registers for revocation, and reuses one virtual display across format changes and retries. It uses a surface AVC encoder, responds to sync-frame requests and follows the negotiated video parameters. Treat capture termination as final. A later capture needs fresh consent.
* For an app-owned encoder, start `ProjectionSession(endpoint, listener, retries = 2).start()` instead. Feed the current Output received by onStream from a producer thread. Follow output.format, send Annex B SPS/PPS via configure, then key and delta access units via video. Use monotonic presentation times in microseconds. For audio send stereo signed little-endian PCM16 at the specified rate or AAC-LC framed as ADTS only when negotiated. Skip audio for NONE. Do not feed the output yourself when ScreenCapture is producing media. A false return indicates rejection or a stale stream. Stop using old outputs on pause, format change or reconnection.
* Callbacks can arrive on different I/O threads. Return promptly. Post UI work to the main thread. Keep media writes and `awaitClosed(timeoutMs)` off the main thread and out of callbacks. Touch.fit assumes centered aspect-fit rendering and discards events outside the video content. A host with a custom crop or rotation must use its own transform. The SDK forwards input events only. It performs no global input injection.
* Retry applies only to loss and timeouts. Each attempt opens fresh resources and uses capped exponential delays from 250 ms to 8 s. Permission denial, rejected authentication, explicit disconnect and invalid input terminate the session. A reattached accessory may require a new grant and session. close is idempotent. Diagnostics retain up to 64 phase events, monotonic elapsed times, attempt numbers, end reasons and counters. Media counts describe accepted SDK calls, not delivery acknowledgments. Raw packets, PINs, peer identifiers and exception messages are absent.
* For USB Debugging or Wireless Debugging, select `routes.debug(Mode.USB_DEBUGGING, localPort)` or `routes.debug(Mode.WIRELESS_DEBUGGING, localPort)`. Before starting, have an authorized host set up an Android reverse forward to the compatible receiver and confirm the selected ADB transport. Both modes connect only to 127.0.0.1 on that port. The mode records host intent. The SDK cannot identify which physical link backs the forward. It never enables debugging, pairs an ADB host, handles ADB credentials or discovers network debugging ports. Remove the forward after use.

## Remaining validation

Use a controlled test bench with an approved phone and receiver. Verify Android permission denial, revocation, unplug under load, accessory re-enumeration, USB framing boundaries, both ADB transport types, native wireless setup and recovery after radio loss. Check OEM authentication and encryption with authorized provisioning. Verify orientation changes, display scaling, hardware encoder profiles, actual captured audio and A/V sync, multitouch alignment, long-running thermal behavior, battery use, latency and memory. Complete app-level release tests with the consuming app's Gradle, shrinking and permission configuration before making compatibility claims.
