# Contributing

## Where things are

| Path | Contents | Changes |
| --- | --- | --- |
| `android/`, `device/` | Adapted AionLink Open sources | Pinned |
| `engine/`, `sdk/`, `integration/` | Session engine, Android SDK and their tests | Pinned |
| `example/`, `tools/`, `tests/`, `docs/`, `gradle/`, `.github/`, `*.gradle.kts` | Example, tooling, QA suites, documents and packaging | Open |

Pinned files must match the baseline commit in [`tools/targets.sh`](tools/targets.sh) byte for byte, so that a refactoring or a tool cannot change protocol behavior unnoticed.

## Before a pull request

```sh
./gradlew :engine:test :headunit:test apiCheck :example:assembleDebug
./project check && bash tests/guards.sh
```

- Changed the public API on purpose? Run `./gradlew apiDump` and commit the `.api` files.
- Add an entry to the unreleased section of [CHANGELOG.md](CHANGELOG.md).
- State what you tested on and what you did not. Simulated results are not evidence for a vehicle.
- Do not add credentials, PINs, vehicle identifiers or unredacted captures. Tests use disposable identities.

## Changing pinned sources

1. Commit the source change alone, with a test that fails without it. For files under `android/` or `device/`, update `sources.lock`.
2. In a second commit, move `base` in `tools/targets.sh` to the first commit and record the new AAR digest in `tools/artifacts.sha256`. [`docs/RT-01-MEDIA-PATH.md`](docs/RT-01-MEDIA-PATH.md) is an example.
3. Merge with a merge commit. A squash or rebase drops the baseline commit from history and the guard fails.

Never move the baseline or a digest to make an unexplained failure pass.

## Releases

1. In a pull request, set `VERSION_NAME` in `gradle.properties`, date the version's section in the changelog and update the version in the README.
2. After the merge, push the tag `v<VERSION_NAME>`, or run the **Publish** workflow on `main`.

The workflow tests and builds the tagged commit, publishes to GitHub Packages, attests the files' provenance and creates the GitHub release. Merging alone never publishes.
