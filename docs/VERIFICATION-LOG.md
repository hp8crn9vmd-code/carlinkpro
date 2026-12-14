# CarLinkPro — Evidence and defect register

[Roadmap](VERIFICATION-ROADMAP.md) | [Status](VERIFICATION-STATUS.md)

## Historical checkpoint (not new roadmap acceptance)

| Date | Source | Observation |
|---|---|---|
| 2026-12-13 | [Pre-merge run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49123017524) and [main run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49123565601) | Pre-merge verification passed: 129 JVM, 6 Android, 14 SDK; baseline engine/device JAR and AAR hashes match; decoded audio/video matches. Post-merge job still in progress at last query. |

## Known limitations / blockers

| ID | Scope | State | Description / next action |
|---|---|---|---|
| LIM-001 | QA-08, QA-36, P06 | OPEN | OEM identity and production vehicle interoperability not established. Use disposable identities; obtain authorization for hardware tests. |
| LIM-002 | QA-31–35 | OPEN | Existing D8/Robolectric checks are not a full AGP/R8 APK install on Android system emulator. |
| LIM-003 | P06 | BLOCKED | Physical phone/receiver/vehicle and authorized test environment required; no physical claims. |
| LIM-004 | QA-38 | OPEN | No GitHub Release at review; stage locally and obtain approval before publication. |

## New execution records

### QA-14 — Display negotiation and orientation matrix, 2026-12-14 UTC

- Candidate `0d28d933526c57dede9bfd00a49c1611709bde01`, [successful run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49212835792), job 151396309651: 108/108 display and CEA/custom target policy cases, 11/11 unsupported capability/fallback/malformed display cases, 36/36 RTSP M1-M7 negotiation cases. Existing regression passed (129 JVM, 6 Android, 14 SDK). Original guard and pinned artifact checks passed.
- Reported native display metadata and custom target helper do not imply live native-size output; engine publishes the negotiated CEA mode. Fresh sessions tested, in-session rotation not established. No physical encoding, rendering, full-screen or vehicle compatibility claim. No runtime change or new release. QA-14 PASS at negotiation scope; P03 1/9; total 14/42. Next independent gate QA-15.

### QA-13 — Native wireless transport and discovery, 2026-12-14 UTC

- Candidate `289821b9c7bd3cfaa2fff44aab4002b9abc49062`, [successful run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49211838513), job 151393105044: 8/8 BLE bootstrap payloads, 16/16 incomplete/invalid endpoint cases, 8/8 route selection/ambiguity/loss cases, competing BLE observations and nonconnectable update, 6/6 native IP loss/timeout, retry budget and release cases. Existing regression (129 JVM, 6 Android, 14 SDK) passed; includes native receiver auth/control/media/touch fixture. Original guard and pinned artifact checks passed.
- Synthetic BLE metadata and local native IP simulation only; no physical GATT, radio, phone or vehicle interoperability. No production runtime or artifact digest changes and no new release. QA-13 PASS at simulated scope; P02 4/4, total 13/42; next QA-14.

### QA-12 — Wireless debugging relay recovery, 2026-12-13 UTC

- Candidate `0547de407f50da1a65640b41c41c73ee4d1e2963`, [successful run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49152582364), job 151202631303. Six invalid argument rejections, three unavailable-tunnel retry matrices, ten protocol-specific relay lifecycle cases and six partial-frame loss, fresh reconnection and retry exhaustion cases passed (25/25). Exact LOST retry events, terminal reasons and EOF cleanup verified. Existing regression passed (129 JVM, 6 Android, 14 SDK). Original guard and pinned artifact checks passed. Conditional gates not executed are not counted again.
- Local simulated TCP relay interruption only: no physical wireless ADB, radio, phone or vehicle verification. No production runtime or artifact digest changes; no new release. QA-12 PASS; P02 3/4; total 12/42. Next independent gate QA-13.

### QA-11 — Authorized USB debugging relay, 2026-12-13 UTC

