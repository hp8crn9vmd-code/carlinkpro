# QA-15 — Video integrity

Run `bash tests/qa15-video.sh` (needs FFmpeg with libx264). Six synthetic streams are encoded by libx264 without B-frames and packetized through `TsRtpStreamer` exactly as `PhoneEngine` does: 30 fps 720p with 1 s GOP; 20 s single-IDR long GOP (600 frames); all-intra; 1080p60 with very large IDR frames (up to about 200 KB, many TS packets per PES); a stream that changes resolution at each IDR across 1280x720, 720x1280, 1920x1080, 1024x1024, 1920x720 and 1080x1920 with new SPS/PPS; and the 720p stream interleaved with AAC-LC ADTS.

For each stream the harness checks RTP version, payload type 33, sequence continuity, TS sync bytes and datagram size; that every access unit and AAC frame was accepted; that the H.264 elementary stream extracted from the TS is byte-identical to the encoder output; and that FFmpeg decodes the same number of frames with identical per-frame MD5 in order (no drops, duplicates or reordering). AAC decoded frames must also match.

Local result: 1,440/1,440 decoded frames identical across six streams, every bitstream byte-identical, AAC frames identical, all six resolutions decoded at their own size.

Finding: the PES header carries PTS only, without DTS. Streams with B-frames are outside the supported input; the SDK's MediaCodec configuration (baseline/constrained profiles) and the existing README input contract avoid them. Intentional frame drops do not occur in this path: every call becomes one PES.

Limitations: in-memory TS/RTP only, no network loss, device encoder or vehicle decoder.
