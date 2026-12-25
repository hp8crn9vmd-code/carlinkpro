# CarLinkPro

[![CI](https://github.com/hp8crn9vmd-code/carlinkpro/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/hp8crn9vmd-code/carlinkpro/actions/workflows/ci.yml)
[![SDK verification](https://github.com/hp8crn9vmd-code/carlinkpro/actions/workflows/sdk.yml/badge.svg?branch=main)](https://github.com/hp8crn9vmd-code/carlinkpro/actions/workflows/sdk.yml)
[![License: GPL-3.0-or-later](https://img.shields.io/badge/license-GPL--3.0--or--later-blue.svg)](LICENSE)
![Status: experimental](https://img.shields.io/badge/status-experimental-orange.svg)

Project an Android app's screen, audio and touch input to an ICCOA (CarLink) head unit. CarLinkPro is the phone side of the protocol in Kotlin. It needs no other projection app and no vendor SDK.

> [!WARNING]
> **Experimental.** Everything below was tested against software receivers and Android emulators. No physical head unit, vehicle or OEM certification has been tested. Use an authorized bench receiver, not a car on the road.

| Module | Artifact | What it is |
| --- | --- | --- |
| [`engine`](engine) + [`android`](android) | `carlinkpro-engine` | Protocol engine for the JVM and Android: BLE bootstrap messages, USB multiplexer, authentication, encryption, control channel, WFD negotiation, RTP/TS media, touch. |
| [`sdk`](sdk) + [`device`](device) | `carlinkpro-sdk` | Android library (`carlinkpro.sdk`): discovery, routes, screen capture, session lifecycle with retries. Brings `carlinkpro-engine`. |
| [`example`](example) | not published | A complete host app: search, PIN, permissions, consent, foreground service, capture, pairing in Android Keystore. |

## Features

- **Four routes:** USB accessory, USB debugging, wireless debugging (both through `adb reverse`), and native wireless with a BLE search and a Wi-Fi handoff.
- **Screen capture in one call:** `ScreenCapture` drives the platform AVC encoder from a `MediaProjection`, with optional playback audio (AAC or PCM, as negotiated). Apps that own their encoder use `ProjectionSession` instead.
- **Pair once, resume later:** `AndroidTrust` stores the head unit's identity encrypted under a key in Android Keystore. USB sessions then resume without a PIN, with fresh session keys each time.
- **You decide who connects:** every connection attempt asks your `authorize` callback for a fresh grant. PINs are wiped after use and never stored or logged.
- **Recovers from loss:** link loss and timeouts are retried with exponential backoff (250 ms to 8 s) on fresh resources. A refusal, a wrong proof or a disconnect is final.
- **Touch and keys:** head-unit touches are mapped to your content with `touch.fit(...)`. The SDK never injects global input.
- **Clear outcomes:** typed phases and reasons (`LOST`, `TIMEOUT`, `DENIED`, `REJECTED`, `PAIR_AGAIN` and more), plus `diagnostics()` for support logs.
- **R8-safe:** the minified example app passes the same emulator tests as the debug build, with no keep rules.

## Requirements

| | |
| --- | --- |
| Android | `minSdk 29` (Android 10), `compileSdk 35` |
| Toolchain | JDK 17+, Kotlin 2.1.x, JVM target 17 |
| Host app | The permissions of the routes it uses, and a foreground service of type `mediaProjection` for screen capture (see [Integration](docs/INTEGRATION.md#2-declare-what-the-host-app-needs)) |

## Installation

Download the files from the [latest release](https://github.com/hp8crn9vmd-code/carlinkpro/releases/latest), use [GitHub Packages](docs/INTEGRATION.md#1-add-the-library), or build from source:

```sh
./gradlew publishToMavenLocal   # JDK 17+, Android SDK 35
```

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories { mavenLocal(); google(); mavenCentral() }
}

// app/build.gradle.kts
dependencies {
    implementation("carlinkpro:carlinkpro-sdk:0.1.1")
}
```

A release has the SDK AAR with its engine JAR, their sources, and one self-contained AAR. [Integration](docs/INTEGRATION.md#1-add-the-library) has the setup for each.

## Quick start

```kotlin
import carlinkpro.sdk.*

// Asked before every attempt. Return null to refuse. See "Pairing" for stored trust.
val routes = Routes(authorize = { route -> trust.authorize(receiverId, route, signingAlias, ::provision) })

// 1. Find head units and let the user pick one.
val discovery = AutoDiscovery(context, object : DiscoveryListener {
    override fun onUsb(accessory: UsbAccessory, permitted: Boolean) { offer(accessory, permitted) }
    override fun onWireless(target: WirelessTarget) { offer(target) }
}).start(wireless = true)

// 2. After Android granted access and the user consented to screen capture,
//    inside your foreground service of type mediaProjection:
val session = ScreenCapture(projection, densityDpi, playback = true)
    .start(routes.usb(usbManager, accessory), object : Listener {
        override fun onEvent(event: Event) { /* CONNECTING … PLAYING … CLOSED(reason) */ }
        override fun onTouch(touch: Touch) { touch.fit(contentWidth, contentHeight)?.let(::dispatch) }
    }, retries = 2)

// 3. Tear down.
discovery.close()
session.close()   // idempotent
```

Callbacks arrive on I/O threads: return quickly and post UI work to the main thread. The [example app](example) is a working version of these steps.

## Pairing

A head unit accepts a phone that proves it knows the unit's PIN. Your app supplies that PIN, an identity key and a client id through the `authorize` callback:

- **One session:** return `Grant(pin, clientId, model)`.
- **Stored trust:** create an AES and an EC key in Android Keystore and return `AndroidTrust.authorize(...)`. The first session pairs with the PIN. Later USB sessions resume without it.

No PIN, key or vendor credential ships with the library. Use only a PIN you are authorized to use. The example's [`Pairing.kt`](example/src/main/java/carlinkpro/example/Pairing.kt) shows both forms.

## Documentation

- [Integration guide](docs/INTEGRATION.md): the steps from an empty app to a running projection.
- [SDK guide](sdk/README.md): routes, lifecycle, threading, retries and the full API contract.
- [Engine guide and evidence log](docs/ENGINE.md): the JVM engine, its measurements and open points.
- [Verification status](docs/VERIFICATION-STATUS.md) and [roadmap](docs/VERIFICATION-ROADMAP.md): what is proven, task by task.
- [Changelog](CHANGELOG.md), [contributing](CONTRIBUTING.md), [security policy](SECURITY.md).

## Quality

Every pull request and every push to `main` runs:

| Check | What it covers |
| --- | --- |
| Source guard | Every runtime source must match the reviewed baseline byte for byte (`./project check`) |
| Script build | Hash-locked dependencies, 129 engine tests, Robolectric SDK tests, an [independent C receiver](https://github.com/luanqibazao0123-bot/touareg-iccoa), FFmpeg-decoded media comparison, and an AAR that must match its recorded SHA-256 |
| Recovery and R8 suites | Repeated recovery cycles with thread, descriptor and heap accounting, and the engine tests on R8-minified classes |
| Gradle build | Engine tests, the public API against [`engine.api`](engine/api/engine.api) and [`sdk.api`](sdk/api/sdk.api), the AAR, the debug and R8-minified example APKs, and the published POMs |
| Emulators: Android 10 (debug), 13 and 15 (release, R8) | The example app against head units on the host: launch, media, touches, link loss, background, rotation, force stop, pairing and resuming from Android Keystore, and screen capture with consent denied and granted |

## Build from source

```sh
./gradlew :engine:test :sdk:assembleRelease :example:assembleDebug   # JDK 17+, Android SDK 35
./gradlew apiCheck                                                   # public API unchanged?
```

The reproducible script build (Linux, JDK 21, Kotlin CLI 2.1.20, FFmpeg) is described in the [project commands](docs/README.md):

```sh
./project verify
```

To run the emulator tests, start an emulator, then:

```sh
./sdk/receiver.sh
./gradlew :headunit:installDist :example:assembleDebug
tools/emulator/run.sh
```

## Limitations

- No physical head unit, vehicle, USB cable or radio link has been tested. The [remaining bench plan](docs/ENGINE.md#release-blockers-and-hardware-test-plan) lists what is needed first.
- There is no OEM certification and no vendor credential. A head unit that requires either will refuse the phone.
- The protocol behavior comes from public implementations, not from a licensed ICCOA specification.
- Wireless sessions need the PIN each time. Only USB pairings resume without one.
- Android 10 (API 29) and later only.
- The debug routes rely on an `adb reverse` set up by an authorized host. The SDK never enables debugging or pairs ADB.

## License

[GPL-3.0-or-later](LICENSE). An app that ships this library must be distributed under compatible terms, including its source code. The engine is adapted from [AionLink Open](https://github.com/codepdbh/aionlink-open); see [NOTICE](NOTICE).

ICCOA and CarLink are names of their respective owners. This project is not affiliated with or endorsed by them.
