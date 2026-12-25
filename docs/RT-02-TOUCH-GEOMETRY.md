# RT-02 — Exact touch coordinate mapping

Approval: the project owner allowed runtime code changes for CarLinkPro on 2026-12-17 and asked on 2026-12-18 to continue towards zero errors. This record is the documented approval and new baseline for this correctness fix.

## Defect found by QA-20

`Touch.fit` (SDK, `sdk/src/Session.kt`) and `UibcMapper.map` (`android/projection/.../Uibc.kt`) computed the aspect-fit inverse with `Double` and `Float` arithmetic. When the exact coordinate is a whole number, rounding could land just below it, so the truncated pixel was one too small, and a point exactly on a bar edge could be accepted or rejected wrongly. Over the 10,000 seeded QA-20 points the previous code disagreed with an exact-fraction oracle on 27 points (`Touch.fit`) and 199 points (`UibcMapper`). Example: video 1920x1080 to content 720x1600, frame point (1041,119) must map to (480,176); the old code returned (479,176).

## Change

Both functions now compute each coordinate as an exact integer numerator and denominator (Long), check the bars with integer comparisons, and floor exactly (`Touch.fit`) or perform one correctly rounded division per axis (`UibcMapper`, which still returns Float). Semantics are unchanged: centered aspect-fit, whole gesture rejected if any pointer is outside the content, same IDs and fields. Inputs beyond 2^20 pixels, which no display uses, now return null instead of risking overflow. `sources.lock` records the new blob of `Uibc.kt`.

## Evidence

`bash tests/qa20-touch.sh`: 10,000/10,000 points over eight video and nine screen sizes (including 2,479 on exact edges) match the oracle for both functions; 2,000/2,000 multi-pointer gestures; the original 129 JVM, Android adapter and SDK suites pass in `./project verify`.

## New baseline

`tools/targets.sh` pins the RT-02 commit and `tools/artifacts.sha256` holds the AAR digest built from it. Merge the pull request with a merge commit so the pinned commit stays in main's history.
