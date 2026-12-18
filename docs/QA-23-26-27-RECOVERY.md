# QA-23, QA-26, QA-27 — Recovery cycles and leak accounting

Executed ahead of the P03 order at the project owner's request to raise reliability first. Run `bash tests/qa23-recovery.sh` (`QA23_CYCLES` defaults to 1,000).

Each recovery cycle starts `PhoneEngine` with one retry against loopback synthetic peers and rotates three failure stages: CONTROL connection lost after authentication, network loss during authentication, and media loss while PLAYING. The retry must re-acquire a fresh route and grant, authenticate, reach PLAY, deliver a TS datagram over UDP and end CANCELLED on close. After media loss the previous output must be inactive and reject writes. Both routes must be released and both grants zeroed. Every tenth cycle also checks that a denied grant and a rejected peer proof end without any retry.

After 15 warmup cycles the harness records the JVM thread count and `/proc/self/fd` count. After every cycle both must return to that baseline within three seconds. Heap after forced GC is sampled every 50 cycles and must not grow more than 8 MB above the baseline.

Local result (Java 21, Linux container): 1,000/1,000 recovery cycles (334 control loss, 333 auth network loss, 333 media loss) in 324 s; 100/100 denied and 100/100 rejected-proof sessions without retry; threads (6) and descriptors (20) back at baseline after every cycle; heap after GC 3.7 MB baseline, 3.2 MB at all 20 samples (no growth).

Limitations: loopback JVM peers, IP route and UDP media only. USB, BLE and Wi-Fi radios, TCP RTP, Android lifecycle, codec/display objects and process RSS are not covered. QA-24 cancellation races and QA-25 fault injection remain open.
