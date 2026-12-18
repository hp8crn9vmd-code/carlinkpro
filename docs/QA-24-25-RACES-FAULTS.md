# QA-24 and QA-25 — Close races and fault injection

Executed ahead of phase order at the project owner's request. Both use loopback synthetic peers and check, after every case, that every route was released exactly once, every grant was zeroed, no uncaught exception occurred, and JVM threads and `/proc/self/fd` returned to their baseline within three seconds.

## QA-24 (`bash tests/qa24-races.sh`, `QA24_CYCLES` default 1,000, seed 24)

Eight close points rotate: before `run`, inside the route factory, inside the authorize callback, during authentication, while waiting for CONTROL, while waiting for PLAY, while PLAYING with a producer thread writing video, and during retry backoff. Close comes after a seeded 0–3 ms delay, sometimes from two threads at once, and is repeated after completion. Every session must end CANCELLED; producers must stop with only `IllegalStateException` or `IOException`; outputs must become inactive.

Local result: 5,000/5,000 races (625 per close point) passed with no leak.

## QA-25 (`bash tests/qa25-faults.sh`, `QA25_ROUNDS` default 25, seed 25)

Twelve faults in seeded order per round, with one retry allowed and 400 ms auth/play deadlines:

| Fault | Required end | Attempts |
| --- | --- | --- |
| Auth peer closes at once | LOST | 2 |
| Auth peer stalls | TIMEOUT | 2 |
| Random bytes as auth reply | INVALID | 1 (never retried) |
| Auth reply truncated | LOST | 2 |
| Auth through 1–3 byte fragments with pauses | reaches PLAY, media received, CANCELLED | 1 |
| No CONTROL connection | TIMEOUT | 2 |
| Malformed RTSP (bad CSeq, huge length, junk) | LOST | 2 |
| RTSP peer EOF | LOST | 2 |
| Authorize callback throws | LOCAL_ERROR | 1 |
| Route factory throws | LOCAL_ERROR | 0 routes |
| TCP media sink closes under load | LOST then retried; no peer answers, so TIMEOUT | 2 |
| UDP sink with tiny buffer under load | producer never blocks; CANCELLED on close | 1 |

Local result: 300/300 injections passed with no leak.

Limitations: IP route only. Codec failure, MediaProjection/USB permission revocation and radio faults need Android or device runs (QA-34/35, P06).
