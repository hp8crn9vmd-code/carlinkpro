# CarLinkPro

Partial phone-side ICCOA library for Kotlin/JVM. No complete connection entry point yet.
Do not deploy to vehicles.

## Build and test

Use Bash, Git, curl, GNU coreutils, Java 21 and Kotlin CLI 2.1.20 on Linux.
Run `./build.sh` with loopback sockets enabled. It checks the extracted Git blob IDs,
fetches and checks Maven Central artifacts, builds `build/carlinkpro.jar` and runs JUnit.
Consumers need Kotlin stdlib, coroutines-core-jvm and org.json (provided by Android
on device). See `dependencies` for versions. JUnit, Hamcrest, protobuf and
coroutines-test are test dependencies. No application or projection bridge is required.

## Provenance and scope

Selected unmodified Kotlin files from [AionLink Open](https://github.com/codepdbh/aionlink-open/tree/0c999df253dad40d13691f2708908e1d79269dc2)
by its contributors, GPL-3.0-or-later. See LICENSE and sources.lock for exact paths
and Git blob IDs. Original namespaces and wire identity defaults remain. Review those
defaults before use. No APK, vendor binary or vehicle credentials are supplied.
Use only an authorized pairing PIN at runtime. Never log credentials.

AionLink reports phone-side testing on a GAC AION. MiAuto and CarPlusPlus describe
receiver implementations. Upstream reports do not establish interoperability of this subset.

## Verification record

- Source checkout passed git fsck. Kotlin 2.1.20 compiler ZIP matched the publisher's SHA-256.
  Maven hashes pin first downloads. They do not establish publisher identity.
- JVM components cover BLE bootstrap, USB mux, UCar framing, experimental authentication
  and encryption, session state, Wi-Fi control sockets, WFD negotiation and UIBC touch.
  TsRtpStreamer accepts encoded Annex B video and ADTS audio. It does not capture or encode.
- The generic upstream adapter always returns Unsupported and is excluded. SessionCoordinator
  needs an adapter. No integrated discovery-to-stream lifecycle or proven USB session yet.
- Device interoperability, credential provisioning, reconnects, latency, sustained throughput,
  soak stability and security review remain outstanding. Kotlin warns about ServerPort copy visibility.
- 106 JVM tests passed with loopback enabled on Java 21, including synthetic peers.

## Optional Android transports

After the core build, run `./device.sh` to compile `build/device.jar` against
Android 15 API classes (Robolectric android-all, compile only). Use both jars together.
The device/ prefix is stripped when looking up upstream paths. The six device files
passed blob verification and compilation only. They provide Bluetooth discovery,
GATT inspection and BLE bootstrap, Wi-Fi Direct and access point requests, and an
experimental USB accessory client. Consumers supply Android Context, platform
permissions and lifecycle management. No connected-device or radio tests performed.

## Media stress check

Run `kotlinc -J-Xmx256m -cp build/carlinkpro.jar -script media-check.kts`.
One local run packetized 36,000 synthetic video/audio pairs into 519,600 RTP
packets (649,420,800 bytes) in 0.40 seconds inside the timed loop. TS sync,
packet lengths and sequence continuity across wraparound passed. This measures
in-memory packetization only. Payloads are synthetic and no network, codec,
real-time playback or receiver was involved.
