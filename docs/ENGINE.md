# Engine guide and evidence log

The low-level engine under the [Android SDK](../sdk/README.md): how it works, what was tested when, and what is still
open. Dated sections record what was true on that date; the [verification status](VERIFICATION-STATUS.md) is current.
New integrations start with the [README](../README.md) and the [integration guide](INTEGRATION.md).
Paths and commands are relative to the repository root.

The library is experimental. Start with `carlinkpro.PhoneEngine`. Do not deploy to vehicles.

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
- 129 JVM tests passed with loopback enabled on Java 21, including synthetic peers.

## Optional Android transports

After the core build, run `./device.sh` to compile `build/device.jar` against
the official Android API 35 platform (revision 2). The script checks
ANDROID_HOME first and otherwise fetches the pinned SDK archive from Google.
Use both jars together. The Android adapter targets Android 10 and later.
The device/ prefix is stripped when looking up upstream paths. The six upstream device files
are integrity checked and compiled separately from the core. They provide Bluetooth discovery,
GATT inspection and BLE bootstrap, Wi-Fi Direct and access point requests, and an
experimental USB accessory client. Consumers supply Android Context, platform
permissions and lifecycle management. No connected-device or radio tests performed.

## Media stress check

Run `kotlinc -J-Xmx256m -cp build/carlinkpro.jar -script media-check.kts`.
One local run packetized 36,000 synthetic video/audio pairs into 519,600 RTP
packets (649,420,800 bytes) in 0.473 seconds inside the timed loop. TS sync,
packet lengths and sequence continuity across wraparound passed. This measures
in-memory packetization only. Payloads are synthetic and no network, codec,
real-time playback or receiver was involved.

## Integrated IP session

Run `PhoneEngine` once on a worker thread. Supply a fresh Route for the selected
receiver and an authorization callback returning a new Grant or null to decline.
Route.bind must select the trusted network before connect on multi-network phones.
Supply only a PIN authorized for this specific peer. Both arrays are consumed and
zeroed. For optional trust persistence see below. Call close from another thread
to stop. Keep callbacks short. See engine/test/EngineTest.kt for runnable examples.

Listeners bind before AuthConfirm. The integrated path checks the peer IP and
rejects bad control envelopes. A TCP connection alone does not prove acceptance.
Only after confirmation is sent, CONTROL connects and WFD PLAY arrives does
onStream receive an output handle. Feed H.264 Annex B with microsecond timestamps
and either AAC ADTS or PCM16 according to the negotiated codec. Retire that handle on disconnect. Loss or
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

Android framework tests use Robolectric shadows. Validate BLE, permission denial, network switches, USB detach/reattach,
descriptor cancellation, and radio loss on the target phone and a parked receiver.

## Stability and playback evidence (2026-12-13)

* `RUNS=50 ./interop.sh` completed 50 independent receiver sessions after
  one warmup. Median engine start to stream callback was 13.97 ms and p95
  was 28.64 ms. This excludes the process launch and uses local pipes with
  no real USB or radio delays. The receiver validated at least four ADTS
  frames per session. Initial testing detected 52 workers still alive
  500 ms after the last disconnect. After interrupting heartbeat waits and
  tightening listener shutdown, the same run left zero named session workers.
  JVM file descriptors were 18 before and 18 after. This short run does
  not measure long-term heap usage.
* `./decode.sh` requires FFmpeg, ffprobe, libx264 and an AAC encoder. A
  two-second 1280×720 30 fps test pattern and stereo 48 kHz tone produced
  60 H.264 access units and 95 ADTS frames over 1,577 RTP packets. Both
  decoded SHA-256 hashes matched the respective source decodes. This test
  exercises TsRtpStreamer directly, separately from the C receiver.
* The integrated WFD listener now gates PLAY on SETUP. UIBC buffers complete
  encrypted envelopes across TCP reads and rejects failed authentication.
  Tests also exercise explicit disconnect, cancellation during AUTH, malformed
  control ciphertext and credential format separation.

## Release blockers and hardware test plan

