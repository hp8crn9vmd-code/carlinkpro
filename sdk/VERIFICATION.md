# Android SDK verification

Baseline 975adad8b1a7ea16192df88ce914fa721a9e60e7. All additions live in sdk/. The packaging check extracts each original library JAR from the AAR and compares every byte with the build input.

## 2026-12-13 software run

* JDK 21, Kotlin CLI 2.1.20, Android 35 revision 2 and D8 8.7.18 with minimum API 29.
* Source and dependency checks passed. Original suite 129/129 JVM and 6/6 Robolectric tests passed.
* SDK 11/11 passed, including 3 Android 15 Robolectric tests, 200 concurrent cancellation iterations, permission denial, terminal states, touch mapping, recovery and bounded diagnostic history.
* The pinned external C receiver validated authentication, quick resume, RTSP PLAY, RTP, MPEG-TS tables, video PES and ADTS framing in 12 sessions. One pairing and 11 resumptions used disposable test identities. Four sessions used the USB multiplexer over pipes, four each used the two debugging modes through local TCP relays. The measured times from session start to PLAYING in milliseconds were 66, 30, 58, 25, 16, 18, 14, 12, 9, 15, 95, 18. These are synthetic transport measurements on one machine.
* D8 built a release dex from the packaged classes, original JARs, Kotlin and coroutines. No app was installed.

The simulated peers use synthetic media. No Android system emulator, hardware codec, physical accessory, Wi-Fi handoff, ADB link, OEM identity or production vehicle was exercised. See the parent README for the engine's validation limits.
