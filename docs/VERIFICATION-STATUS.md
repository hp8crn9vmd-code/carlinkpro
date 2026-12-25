# CarLinkPro — Verification status

2026-12-13 | [Roadmap](VERIFICATION-ROADMAP.md) | [Evidence / defects](VERIFICATION-LOG.md)

## Checkpoint

- Current pinned baseline: `1a763408a612a3facf90648d96fb4f7b771adc43` (105 files; `README.md` and `.gitignore` are no longer pinned) after the approved [RT-03 encoder level fix](RT-03-ENCODER-LEVEL.md), following [RT-02](RT-02-TOUCH-GEOMETRY.md) `e72a5a92d1da77a3ef6935c2af05fa77255d795f` and [RT-01](RT-01-MEDIA-PATH.md) `5498d124f0f929727bbff20c85ef0feab119ebc1`; original: `597c760716a746c8a21e1068feed6c5d19371835`. Earlier QA evidence was recorded against previous baselines.
- Existing evidence: Pre-merge verification passed: 129 JVM, 6 Android, 14 SDK; baseline engine/device JAR and AAR hashes match; decoded audio/video matches. Subsequent [main rerun](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49124856417) passed.
- [Pre-merge run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49123017524) | [Main run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49123565601)
- ICCOA: use pinned independent C receiver and native IP/BLE simulations; AAC/PCM negotiated; disposable trust fixtures only. No public release existed at last review.
- New roadmap acceptance: **24/38 software, 0/4 physical; 24/42 total** (QA-23 to QA-27 and QA-33 run ahead of phase order at the owner's request). QA-14 display negotiation verified at simulated scope with limitations. Next: P03 / QA-16.

## Phase dashboard

| Phase | Status | Passed / planned |
|---|---|---|
| P00 Baseline and scope | PASS | 4/4 |
| P01 Protocol and trust | PASS | 5/5 |
| P02 Transport and discovery | PASS | 4/4 |
| P03 Media, display and input | IN_PROGRESS | 5/9 |
| P04 Recovery and performance | IN_PROGRESS | 5/8 |
| P05 Application integration and release readiness | IN_PROGRESS | 1/8 |
| P06 Physical validation and stable qualification | NOT_RUN | 0/4 |

## Task register

Status values: NOT_RUN, IN_PROGRESS, PASS, FAIL, BLOCKED, N/A (approved only). Update after evidence, not on code completion alone.

| ID | Phase | Group | Status | Evidence / defect |
|---|---|---|---|---|
| QA-01 | P00 | Original integrity | PASS | [Main guard step](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49126060269/job/151117969193); complete recursive Git tree comparison; see evidence log. |
| QA-02 | P00 | Reproducible build | PASS | [3/3 independent builds and full regression](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49126400989) |
| QA-03 | P00 | Dependency verification | PASS | [Controlled HTTPS, warm cache, offline hashes and regression](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49127679081) |
| QA-04 | P00 | Artifact integrity | PASS | [Independent package and stage verification](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49128452910) |
| QA-05 | P01 | Protocol encoding | PASS | [Golden vectors and 90 round-trip cases; full regression](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49129337734) |
| QA-06 | P01 | Protocol fuzzing | PASS | [100,000/100,000 seeded cases and full regression](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49129991676) |
| QA-07 | P01 | Handshake matrix | PASS | [Four transport state matrices, eight synthetic version cases, loopback timeout and full regression](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49132141782) |
| QA-08 | P01 | Authentication | PASS | [18 synthetic peer cases and full pairing-store regression](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49134809507); no OEM interoperability claim. |
| QA-09 | P01 | Encryption | PASS | [112 round trips, 808 invalid-envelope rejections, AES-GCM/HKDF vectors](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49135966470); envelope alone does not prevent replay. |
| QA-10 | P02 | USB transport | PASS | [13 mux cases, 15 USB route cases, blocked-read cancellation and Android accessory lifecycle](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49138067019); simulated only. |
| QA-11 | P02 | USB debugging | PASS | [6 argument rejections, 3 unavailable-tunnel retry matrices and 10 relay lifecycle cases](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49139863334); local simulation only. |
| QA-12 | P02 | Wireless debugging | PASS | [19 relay matrix cases and 6 loss/reconnect cases](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49152582364); simulated local relay only. |
| QA-13 | P02 | Native wireless | PASS | [8 BLE payload, 16 incomplete/invalid endpoint, 8 route selection, 6 native IP cases and BLE candidate evidence](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49211838513); simulated only. |
| QA-14 | P03 | Display matrix | PASS | [108 policy, 11 fallback/rejection and 36 RTSP negotiation cases](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49212835792); simulated negotiation only; native rendering and live rotation not established. |
| QA-15 | P03 | Video integrity | PASS | [1,440/1,440 decoded frames identical over six streams incl. long GOP, all-intra, 200 KB IDR, six-resolution changes and AAC](QA-15-VIDEO.md); bitstreams byte-identical; no B-frames, in-memory only. |
| QA-16 | P03 | Frame pacing | NOT_RUN | — |
| QA-17 | P03 | Bitrate control | NOT_RUN | — |
| QA-18 | P03 | Audio integrity | PASS | [1,440,000/1,440,000 LPCM samples exact over five signals; 945/945 AAC frames byte- and decode-identical](QA-18-AUDIO.md); 48 kHz stereo, no device capture. |
| QA-19 | P03 | A/V synchronization | NOT_RUN | — |
| QA-20 | P03 | Touch accuracy | PASS | [10,000/10,000 seeded points and 2,000 gestures match an exact-fraction oracle](QA-20-21-TOUCH.md) after the [RT-02](RT-02-TOUCH-GEOMETRY.md) off-by-one fix; geometry only. |
| QA-21 | P03 | Multi-touch | PASS | [500/500 seeded 1–10 pointer gestures in order across chunk boundaries; 6/6 malformed objects dropped](QA-20-21-TOUCH.md); parser only. |
| QA-22 | P03 | OEM events | NOT_RUN | — |
| QA-23 | P04 | Session recovery | PASS | [1,000/1,000 recovery cycles across three failure stages, 200 terminal no-retry checks](QA-23-26-27-RECOVERY.md); loopback IP only, run ahead of phase order. |
| QA-24 | P04 | Concurrency | PASS | [5,000/5,000 close races over eight session points](QA-24-25-RACES-FAULTS.md); loopback IP only, run ahead of phase order. |
| QA-25 | P04 | Fault injection | PASS | [300/300 seeded injections of twelve faults](QA-24-25-RACES-FAULTS.md); codec, permission and radio faults deferred. |
| QA-26 | P04 | Memory leak | PASS | [Heap after GC 3.7 MB baseline, no growth over 20 samples / 1,000 cycles](QA-23-26-27-RECOVERY.md); JVM heap only, no Android RSS. |
| QA-27 | P04 | Resource leak | PASS | [Threads and file descriptors at baseline after each of 1,000 cycles](QA-23-26-27-RECOVERY.md); no codec/display lifecycle. |
| QA-28 | P04 | Latency benchmark | NOT_RUN | — |
| QA-29 | P04 | Throughput benchmark | NOT_RUN | — |
| QA-30 | P04 | Short stress | NOT_RUN | — |
| QA-31 | P05 | Combined SDK | NOT_RUN | — |
| QA-32 | P05 | Android APK build | NOT_RUN | — |
| QA-33 | P05 | R8 compatibility | PASS | [Minified consumer at API 29/35 without SDK keep rules; 129/129 tests on R8-minified library](QA-33-R8.md); no Gradle APK or device run. |
| QA-34 | P05 | Android emulator | NOT_RUN | — |
| QA-35 | P05 | Permissions | NOT_RUN | — |
| QA-36 | P05 | Security audit | NOT_RUN | — |
| QA-37 | P05 | API compatibility | NOT_RUN | — |
| QA-38 | P05 | Release validation | NOT_RUN | — |
| QA-39 | P06 | Physical connections | NOT_RUN | — |
| QA-40 | P06 | Vehicle display and OEM priority | NOT_RUN | — |
| QA-41 | P06 | Vehicle audio and performance | NOT_RUN | — |
| QA-42 | P06 | Extended endurance | NOT_RUN | — |

## Resume rule

Continue the earliest incomplete phase and record the next task ID, branch, commit, run URL and blockers here. Update counts from the register; never count excluded, blocked or N/A as passes. Physical qualification cannot be completed without hardware and authorization.