The evidence comes from pinned public implementations and peer emulation.
No authorized normative ICCOA specification or certification suite was available.
Interoperability is established only for the tested profiles. Trusted USB reconnect and IP pairing use fresh session keys. OEM-specific
issuance services, wireless quick pairing and alternate USB profiles require
corresponding vendor or protocol evidence. UIBC can carry plaintext on the observed
profile. Use only a trusted link and mediate input delivery at the platform boundary.

1. With authorized test phones and parked receivers, confirm accessory identity,
   Android permission handling, real bulk transfer boundaries, USB channel order,
   cable removal during each phase and re-enumeration. Verify no stale descriptor.
2. Exercise BLE handoff, Wi-Fi Direct and AP routing with concurrent cellular data,
   revoked permissions, out-of-range loss, screen lock and restored connectivity.
   Check peer matching and fresh approval after changes of identity.
3. On each target version verify pairing, rejected and expired credentials, mode
   negotiation, shutdown and recovery against the licensed conformance vectors.
4. Measure capture-to-display latency, audio drift, loss, thermal throttling,
   sustained memory and power, multi-touch coordinates and foreground recovery.
   Compare phone and head-unit logs after redaction. Run extended playback and
   repeated hot-plug cycles before making any production claim.

### Fresh-clone verification

On 2026-12-13 the clean build exposed a race in the upstream RTSP teardown
assertion. The test now waits up to three seconds for the asynchronous status
callback after reading the response. With that test fix the fresh checkout
passed all 116 tests, 25 repetitions of the five WFD tests, Android binding
compilation, both FFmpeg comparisons and another ten independent USB receiver
sessions. No Android virtual device, physical phone or vehicle was used.

## WFD LPCM (2026-12-13)

When the negotiated stream exposes `lpcm`, feed `pcm16Le(samples, ptsUs)` after the
first video unit. Supply interleaved stereo signed 16-bit little-endian frames at
48 kHz. The packetizer accumulates 480 frames per PES, with network byte order
and an LPCM stream descriptor. Incomplete final blocks are discarded. AAC still
takes priority if offered. A one-second fragmented test independently demuxed
100 packets and checked sample equality, descriptor, timing and PMT CRC. No
claim of playback on a physical sink.

