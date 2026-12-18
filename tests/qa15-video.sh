#!/usr/bin/env bash
# QA-15: decoded all-frame comparison and bitstream identity through the TS/RTP media path.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd -P)
cd "$root"
./project check
scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
source tools/targets.sh
work="$scratch/build"; media="$scratch/media"
mkdir "$work" "$media"
git archive HEAD | tar -xf - -C "$work"
mkdir -p "$work/$(dirname "$cache")"
cp -a --reflink=auto "$cache" "$work/$cache"
enc() { # name size fps seconds gop [extra x264 params]
  ffmpeg -v error -f lavfi -i "testsrc2=size=$2:rate=$3" -t "$4" -pix_fmt yuv420p -c:v libx264 -preset ultrafast -profile:v high \
    -g "$5" -keyint_min "$5" -bf 0 -x264-params "scenecut=0:${6:-aud=1}" -f h264 "$media/$1.part$7"
}
enc gop30 1280x720 30 5 30 "" ""
enc longgop 1280x720 30 20 600 "" ""
enc intra 640x480 30 2 1 "" ""
enc hd60 1920x1080 60 2 60 "aud=0:qp=4" ""
i=0
for spec in 1280x720 720x1280 1920x1080 1024x1024 1920x720 1080x1920; do
  enc reschange "$spec" 30 2 30 "" ".$i"; i=$((i + 1))
done
for name in gop30 longgop intra hd60; do mv "$media/$name.part" "$media/$name.h264"; done
cat $(for n in 0 1 2 3 4 5; do echo "$media/reschange.part.$n"; done) > "$media/reschange.h264"
cp "$media/gop30.h264" "$media/av.h264"
ffmpeg -v error -f lavfi -i sine=frequency=440:sample_rate=48000 -t 5 -ac 2 -c:a aac -f adts "$media/av.aac"
cases=(gop30:30 longgop:30 intra:30 hd60:60 reschange:30 av:30)
for item in "${cases[@]}"; do
  name=${item%%:*}
  ffprobe -v error -show_entries packet=size,flags -of csv=p=0 "$media/$name.h264" > "$media/$name.vpk"
  if [[ -f $media/$name.aac ]]; then ffprobe -v error -show_entries packet=size -of csv=p=0 "$media/$name.aac" > "$media/$name.apk"; fi
done
(
 cd "$work"
 python3 tools/dependency_cache.py --offline
 ./build.sh
 cp="build/carlinkpro.jar:$(cut -c67- dependencies.sha256 | paste -sd:)"
 kotlinc -jvm-target 17 -cp "$cp" tests/QA15Video.kt -d qa15.jar
 for item in "${cases[@]}"; do
   timeout 300s kotlin -J-Xmx512m -cp "qa15.jar:$cp" QA15VideoKt "$media" "${item%%:*}" "${item##*:}"
 done
)
total=0
for item in "${cases[@]}"; do
  name=${item%%:*}
  # 1. The elementary stream carried in TS must be byte-identical to the encoder output.
  ffmpeg -v error -xerror -i "$media/$name.ts" -map 0:v:0 -c copy -f h264 "$media/$name.out.h264"
  cmp "$media/$name.h264" "$media/$name.out.h264"
  # 2. Every decoded frame must match, in order, with no drops or duplicates.
  for input in "$name.h264" "$name.ts"; do
    ffmpeg -v error -xerror -i "$media/$input" -map 0:v:0 -fps_mode passthrough -f framemd5 - | grep -v '^#' | awk -F, '{print $NF}' > "$media/$input.md5"
  done
  expected=$(wc -l < "$media/$name.vpk"); decoded=$(wc -l < "$media/$name.h264.md5")
  [[ $expected -gt 0 && $decoded -eq $expected ]] || { echo "$name: $decoded decoded of $expected"; exit 1; }
  cmp "$media/$name.h264.md5" "$media/$name.ts.md5"
  if [[ -f $media/$name.aac ]]; then
    for input in "$name.aac" "$name.ts"; do
      ffmpeg -v error -xerror -i "$media/$input" -map 0:a:0 -f framemd5 - | grep -v '^#' | awk -F, '{print $NF}' > "$media/$input.audio.md5"
    done
    cmp "$media/$name.aac.audio.md5" "$media/$name.ts.audio.md5"
  fi
  sizes=$(ffprobe -v error -select_streams v:0 -show_entries frame=width,height -of csv=p=0 "$media/$name.ts" | awk -F, 'NF>=2{print $1"x"$2}' | sort | uniq -c | awk '{print $2"("$1")"}' | paste -sd' ')
  echo "QA-15 CarLink: $name $decoded/$expected frames decoded identically, bitstream identical$([[ -f $media/$name.aac ]] && echo ", AAC frames identical"); frames per size $sizes"
  total=$((total + decoded))
done
echo "QA-15 CarLink: $total decoded frames across ${#cases[@]} streams matched the encoder output with no drops"
echo "QA-15 LIMITATION: synthetic libx264 High profile streams without B-frames (PES carries PTS only) over in-memory TS/RTP; no network loss, device encoder or receiver decoder"
echo "QA-15 PASS"
./project check
git diff --exit-code HEAD
