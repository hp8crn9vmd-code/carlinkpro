# CarLinkPro

Experimental phone-side ICCOA library for Kotlin/JVM. Start with `carlinkpro.PhoneEngine`.
Do not deploy to vehicles.

## Build and test

Use Bash, Git, curl, GNU coreutils, Java 21 and Kotlin CLI 2.1.20 on Linux.
Run `./build.sh` with loopback sockets enabled. It checks the extracted Git blob IDs,
fetches and checks Maven Central artifacts, builds `build/carlinkpro.jar` and runs JUnit.
Consumers need Kotlin stdlib, coroutines-core-jvm and org.json (provided by Android
on device). See `dependencies` for versions. JUnit, Hamcrest, protobuf and
coroutines-test are test dependencies. No application or projection bridge is required.

## Provenance and scope

Selected Kotlin files adapted from [AionLink Open](https://github.com/codepdbh/aionlink-open/tree/0c999df253dad40d13691f2708908e1d79269dc2)
by its contributors, GPL-3.0-or-later. See LICENSE, upstream.lock (original) and sources.lock (adapted) for exact paths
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
  needs an adapter. PhoneEngine orchestrates the components directly. USB is emulator-tested only.
- Device interoperability, on-device credential provisioning, radio reconnects, latency, sustained throughput,
  soak stability and security review remain outstanding. Kotlin warns about ServerPort copy visibility.
- 112 JVM tests passed with loopback enabled on Java 21, including synthetic peers.

## Optional Android transports

After the core build, run `./device.sh` to compile `build/device.jar` against
Android 15 API classes (Robolectric android-all, compile only). Use both jars together.
The device/ prefix is stripped when looking up upstream paths. The six upstream device files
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

## Integrated IP session

Run `PhoneEngine` once on a worker thread. Supply a fresh Route for the selected
receiver and an authorization callback returning a new Grant or null to decline.
Route.bind must select the trusted network before connect on multi-network phones.
Supply only a PIN authorized for this specific peer. Both arrays are consumed and
zeroed. No credential store or bypass is included. Call close from another thread
to stop. Keep callbacks short. See engine/test/EngineTest.kt for runnable examples.

Listeners bind before AuthConfirm. The integrated path checks the peer IP and
rejects bad control envelopes. A TCP connection alone does not prove acceptance.
Only after confirmation is sent, CONTROL connects and WFD PLAY arrives does
onStream receive an output handle. Feed H.264 Annex B with microsecond timestamps
and AAC ADTS only when negotiated. Retire that handle on disconnect. Loss or
timeout causes up to two fresh negotiations by default with exponential backoff.
Denial, rejected proof, explicit teardown and cancellation stop retries.

2026-12-13 changes to upstream files add listener peer checks, bounded control history,
confirmation and TCP routing hooks, and test helper visibility. The independent
software receiver exercises real loopback sockets, proof verification, forced CONTROL
loss, reauthentication, RTSP, RTP/UDP and UIBC. This is JVM peer emulation.

## USB integration and independent receiver test

Use a fresh UsbRoute with a paired input and output per attempt. Provide a release
handler that unblocks both directions. The library announces RTSP and UIBC, handles
dynamic AUTH and RTP offers and routes CONTROL, MEDIA, SENSOR, RTSP and UIBC through
session-local loopback sockets. It validates the port/type allowlist, frame lengths
and channel uniqueness. The local payload cap is 1 MiB. USB RTP requires TCP.
MEDIA and SENSOR use passive framing and acknowledgements. Auxiliary voice, call
audio, sensors and OEM extensions have no end-to-end coverage.

2026-12-13 changes add support for an explicitly supplied eight-character USB PIN
(Base64 alphabet) alongside the six-digit path. No device-derived PIN generation.
The USB peer may select v1.5 (1281) normal cast, with the same proof, P-256
signature and AES-GCM checks. Wireless still requires v1.7 and a six-digit PIN.
The phone advertises AionLink's supported modes. There is no OEM impersonation.

After the standard build, run `./interop.sh` with GCC, tar, Git, Linux and loopback
access. Optionally pass a local Git clone of [touareg-iccoa](https://github.com/luanqibazao0123-bot/touareg-iccoa/tree/ec7f19d8d7dbf8ac4de3810b8a56c3c362f5d4e8).
The script builds that pinned receiver separately in a temporary directory. No
receiver sources, credentials or binaries ship in the phone library. Relevant
evidence is in src/iccoa_usb_aoa.h, src/iccoa_session.c, src/iccoa_crypto.c and
tests/test_e2e_s26u.c. Its code and dependencies retain their own licenses.

Verified the C receiver independently authenticated the synthetic peer, reached
RTSP PLAY, and parsed RTP, TS tables, H.264 PES and ADTS framing. Its deliberate
exit simulates detach. The fixture uses synthetic payloads and a test-only PIN.
It does not verify decoding, physical AOA transfers or certification.

## Android entry points (compiled against Android 15, 2026-12-13)

* **Wired** — obtain Android USB permission for the selected accessory, then
  pass `{ openAccessory(manager, accessory) }` as the engine route factory.
  It checks the observed ICCOA identity and permission before opening the
  descriptor. Do not run the legacy observation client on the same descriptor.
* **Wireless** — use BluetoothDiscovery.start and observedBleDevice for a
  selected receiver. Create WirelessLink with that BluetoothDevice and supply
  a fresh authorized BLE bootstrap grant when requested on the main thread.
  Pass `link::route` to PhoneEngine on a worker thread. Supply another fresh
  copy of the same authorized pairing data for AUTH. The BLE id must contain
  six ASCII alphanumeric characters. The upstream JSON API uses immutable
  strings which cannot be explicitly wiped. Do not log them or save them.
  Use OS permissions for Bluetooth scan/connect, nearby Wi-Fi or location as
  required by the Android version, Wi-Fi/network state, network changes and
  Internet sockets. Anonymized P2P metadata requires explicit consent.
* The updated P2pConnector exports only the verified group owner on a selected
  interface or an explicitly provided accessPointPeer on the granted AP network.
  The factory reuses an available connection or repeats bootstrap after loss.
  Close both the engine and link when leaving, including during network setup.
  Android permission dialogs and peer selection remain under caller control.

The Android artifact was compiled and inspected, without running Android system
services. Validate BLE, permission denial, network switches, USB detach/reattach,
descriptor cancellation, and radio loss on the target phone and a parked receiver.