Wire reference is Android Wi-Fi Display in [frameworks/av](https://github.com/LineageOS/android_frameworks_av/tree/99885127c34ad960efbb6c585c27938f384e6d75/media/libstagefright/wifi-display/source),
Converter.cpp and TSPacketizer.cpp (Apache 2.0). The Kotlin changes implement
the observed format within the GPL packetizer. No Android code is linked.

## Persistent pairing and OEM authorization (2026-12-13)

Supply an app-private directory, a persistent AES-GCM key and an authorized
`OemProvisioner`. Use the same stable receiver ID each time. Do not identify a
receiver by its IP address. The provider must verify the user's authorization,
supply an expiring Provision with its own persistent P-256 signing handle and
client ID, or return null. No OEM service or vendor credentials ship here.

```kotlin
val devices = TrustedDevices(privateDirectory, recordEncryptionKey)
val engine = PhoneEngine(routeFactory, { route ->
    devices.authorize(selectedReceiverId, route, provisioner)
}, onStream = ::startOutput)
```

* PAIR requires an authorized PIN. The peer public point is saved only after
  proof, signature, confirmation, CONTROL and PLAY. Records use AES-GCM with
  authenticated receiver, transport, signer and client bindings, file locking
  and atomic replacement. Neither private keys nor PINs go into this store.
* RESUME_USB requires a null PIN. The phone omits normal pairing fields and
  verifies the receiver signature with the previously pinned key. Fresh
  ephemeral keys and nonces derive each session key. PINNED_IP still requires
  normal PIN proof and additionally checks the pinned receiver identity.
* Denial, expiry, record integrity failure, PAIR_AGAIN_REQUIRED and
  APPROVAL_REQUIRED never trigger silent enrollment. Stop the engine before
  calling `devices.forget(id, transport)`. Remove the matching trust on the
  receiver and revoke keys in the owning provider when appropriate. Local
  deletion does not revoke remote credentials or prevent backups being restored.
* The wire reference is the pinned receiver's tests/test_e2e_s26u.c quick
  reconnect case and src/iccoa_crypto.c. Modified AionLink AUTH files retain
  the original normal exchange. No wireless quick-pair format is assumed.

`RUNS=50 ./interop.sh` now requires keytool and OpenSSL. It uses a temporary
PKCS12 fixture, restarts the JVM and C receiver, changes the test receiver PIN
and checks the receiver's quick-reconnect flag. All 50 timed trusted sessions
passed after warmup. Median startup was 14.69 ms and p95 was 23.38 ms. JVM
descriptors stayed at 18 with zero remaining session workers. Additional tests
cover record tampering, key substitution, forged signatures, grant scope,
denial and expiry. No production keys were used.

## Profile selection and deadlines (2026-12-13)

`SessionOptions` defaults to AionLink's 261 cast offer and preference for 720p30.
The other offers are NORMAL (1) and NORMAL_AND_MIRROR (257). The pinned
receiver selected normal cast in both extra tests. It validated the 1080p30
selection with AAC and a 720p30 video-only session respectively, including
AUTH and media framing. No mirror-only acceptance is inferred. The synthetic
video payload tests negotiation and packetization, not visual resolution.
The CEA table and AVC level bits follow VideoFormats.cpp at the Android
revision linked above. FULL_HD and HIGH_FRAME_RATE are opt-in preferences.
An unsupported AVC level falls back to a compatible offered mode.

The default AUTH deadline is 15 seconds, including slow partial reads. PLAY
has a separate 35 second deadline. Time spent obtaining user approval is
outside the AUTH deadline. Recovery requests a fresh route and grant within
the configured retry budget. Test coverage includes a partial response and
two timed-out connections with one allowed retry.

## Android runtime adapter (2026-12-13)

1. In the consuming app, request user approval for MediaProjection and run
   the Android-required mediaProjection foreground service. Follow the OS
   requirements for FOREGROUND_SERVICE, FOREGROUND_SERVICE_MEDIA_PROJECTION
   and the user-visible notification. Use a fresh consent token each time.
   Playback capture is off by default. It requires RECORD_AUDIO approval
   and respects the source app's capture policy.
2. Construct `AndroidProjection` with the approved projection, density,
   playback choice and error callback. Call its blocking `run` on a worker
   with the route factory, grant provider and optional SessionOptions. Close
   the projection and WirelessLink on cancellation. The adapter owns a single
   VirtualDisplay and replaces its Surface on reconnect. Codec output uses
   H.264 Annex B plus negotiated AAC or LPCM. Input events are passed to
   onInput for the application's own UI policy. No global input injection.
3. For protected storage, `AndroidTrust(context, recordAlias)` opens an
   existing AES-GCM Android Keystore key. Its authorize method passes the
   existing EC signing handle to the approval callback. Return a Provision
   using that handle after authorization. The caller manages key enrollment,
   invalidation and revocation. Trust records live under noBackupFilesDir.
4. The active network watcher invalidates a lost route and stops on release.
   Tests confirm a stale loss callback cannot end the next attempt.

Run `./build.sh && ./device.sh && ./android-test.sh && ./dex-check.sh`.
The last two checks also require unzip. Test dependencies are pinned in
integration/robolectric.lock. The Java module opening applies only to
Robolectric's file descriptor shadow. Six Android 15 framework tests passed
for routing before approval, denied permissions, simulated USB open and
close, absent keys, media formats and projection revocation. D8 8.7.18
converted the libraries plus Kotlin and coroutines to API 29 DEX. These
checks do not execute a vendor codec, real capture, device Keystore, physical
USB transfers or BLE handoff.

## Authentication and detach ordering (2026-12-13)

A receiver that sent an invalid proof and immediately closed USB could cause
the engine to report LOST and retry. The regression failed on the earlier
build. A completed rejection now takes priority over concurrent EOF. Invalid
channel assignments, unknown services and malformed mux records terminate as
INVALID. Detaching without a response remains recoverable.

The patched build passed 129 JVM tests and 20 repetitions of the six USB
tests (120 executions, including 160 immediate-detach rejection trials).
All six Robolectric tests and D8 conversion passed. The independent receiver
passed 100 timed trusted sessions after warmup with median 11.26 ms and
p95 21.32 ms to stream callback on local pipes. JVM descriptors stayed at
18 and no named session workers remained. Physical validation is outstanding.
