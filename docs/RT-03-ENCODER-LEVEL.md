# RT-03 — H.264 level and encoder fallback

Approval: on 2026-12-25 the project owner was shown the defect below and asked whether to change `sdk/src/Capture.kt` and `engine/device/AndroidProjection.kt` and update the reference values. The owner approved. This record covers those two files only.

## Defect found by the emulator tests

Screen capture sent no video on the Android 10 (API 29) emulator. Consent was granted and the session reached `PLAYING`, then closed with `ERROR` after 0 frames. The device log shows the cause:

```
E/ACodec: [OMX.google.h264.encoder] configureCodec returning error -38
E/MediaCodec: configure failed with err 0x80001001, resetting...
```

The encoder was asked for a profile (`KEY_PROFILE`) without a level (`KEY_LEVEL`), which this OMX encoder refuses. The same capture works on the Android 13 and 15 emulators.

## Change

- The encoder is asked for a level together with the profile. `ScreenCapture` picks the lowest Wi-Fi Display level from 3.1 to 4.2 whose limits fit the negotiated size, frame rate and bitrate. `AndroidProjection` uses the level already negotiated with the receiver.
- If the encoder still refuses, it is reset and configured once more without a profile and level. It then uses its own defaults.

No public API, wire format, dependency, authentication or transport changes.

## Limits

- On the fallback path the stream has the encoder's own profile, which may differ from the negotiated one. The previous code failed the session in that case.
- Only the Android emulator's software encoders were tested. No physical phone's encoder was.

## Evidence

- Before the change: `Capture` failed on the Android 10 emulator in both runs that reached it, [51762949788](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/51762949788) and [51764072573](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/51764072573).
- After the change: run [51765144963](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/51765144963) passed on Android 10 (debug), 13 and 15 (release, R8). On Android 10 the head unit received 35 frames from the emulator's encoder, with SPS, PPS and IDR.
- That run does not show whether Android 10 accepted the level or used the fallback. Two new unit tests cover the level choice and the fallback.
- Those runs used the fix without RT-02. The baseline below contains both, and the pull request repeats the emulator tests on it.
- `./project verify` passes on the new baseline: 129 JVM, 6 Android and 16 SDK tests, the independent C receiver, FFmpeg decoding and the AAR digest.

Open point: on Android 13 `Capture` failed once, in run 51762949788, and passed in the next two runs, one of them before this change. The cause is unknown. The test now reports the frame count, link state and visible window when it fails.

## New baseline

`tools/targets.sh` pins the RT-03 commit and `tools/artifacts.sha256` holds the AAR digest built from it. Merge the pull request with a merge commit so the pinned commit stays in main's history.
