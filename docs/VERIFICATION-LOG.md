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

No new roadmap groups executed yet.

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
