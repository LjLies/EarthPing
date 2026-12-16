# Building EarthPing

The build requires JDK 17+ and Android SDK 35.

## The offline map

The alert screen's map is drawn offline from `app/src/main/assets/map/world.pmtiles`, which is
not in git. Get it once before building the app (it downloads about 77 MB and keeps a copy in
`build/map`):

```bash
tools/map/build-map.sh
```

The map is cut from a [Protomaps](https://protomaps.com) build of OpenStreetMap data: the whole
world to zoom 7, without the detailed `landuse` layer. Protomaps deletes most builds after about a
week, so the map in use is published as a data-only release of this repository (`map-YYYYMMDD`,
no APK), and the script downloads it from there and checks its SHA-256.

To cut a new map from a current Protomaps build (needs Go and Python 3; it downloads about
190 MB):

```bash
tools/map/build-map.sh --from-protomaps 20261209
```

Then publish it as a new `map-YYYYMMDD` release and update `MAP_RELEASE` and `MAP_SHA256` in the
script. The style, fonts and icons next to the map are committed; `tools/map/make-style.mjs`
regenerates the style.

## Commands

```bash
./gradlew assembleDebug
```

```bash
./gradlew testDebugUnitTest
```

Render the screens to PNG files (ScreenshotTest):

```bash
./gradlew testDebugUnitTest --tests '*ScreenshotTest*' -Pscreenshots=/tmp/shots
```

The live test performs a real checkin and MCS login:

```bash
EARTHPING_LIVE=1 ./gradlew testDebugUnitTest --tests '*LiveProtocolTest*'
```

Render the store screenshots for `fastlane/metadata/android/en-US/images/phoneScreenshots`
(StoreScreenshots: the real Panama alert from the test data). The maps come out empty, since
MapLibre can't draw in these tests; screenshots with a map are taken on a device:

```bash
./gradlew testDebugUnitTest --tests '*StoreScreenshots*' -Pscreenshots=/tmp/store
```

## Continuous integration and releases

[`.github/workflows/build.yml`](../.github/workflows/build.yml) builds the way F-Droid's build
server does (Google's SDK packages installed with F-Droid's `sdkmanager`, JDK 21), so F-Droid can
reproduce the release APK.

- Every push and pull request is built and tested. The debug APK, and the release APK when the
  signing secrets are available, are kept as workflow artifacts.
- A release is published for a new version in one of two ways:
  - Actions → Build → Run workflow, with "Publish a release" ticked: on `main` or a `release/*`
    branch for a release, on any branch for a pre-release;
  - pushing a tag `v<versionName>`.

  Either way the version needs a changelog in
  `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`, which becomes the release notes.
- A `versionName` with a hyphen (`0.5.0-beta2`) is published as a pre-release, which F-Droid
  clients offer only to people who turned on unstable updates.

### Version codes

The versionCode is worked out from the versionName, so a fix for the current release line can
come out after a beta of the next one, without beta testers being moved back to the older line:

    versionCode = major × 1000000 + minor × 10000 + patch × 100 + n

where `n` is the beta number for `-betaN`, and 99 for a release.

| versionName   | versionCode |
|---------------|-------------|
| `0.4.5`       | 40599       |
| `0.5.0-beta2` | 50002       |
| `0.5.0`       | 50099       |
| `0.5.1`       | 50199       |

A fix to an older version is made on main first, then cherry-picked onto a `release/<major>.<minor>.x`
branch started from that version's tag (`release/0.6.x` from `v0.6.0`), and published from there.

The publish step refuses a versionCode that doesn't match. Versions before 0.4.5 used a plain
counter (up to 16, `0.5.0-beta1`).
- The [LjL-Droid](https://github.com/LjLies/LjL-Droid) F-Droid repository picks up new releases
  within the hour.

## F-Droid notes

- The app has no Google Play Services, Firebase or proprietary libraries.
- `dependenciesInfo` is disabled, so the APK carries no Google-encrypted dependency metadata.
- Store metadata is in `fastlane/metadata/android`.
- Anti-feature: **NonFreeNet**, because the app relies on Google's push service.
