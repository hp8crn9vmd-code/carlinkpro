# QA-15 — Video integrity candidate

Status: IN_PROGRESS; no new acceptance until the candidate CI completes.
Four synthetic H.264 Annex B workloads: short GOP 45 frames, long GOP 150,
portrait 45, and a 240-frame stream combining all three resolutions at IDR
boundaries. 480 total frame observations. FFprobe supplies the access-unit
sizes and key flags. Feed the existing TsRtpStreamer at 30 fps, then inspect
every RTP packet and independently reconstruct each MPEG-TS video PES.
Require exact access-unit bytes, packet and TS continuity, random-access
flags, decoded frame dimensions/types and all decoded SHA-256 hashes.
The mixed stream uses equal letterbox normalization only for decoded
comparison; the exact PES byte check and original dimensions are independent.
No deliberate frame drops, B-frames, live encoder or physical screen are
claimed. Resolution changes here are bitstream changes at IDR, not evidence
of renegotiated live display dimensions. A decoder error, frame count or
hash mismatch fails the gate. Run full pinned SDK regression and original
file checks before accepting. No runtime files or dependencies changed.
Command: bash tests/qa15-video.sh.
