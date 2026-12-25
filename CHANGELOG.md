# Changelog

Versions follow [Semantic Versioning](https://semver.org). Before 1.0.0 a minor version may change the public API.
A release's notes are its section here.

## [0.1.1] - 2026-12-25

First regular release. The library code is the same as in 0.1.0. Still experimental: tested against software receivers and Android emulators, not on a physical phone, head unit or vehicle.

### Added

- The release now has the SDK AAR (`carlinkpro-sdk`) beside its engine JAR, and the sources of both.
- The release notes say which files to use together.

### Changed

- Versions are published as regular releases instead of pre-releases.

### Fixed

- The README said that no version had been released.

## [0.1.0] - 2026-12-25

First packaged version. Experimental: tested against software receivers and Android emulators only.

### Added

- Gradle build with Maven artifacts `carlinkpro:carlinkpro-engine` (JAR) and `carlinkpro:carlinkpro-sdk` (AAR), both with sources, and JitPack support.
- Recorded public API (`engine/api`, `sdk/api`), compared on every pull request.
- Example app: head-unit search, PIN entry, permissions, consent, foreground service, screen capture and pairing stored in Android Keystore.
- Emulator tests on Android 10, 13 and 15, including the R8-minified app, against a host-side head unit and an independent C receiver.
- Integration guide, security policy, contribution guide and notices.

### Changed

- The README is an introduction. The engine guide and dated evidence moved to `docs/ENGINE.md` unchanged.

### Fixed

- Touch coordinates could land one pixel short, or a point on a bar edge could be misjudged ([RT-02](docs/RT-02-TOUCH-GEOMETRY.md)).
- Screen capture sent no video on the Android 10 emulator, whose encoder refuses a profile without a level. The level is now requested, with a fallback to the encoder's defaults ([RT-03](docs/RT-03-ENCODER-LEVEL.md)).
- A rate-limited Maven Central (HTTP 429) no longer fails CI: locked dependencies come from Google's mirror first. Their digests are verified as before.
