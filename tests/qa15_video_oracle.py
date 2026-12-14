"""Independent MPEG-TS/PES byte and keyframe oracle for QA-15."""
import json
import pathlib
import sys

root = pathlib.Path(sys.argv[1])
manifest = [tuple(map(int, line.split())) for line in (root / "packets.txt").read_text().splitlines()]
source = (root / "input.h264").read_bytes()
ts = (root / "out.ts").read_bytes()
assert ts and len(ts) % 188 == 0
units, random_access = [], []
continuity = {}
for offset in range(0, len(ts), 188):
    p = ts[offset:offset+188]
    assert p[0] == 0x47 and not p[1] & 0x80
    pid = ((p[1] & 31) << 8) | p[2]
    start = bool(p[1] & 0x40)
    mode, cc = (p[3] >> 4) & 3, p[3] & 15
    assert mode in (1, 3)
    if pid in continuity:
        assert cc == (continuity[pid] + 1) % 16
    continuity[pid] = cc
    if pid != 0x1011:
        continue
    pos = 4
    flags = 0
    if mode == 3:
        size = p[4]
        assert size <= 183
        if size:
            flags = p[5]
        pos += size + 1
    if start:
        assert p[pos:pos+4] == b"\x00\x00\x01\xe0"
        assert p[pos+4:pos+6] == b"\x00\x00"
        assert p[pos+7] & 0x80
        header_end = pos + 9 + p[pos+8]
        assert header_end <= 188
        units.append(bytearray(p[header_end:]))
        random_access.append(int(bool(flags & 0x40)))
    else:
        assert units
        units[-1].extend(p[pos:])
assert len(units) == len(manifest)
assert [len(u) for u in units] == [size for size, _ in manifest]
assert random_access == [key for _, key in manifest]
assert b"".join(units) == source
print(f"QA-15: {len(units)} PES access units byte-identical; keyframe flags and TS continuity match")