- Candidate `cbc06984e19c01f3563528eba9a29652f8c77b1c`, [successful run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49139863334), job 151162032137. Six invalid argument rejections, three unavailable-tunnel retry matrices and ten protocol-specific localhost relay cases passed (authorization denial, fragmented invalid-service and cancellation). Existing full regression passed (129 JVM, 6 Android, 14 SDK). Original guard and pinned artifact verification passed. Conditional gates not executed are not counted again.
- No physical ADB daemon, cable or vehicle verification. No production runtime changes, artifact digest changes or new release. QA-11 PASS at local relay scope; P02 2/4, total 11/42. Next independent gate QA-12.

### QA-10 — Simulated USB transport, 2026-12-13 UTC

- Initial candidate `4ad6cbef5c351f4dcc85a706ea4d1bf15293d38c`, [failed run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49137127297), job 151153364594: 13/13 mux cases passed; test assertion at QA10Usb.kt:44 checked release count before concurrent cleanup had completed. Corrected test awaits actual release completion with a bounded 3-second deadline, preserving exactly-once assertion; no engine patch.
- Corrected candidate `705c6655b75a8cd24cf9c7c951144edba3ad6ad0`, [successful run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49138067019), job 151156337470: 13/13 split/coalesced mux cases, 15/15 real USB route EOF/truncation/invalid-service and fresh-resource cases, blocked-read cancellation and exactly-once release passed. Android Robolectric competing accessories, permission isolation, denial, detach and reattach passed. Existing regression passed (129 JVM, 6 Android, 14 SDK); original guard and pinned artifact hashes passed. Conditional gates not run are not counted again.
- No physical AOA, vehicle or radio verification. No runtime change or new release. QA-10 PASS, P02 1/4, total 10/42; next QA-11.

### QA-09 — Encryption verification, 2026-12-13 UTC

- Candidate `6f6fd46f8ad6bcebe8b47a51475e747acec73cc5`; [successful Actions run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49135966470), job 151149678538. AES-GCM known-answer and RFC5869 HKDF vectors passed; 112/112 independent JCA and round-trip cases and 808 malformed/tampered/wrong-key rejections passed. Envelope codec alone does not track replay. Full existing regression passed (129 JVM, 6 Android, 14 SDK).
- No OEM credential operations, physical compatibility claims, runtime changes, artifact digest changes or new release. Conditional gates not run are not counted again. QA-09 PASS for documented algorithm behavior; P01 5/5; overall 9/42. Next independent gate QA-10.

### QA-08 — Synthetic authentication accepted, 2026-12-13 UTC

- Candidate `faa966aaecc420336d4b97e13b0deb3ef172c598`; [completed Actions run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49134809507), job 151145992914. 18 synthetic peer proof, denial, malformed, tamper and replay cases passed; full existing engine regression (129 JVM), Android (6), SDK (14) and pairing-store tests passed. Existing pairing-store suite covers expiry, denial, identity substitution, transport binding, tampered records and single-use grants.
- No physical vehicle or OEM credential verification. No runtime or digest changes; no new release. Conditional QA steps and manual upload skipped as configured. QA-08 PASS; P01 4/5; overall 8/42. Next QA-09.

### QA-07 — Handshake matrix, completed 2026-12-13 UTC

- Candidate `60c85bc6604d779ee9620052b05f768249c411f7`; [completed Actions run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49132141782), job 151137482097. Four transport state matrices passed; eight synthetic USB/IP version negotiation cases passed (1793, USB-only 1281, and rejected values); real loopback silent-peer engine timeout passed. Full existing SDK regression and original-file guard passed.
- Local synthetic peers only, not physical vehicle or OEM interoperability evidence. QA-02, QA-04, QA-05, QA-06 and manual upload conditionally skipped in this run, not counted as new passes. Only additive tests/docs and CI wiring changed. QA-07 PASS; P01 3/5; total 7/42. Next QA-08.

### QA-06 — Protocol fuzzing, completed 2026-12-13 UTC

