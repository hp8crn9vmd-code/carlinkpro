#!/usr/bin/env bash
# QA-18: exact LPCM sample comparison and decoded AAC comparison through the TS/RTP media path.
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
aac() { ffmpeg -v error -f lavfi -i "$2" -t 4 -ar 48000 -ac 2 -c:a aac -b:a "$3" -f adts "$media/$1.aac"
        ffprobe -v error -show_entries packet=size -of csv=p=0 "$media/$1.aac" > "$media/$1.apk"; }
aac silence "anullsrc=r=48000:cl=stereo" 128k
aac sine "sine=frequency=440:sample_rate=48000" 128k
aac loud "aevalsrc=0.99*sin(2*PI*220*t)|0.99*sin(2*PI*330*t):s=48000" 256k
aac noise "anoisesrc=r=48000:a=0.9:seed=18" 320k
aac sweep "aevalsrc=0.8*sin(2*PI*(100+4000*t)*t):s=48000" 96k
names=(silence sine loud noise sweep)
(
 cd "$work"
 python3 tools/dependency_cache.py --offline
 ./build.sh
 cp="build/carlinkpro.jar:$(cut -c67- dependencies.sha256 | paste -sd:)"
 kotlinc -jvm-target 17 -cp "$cp" tests/QA18Audio.kt -d qa18.jar
 timeout 300s kotlin -J-Xmx256m -cp "qa18.jar:$cp" QA18AudioKt
 timeout 300s kotlin -J-Xmx256m -cp "qa18.jar:$cp" QA18AudioKt "$media" "${names[@]}"
)
frames=0
for name in "${names[@]}"; do
  # The TS carries a placeholder video unit for PSI timing; probing it logs harmless H.264 errors, so only fatal ones show.
  ffmpeg -v fatal -xerror -i "$media/$name.ts" -map 0:a:0 -c copy -f adts "$media/$name.out.aac"
  cmp "$media/$name.aac" "$media/$name.out.aac"
  for input in "$name.aac" "$name.ts"; do
    ffmpeg -v fatal -xerror -i "$media/$input" -map 0:a:0 -f framemd5 - | grep -v '^#' | awk -F, '{print $NF}' > "$media/$input.md5"
  done
  expected=$(wc -l < "$media/$name.apk"); decoded=$(wc -l < "$media/$name.aac.md5")
  [[ $decoded -eq $expected ]] || { echo "$name: $decoded decoded of $expected"; exit 1; }
  cmp "$media/$name.aac.md5" "$media/$name.ts.md5"
  echo "QA-18 CarLink: AAC $name $decoded/$expected frames: ADTS bytes identical, decoded output identical to the decoded source"
  frames=$((frames + decoded))
done
echo "QA-18 CarLink: AAC $frames decoded frames across ${#names[@]} signals (silence, sine, near-clipping, noise, sweep; 96-320 kbit/s) identical"
echo "QA-18 LIMITATION: 48 kHz stereo only (the negotiated WFD modes); MediaCodec encoding, AudioRecord capture and receiver playback not covered"
echo "QA-18 PASS"
./project check
git diff --exit-code HEAD
