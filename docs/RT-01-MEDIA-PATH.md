# RT-01 — Approved runtime optimization of the TS/RTP media path

Approval: the project owner (anas) chose "allow runtime code changes" for CarLinkPro performance work in the project thread on 2026-12-17. This is the separate documented approval and new baseline required by the [roadmap](VERIFICATION-ROADMAP.md) safeguards. It covers only the two files below; no API, wire format, dependency, authentication, transport or codec behavior changes.

## Changes

| File | Change |
| --- | --- |
| `android/projection/.../TsRtpStreamer.kt` | TS packets are written straight into the RTP datagram buffer. The PES header and elementary stream are packetized in place, without the per-PES `ByteArrayOutputStream` copy, the per-TS-packet 188-byte and adaptation-field allocations and the extra datagram copy. A full datagram is handed over and replaced; a partial one is trimmed. PAT/PMT sections are built once per stream. CRC-32/MPEG-2 uses a 256-entry table. Public API, thread safety (`@Synchronized`), counters, exception points and emitted bytes are unchanged. |
| `android/protocol-iccoa/.../UCarFrameReader.kt` | `crc16Arc` uses a 256-entry table instead of the bitwise loop. Same signature and result. |

## Evidence

Run `bash tests/rt01-streamer.sh`. It builds the candidate, runs the full original JUnit suite, then:

- 600 seeded sessions (video only, video+AAC, video+LPCM) with random and boundary-sized access units (0–250,000 bytes, every stuffing and datagram edge), keyframes, 33-bit timestamp wraparound and partial PCM packets. Every datagram must be byte-identical to the unmodified original streamer kept in `tests/reference/` (only the random RTP sequence origin is normalized; continuity is checked). Counters must match.
- Oversized bounded audio PES must be rejected exactly as in the original.
- 5,000 random buffers: table CRC-32/MPEG-2 and CRC-16/ARC equal the bitwise definitions.
- Benchmark: the `media-check.kts` workload (9,000 video + 9,000 AAC frames per round), median of nine interleaved rounds in one JVM, plus thread heap allocation per round.

One local run (Java 21, Linux container): original 162.2 ms, optimized 45.1 ms (3.59x faster, about 954 vs 3,429 MB/s of payload); heap allocation 867.9 MB vs 165.0 MB per round (5.26x less). In-memory packetization only: no network, encoder, device or receiver timing is implied. Garbage reduction matters most on Android, where it lowers GC pauses during projection.

## New baseline

`sources.lock` records the new blob IDs of both adapted files (`upstream.lock` keeps the upstream originals). `tools/targets.sh` now pins the RT-01 commit, and `tools/artifacts.sha256` holds the AAR digest built from it. `tools/originals.py` no longer pins verification layout paths (docs/, tools/, tests/, release/, `project`, the workflow), which did not exist in the previous baseline and are already the only paths allowed to change; all runtime files remain pinned byte for byte. The pull request must be merged with a merge commit so the pinned commit stays in main's history. Reference values must never be refreshed to hide a regression; any further runtime change needs its own approval and record.