- Candidate `49033cc008d8b103366b402680e3ef28a3cc457f`; [completed Actions run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49129991676), job 151130591617. Seed 20261213, attempted 100,000; passed 100,000; failed 0. Valid UCar, malformed UCar, USB mux, protobuf and UIBC each passed 20,000 cases. JVM heap cap and execution timeout enforced by harness. Full existing SDK regression and original-file guard passed.
- Bounded local synthetic parser testing only, not exhaustive verification or physical interoperability. QA-02, QA-04, QA-05 and manual upload conditionally skipped, not counted as new passes. Only additive tests/docs and CI wiring changed; QA-06 PASS. Next QA-07.

### QA-05 — Protocol encoding, completed 2026-12-13 UTC

- Candidate `1026545cc3ab6a5efc9cee48944120f7012bbc6d`; [completed Actions run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49129337734), job 151128467908. Synthetic golden UCar headers, CRC, proto3, unknown fields and USB mux passed. 90 concatenated round-trip cases passed. Full existing SDK regression and original-file guard passed.
- Representative implemented wire paths only; no physical receiver or OEM interoperability claim. QA-02, QA-04 and manual artifact upload conditionally skipped, not counted as new passes. Only additive tests/docs and CI wiring changed; QA-05 PASS. Next QA-06.

### QA-04 — Artifact integrity, completed 2026-12-13 UTC

- Candidate `6c3d2b7347e681cab1dbb8a800cc5c9fef3edd8b`; [completed Actions run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49128452910), job 151125638928. Existing SDK regression and staging succeeded, followed by independent clean build and adapter compilation. Archive layout, CRC, manifest, class/resource payloads, Kotlin metadata, duplicate detection and rebuilt/staged AAR equality checks passed.
- Exact stage allowlist, license/provenance file equality, complete SHA-256 coverage and focused credential-marker checks passed. Historical ZIP/Patch not applicable because CarLinkPro has no such existing export; no additional acceptance credit assigned for that subcheck.
- QA-04 PASS; P00 4/4. No comprehensive secret or legal certification claimed. No new release published. QA-02 repeated-build and manual upload steps skipped by design, not new passes. Next: P01 / QA-05.

### QA-03 — Dependency verification, completed 2026-12-13 UTC

- Candidate `1c641a0a5893d9525e56fbc46b4e3844ccd3cd30`, [completed Actions run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49127679081), job 151123176206. Ubuntu 24.04, existing pinned toolchain and unchanged dependency locks. Warm Actions cache restored successfully and SHA-256/offline completeness checks passed. Prior QA-02 cold-cache build evidence remains applicable.
- Commands: python3 tests/test_dependency_cache.py (6/6); python3 tests/test_dependency_rate_limit.py (3/3). Real curl against controlled loopback HTTPS: 429, 429, 200 recovered with verified dependency; six 429 responses exhausted retry budget and left no partial file; recovery with invalid SHA-256 was rejected. Retry-After spacing assertions passed. No external rate-limit traffic generated. This proves tested retry behavior, not permanent availability of third-party servers.
- Full regression passed: 129 JVM (reference and candidate), 6 Android, 14 SDK; both JARs and AAR match; decoded audio/video match. Original guard 107/107. Candidate changed only CI and added test/docs; no runtime code, dependency versions, credential or engine changes. QA-02 and manual artifact upload steps were conditionally skipped by design, not counted as new passes; QA-02 was previously independently accepted.
- QA-03 PASS. Next: QA-04 artifact integrity. No production release or physical validation claimed.

### QA-02 — Reproducible build, 2026-12-13 UTC

- Candidate `fe9f170f035c7403393c5893c2986b70f5861c8f`, [completed Actions run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49126400989), job 151119057384. Three independent Git archives, first cold dependency cache, second and third isolated copies of verified dependencies. JDK 21, Kotlin CLI 2.1.20, API 35 r02. Command: bash tests/qa02-reproducible-build.sh.
- All three runs emitted identical digests: engine JAR 16adff47742079d76e45087fc9e5b5f95ea622b755581b372ba8f4174c4ee973; device JAR d24d27ff90fc2882a506afc259a622730857c30e4e12463cdc5a5558b524ddfd; SDK AAR a7506d4a9e2ac29796eee73f765de22d502dce8ca3291b86be9828095b119a88. Original raw-file hash manifests unchanged, 107/107, no runtime changes. Full regression passed: 129 JVM (reference and candidate), 6 Android, 14 SDK, decoded audio and video matched; six cache safeguards passed in the same workflow.
- QA-02 PASS. QA-03 warm Actions cache restore not established by this run (cache miss); controlled HTTP 429 retry test remains pending. QA-03 remains IN_PROGRESS. No publication or physical vehicle validation.

