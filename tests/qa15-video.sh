#!/usr/bin/env bash
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd -P)
cd "$root"
./project check
scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
work="$scratch/build"
mkdir "$work"
git archive HEAD | tar -xf - -C "$work"
cp -a --reflink=auto .deps "$work/.deps"
cd "$work"
python3 tools/dependency_cache.py --offline
./build.sh
kotlinc -cp build/carlinkpro.jar tests/QA15Video.kt -d "$scratch/qa15.jar"
make_clip() {
    local target=$1 size=$2 frames=$3 gop=$4
    ffmpeg -nostdin -v error -f lavfi -i "testsrc2=size=$size:rate=30" \
        -frames:v "$frames" -c:v libx264 -threads 2 -preset ultrafast -g "$gop" -bf 0 \
        -x264-params scenecut=0:aud=1:repeat-headers=1 -f h264 "$target"
}
check_case() {
    local dir=$1 expected=$2 mixed=$3
    ffprobe -v error -f h264 -show_packets -show_entries packet=size,flags -of json "$dir/input.h264" > "$dir/packets.json"
    python3 - "$dir" "$expected" <<'PY'
import json, pathlib, sys
p = pathlib.Path(sys.argv[1])
packets = json.loads((p / "packets.json").read_text())["packets"]
assert len(packets) == int(sys.argv[2])
(p / "packets.txt").write_text("".join(f"{x['size']} {int('K' in x['flags'])}\n" for x in packets))
PY
    timeout 120s kotlin -J-Xmx256m -cp "build/carlinkpro.jar:$scratch/qa15.jar" QA15VideoKt "$dir"
    python3 tests/qa15_video_oracle.py "$dir"
    for file in input.h264 out.ts; do
        ffprobe -v error -select_streams v:0 -show_frames -show_entries frame=key_frame,width,height,pict_type -of json "$dir/$file" > "$dir/$file.frames.json"
        filters=()
        if [[ "$mixed" == yes ]]; then
            filters=(-vf "scale=1280:1280:force_original_aspect_ratio=decrease,pad=1280:1280:(ow-iw)/2:(oh-ih)/2")
        fi
        ffmpeg -nostdin -v error -xerror -threads 2 -filter_threads 1 -i "$dir/$file" -map 0:v:0 \
            "${filters[@]}" -pix_fmt yuv420p -fps_mode passthrough -f framehash -hash sha256 - \
            | awk -F, '!/^#/ {gsub(/[[:space:]]/,"",$NF); print $NF}' > "$dir/$file.hashes"
        test "$(wc -l < "$dir/$file.hashes")" -eq "$expected"
    done
    python3 - "$dir" "$expected" "$mixed" <<'PY'
import json, pathlib, sys
p = pathlib.Path(sys.argv[1])
def frames(name):
    return [(f["key_frame"],f["width"],f["height"],f["pict_type"]) for f in json.loads((p / (name+".frames.json")).read_text())["frames"]]
a,b = frames("input.h264"),frames("out.ts")
assert a == b and len(a) == int(sys.argv[2])
if sys.argv[3] == "yes":
    assert len({(w,h) for _,w,h,_ in a}) == 3
print("QA-15: decoded frame dimensions, types and IDR flags match", len(a))
PY
    cmp "$dir/input.h264.hashes" "$dir/out.ts.hashes"
    echo "QA-15: $(basename "$dir"): $expected/$expected decoded frame SHA-256 matches"
}
for name in short long portrait mixed; do mkdir "$scratch/$name"; done
make_clip "$scratch/short/input.h264" 320x240 45 15
make_clip "$scratch/long/input.h264" 1280x720 150 120
make_clip "$scratch/portrait/input.h264" 720x1280 45 30
cat "$scratch/short/input.h264" "$scratch/long/input.h264" "$scratch/portrait/input.h264" > "$scratch/mixed/input.h264"
check_case "$scratch/short" 45 no
check_case "$scratch/long" 150 no
check_case "$scratch/portrait" 45 no
check_case "$scratch/mixed" 240 yes
cd "$root"
./project check
git diff --exit-code HEAD
echo "QA-15: 480/480 expected frames across four cases; no intentional drops configured"
