# CarLinkPro test map

| Group | Original inputs and checks |
| --- | --- |
| Unit | Original JVM suite through [build.sh](../build.sh); full verification also runs [Android adapter tests](../android-test.sh). |
| Integration | [Packaged SDK tests](../sdk/test), D8, Android simulation, independent C receiver, loopback USB mux, debugging tunnels, native IP, recovery, media and touch. |
| Extended | [Independent receiver pairing/resumption](../interop.sh) and [FFmpeg decoded media comparison](../decode.sh). |
| Layout | Run `bash tests/guards.sh` to check refusals in a disposable Git index. |

## Prerequisites

In addition to the common toolchain, use GCC, OpenSSL, keytool and access to the receiver repository pinned by the original scripts. All credentials for tests must be disposable test identities. No OEM credentials are supplied.

## Artifacts

The wrapper independently builds the pinned original tree and compares the engine JAR, device JAR and SDK AAR digests with the candidate build. The published reference SDK AAR digest is also checked. The staged AAR contains the existing engine and device classes. Follow the original SDK guide for Kotlin and coroutines runtime dependencies. Staging includes the upstream and adapted-source locks and dependency checksums. No keys or test fixtures are staged.

See [the SDK verification record](../sdk/VERIFICATION.md). Software emulators and synthetic challenges do not validate physical links, OEM credentials or vehicle interoperability.
