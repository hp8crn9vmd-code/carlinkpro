# QA-20 and QA-21 — Touch accuracy and multi-touch

Run `bash tests/qa20-touch.sh` (`QA20_POINTS` default 10,000).

QA-20 compares `Touch.fit` and `UibcMapper.map` with an independent oracle that follows the documented formula (scale = min(W/cw, H/ch), centered offsets) in exact BigInteger fractions. Points are seeded (seed 20) over eight video sizes (the six roadmap sizes plus 640x480 and 800x480) and nine phone screens (portrait, landscape, square, foldable), with one quarter placed on exact content pixel and bar boundaries. Pointer IDs, action, gesture flag and content size must be kept. 2,000 multi-pointer gestures (1–10 pointers) must be rejected as a whole exactly when any pointer is outside the content. Empty, zero-size and extreme inputs must return null.

QA-21 builds 500 seeded gestures with 1–10 pointers (down, pointer down, moves, pointer up, up or cancel) and interleaved key events, delivers the UIBC JSON in random 1–64 character chunks, and requires the parsed events in exact order with no pointer left down. Six malformed objects (11 pointers, missing coordinates, zero count, no action, numeric overflow) must be dropped while the next valid object still parses.

Result after [RT-02](RT-02-TOUCH-GEOMETRY.md): 10,000/10,000 points (6,169 inside, 3,831 outside, 2,479 on edges), 2,000/2,000 gestures, 500/500 multi-touch sequences (11,479 events) and 6/6 malformed objects passed. Before RT-02 the floating-point code differed from the oracle on 27 and 199 of the same points.

Limitations: geometry and parsing only. Android MotionEvent delivery, host crop or rotation transforms and receiver touch hardware are not covered.
