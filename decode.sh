#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
dir=$(mktemp -d)
trap 'rm -rf -- "$dir"' EXIT
ffmpeg -v error -f lavfi -i testsrc2=size=1280x720:rate=30 -t 2 -c:v libx264 -preset ultrafast \
    -g 30 -bf 0 -x264-params scenecut=0:aud=1 -f h264 "$dir/video"
ffmpeg -v error -f lavfi -i sine=frequency=440:sample_rate=48000 -t 2 -ac 2 -c:a aac -f adts "$dir/audio"
for track in video audio; do
    ffprobe -v error -show_entries packet=size -of csv=p=0 "$dir/$track" > "$dir/$track.sizes"
done
kotlinc -cp build/carlinkpro.jar integration/Decode.kt -d build/decode.jar
kotlin -cp build/carlinkpro.jar:build/decode.jar DecodeKt "$dir"
for track in video audio; do
    for input in "$track" out.ts; do
        ffmpeg -v error -xerror -i "$dir/$input" -map "0:${track:0:1}:0" -fps_mode passthrough \
            -f hash -hash sha256 - > "$dir/$input.hash"
    done
    grep -q '^SHA256=' "$dir/$track.hash"
    cmp "$dir/$track.hash" "$dir/out.ts.hash"
    echo "Decoded $track matches"
done