### QA-01 — Original integrity, 2026-12-13 UTC

- Reviewed main commit: `cf5f08ac3722f4538c25ca066c99856b5e84ede9`; immutable original baseline: `597c760716a746c8a21e1068feed6c5d19371835`; pre-roadmap tree: `169eed5befbc5c51f6d3b2ad85b20eb1f6cb4257`; roadmap publication checkpoint: `20ce14a044b0366d8c904f782085c3b1e299fe2e`.
- Independent GitHub recursive tree comparison (all entries, no truncation): original 107/107 paths retain identical blob IDs, Git modes and types; zero missing or modified originals. Pre-roadmap 117 files: zero missing, one approved CI-only modification (.github/workflows/sdk.yml), six additions. Roadmap checkpoint 120 files: zero missing, three modified paths (approved CI workflow and the status/log documents), three added test/tool/docs files. No runtime, engine, SDK, native script or dependency-lock changes.
- [Main guard step](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49126060269/job/151117969193) reported success on this exact commit. The unchanged tests/guards.sh runs ./project check and ./project hashes piped to sha256sum --check --quiet. The original guard compares HEAD, index, raw file Git blob hashes and executable modes against the pinned baseline; SHA-256 is generated from raw bytes and rechecked. Negative cases reject existing staging directory, unknown command, altered executable bit, unexpected SDK source and changed SDK manifest using a disposable index. [Prior completed candidate verification](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49125544397) also passed the guards.
- Acceptance: QA-01 PASS, no exclusions for this group. Overall main workflow was still running at observation; this is a completed guard-step result, not an assertion that the entire run passed. Existing credential-related limitations remain unchanged. Next: QA-02, three independent reproducible builds under pinned toolchain; QA-03 remains in progress.

### QA-03 — Initial infrastructure mitigation, 2026-12-13 UTC

- Tested source: `c8853f0e2e3f8123422a3366b20a896c1cf0e2c6`; branch: standardize/qa03-dependency-resilience; [successful Actions run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49125544397). [Previous main run](https://github.com/hp8crn9vmd-code/carlinkpro/actions/runs/49124856417) also passed after rerunning the HTTP 429 failure.
- Ubuntu 24.04, existing JDK 21/Kotlin 2.1.20 toolchain. Six new cache unit checks passed; cold cache populated and verified using pinned SHA-256; offline dependency completeness check passed; cache save succeeded.
- Existing regression results: 129 JVM (run twice for independent builds), 6 Android, 14 SDK; both JARs and AAR match; decoded video and audio match. Original guard passed for 107/107 baseline files. Candidate comparison: one CI workflow modified, three test/tool/docs files added; no runtime or original dependency changes.
- Outcome: initial mitigation PASS; overall QA-03 IN_PROGRESS. A warm cache restore and controlled actual HTTP 429 retry test are not yet evidenced. Cache save on a feature branch does not establish cache reuse on main. No production or physical validation claimed.

Append one record per attempt; preserve prior failures and exact results.

- Record ID / UTC timestamp / QA ID / phase:
- Repository SHA / baseline SHA / branch / PR:
- Environment (OS, CPU, JDK, Kotlin, Android, tools, hardware or simulator):
- Command / seed / fixture / predeclared criteria:
- Expected / actual / totals (pass, fail, skip, blocked, N/A) / measurements:
- Original-file diff and artifact hashes:
- Run URL / redacted report path / evidence digest:
- Outcome / defect reference / next action:

## Defect template

DEF-YYYYMMDD-NNN | QA ID | severity (critical/high/medium/low) | reproducible steps | expected/actual | evidence | affected scope | root cause (unknown until proven) | proposed fix | approval required? | retest | status. Never alter the original engine or SDK to make a test pass without separate approval.
