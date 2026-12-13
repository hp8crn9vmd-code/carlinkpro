# Android SDK verification

Baseline 975adad8b1a7ea16192df88ce914fa721a9e60e7. All additions live in sdk/. The packaging check compares every class and resource payload with the original compiler output. The two legacy JARs both used META-INF/main.kotlin_module. To avoid collisions in a consuming APK, only those resource paths are namespaced in the packaged copies. Their contents are unchanged.

## 2026-12-13 software run

* JDK 21, Kotlin CLI 2.1.20, Android 35 revision 2 and D8 8.7.18 with minimum API 29.
* Source and dependency checks passed. Original suite 129/129 JVM and 6/6 Robolectric tests passed.
* SDK 14/14 passed, including 4 Android 15 Robolectric tests, 200 concurrent cancellation iterations, permission denial, terminal states, touch mapping, recovery and bounded diagnostic history.
* The pinned external C receiver validated authentication, quick resume, RTSP PLAY, RTP, MPEG-TS tables, video PES and ADTS framing in 12 sessions. One pairing and 11 resumptions used disposable test identities. Four sessions used the USB multiplexer over pipes, four each used the two debugging modes through local TCP relays. The final test run measured session start to PLAYING in milliseconds as 114, 29, 137, 147, 28, 201, 18, 107, 13, 16, 239, 99 with both SDK suites running concurrently. These are synthetic transport measurements on one machine.
* D8 built a release dex from the packaged classes, original JARs, Kotlin and coroutines. No app was installed.
* The native IP route used loopback sockets to check UDP media, UIBC touch, reconnection after CONTROL loss and 20 invalid-proof replies immediately followed by EOF. All 20 rejections ended on attempt one.
* The additional engine FFmpeg round trip matched decoded SHA-256 values for video and audio with 60 H.264 access units, 95 ADTS frames and 1,577 RTP packets. The separate JVM synthetic media check reported 519,600 packets and 649,420,800 bytes in 0.416 seconds. This measures in-memory processing, not link speed.
* A simulated MediaCodec emitted scripted configuration and keyframe buffers. The test checked output offset handling, 1280×720 to 1920×1080 reconfiguration with one virtual display, and cleanup on consent revocation.
* The optional consumer check compiled a common Kotlin client and both original APIs against the two AARs, ran a class loading and endpoint smoke test, checked for duplicate entries and passed combined D8 conversion. It did not run Android Gradle Plugin or R8 shrinking.
* Two builds using the same original JARs produced the identical AAR SHA-256 `a7506d4a9e2ac29796eee73f765de22d502dce8ca3291b86be9828095b119a88`.

The simulated peers use synthetic media. No Android system emulator, hardware codec, physical accessory, Wi-Fi handoff, ADB link, OEM identity or production vehicle was exercised. See the parent README for the engine's validation limits.
