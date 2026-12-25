# QA-18 — Audio integrity

Run `bash tests/qa18-audio.sh` (needs FFmpeg).

**LPCM (exact).** Five 3-second 48 kHz stereo PCM16 signals (silence, full-scale square at +32767/−32768, 440/1000 Hz sines, seeded white noise, single-sample impulses) are written to `onPcm16Le` in random sizes of 4–8,000 bytes. An independent TS demuxer in the test checks continuity counters, PES lengths, the WFD LPCM header (`a0 06 00 11`) and PTS, then byte-swaps the big-endian payload. Every sample must equal the input, and each 10 ms packet must sit on the 10 ms PTS grid (±1 tick of 90 kHz). By design audio written before the first video frame is dropped and an incomplete 10 ms tail waits for more samples; the test checks both.

**AAC.** Five 4-second 48 kHz stereo AAC-LC ADTS streams from FFmpeg (silence, sine, near-clipping dual tone, noise, sweep; 96–320 kbit/s) go through `onAudioFrame`. The ADTS bytes extracted from the TS must equal the source byte for byte, and FFmpeg's decoded frames from the TS must equal the decoded source frames (per-frame MD5), as the roadmap requires comparing decoded transmitted AAC against decoded source AAC.

Local result: 1,500/1,500 LPCM packets and 1,440,000/1,440,000 samples identical; 945/945 AAC frames byte-identical and decoded identically.

Limitations: 48 kHz stereo only, which are the negotiated WFD modes (`WfdFormats.AAC_48K_STEREO`, `LPCM_48K_STEREO`). Android MediaCodec AAC encoding, AudioRecord playback capture and receiver playback are not covered.
