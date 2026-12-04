# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

Simple compass app for Android (Kotlin + Jetpack Compose), published on F-Droid and Google Play.
Package: `com.bobek.compass`.

## Build & Test Commands

```bash
# Unit tests
./gradlew test

# Instrumented tests (requires connected device/emulator)
./gradlew connectedAndroidTest

# Check formatting (spotlessCheck), then run all tests, auto-creating/booting/shutting down a Test_Phone AVD for the
# instrumented ones
bundle exec fastlane android test

# Build debug APK
./gradlew assembleDebug

# Build release APK (requires signing env vars)
bundle exec fastlane android apk

# Deploy to Google Play (requires signing env vars + JSON key)
bundle exec fastlane android deploy

# Run lint
./gradlew lint

# Check / apply formatting via Spotless (configured in the root build.gradle.kts):
# ktfmt (kotlinlang style, 120 columns) + GPL license header (spotless/license-header.txt) for .kt/.kts,
# flexmark for Markdown (except the generated fastlane/README.md),
# trailing whitespace / final newline / no tabs for XML, TOML, properties, fastlane files.
# spotlessCheck also runs as part of ./gradlew check and in the .githooks/pre-commit hook.
./gradlew spotlessCheck
./gradlew spotlessApply

# Enable the versioned git hooks (once per clone); pre-commit aborts on formatting violations
git config core.hooksPath .githooks

# Screenshots via Fastlane; each lane grabs a light rose (1.png), dark rose (2.png), and light sighting (3.png) shot
bundle exec fastlane android grab_screens               # creates Screenshots_* AVDs if missing, boots each in turn
bundle exec fastlane android setup_screenshot_emulators # just create any missing Screenshots_* AVDs, without grabbing screenshots
bundle exec fastlane android grab_screen_phone          # requires a connected/already-running device
bundle exec fastlane android grab_screen_seven_inch
bundle exec fastlane android grab_screen_ten_inch

# Regenerate fastlane/metadata/android/*/images/featureGraphic.png from the app icon,
# app/src/main/res/values/colors.xml theme colors, and each locale's translated app name.
# Requires python3-pillow (built with libraqm). Needed fonts are downloaded automatically
# on first run into fastlane/.fonts-cache/ (git-ignored), so a network connection is
# needed the first time only.
bundle exec fastlane android generate_feature_graphics
```

Fastlane release builds require env vars: `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
Google Play deployment additionally requires `ANDROID_JSON_KEY_FILE`.

## Architecture

The app follows MVVM in a single-Activity Compose setup:

- **`CompassApplication`** — Hilt entry point
- **`MainActivity`** — Single Compose activity; hosts `AppViewModel` and `CompassViewModel`; registers sensor and
  location listeners; handles `ACCESS_LOCATION` permission workflow. Per rotation-vector event it only remaps the
  raw matrix to the current display rotation (`MathUtils.remappedRotationMatrix`) and forwards it; no azimuth math
  or regime logic lives here
- **`AppViewModel`** — Night mode preference via `StateFlow`; reads from `SettingsRepository`
- **`CompassViewModel`** — Combines device rotation, the true-north setting, and location into a `CompassReading`
  via `CompassReadingCalculator.next` (see [Compass Regimes](#compass-regimes-rose--sighting--hint)); exposes that
  plus sensor/settings state via `StateFlow`, loaded from `SettingsRepository` on init. Also derives the measured
  and expected magnetic field strength (see [Magnetic Field Strength](#magnetic-field-strength))
- **`ICompassViewModel`** / **`ComposeCompassViewModel`** — Interface + preview implementation used by all Compose
  screens

### Key Packages

What belongs where, rather than an inventory; a class is named only when it carries a rule worth knowing.

- **`data/`**: immutable models and enums shared across layers, e.g. `CompassReading`, `Azimuth`, `SensorAccuracy`.
- **`settings/`**: the `SettingsRepository` interface and its Jetpack DataStore implementation
  (`DataStoreSettingsRepository`, bound in `SettingsModule`); keys live in `PreferenceConstants`. A new setting also
  needs loading and debounced persisting in `CompassViewModel`, a row in `SettingsScreen`, and the two test fakes
  (`CompassViewModelTest`, `AppViewModelTest`).
- **`licenses/`**: `LicenseRepository` reads the app and third-party license texts from `res/raw`.
- **`ui/`**: Compose code, one subpackage per screen (`compass/`, `settings/`, `licenses/`) plus `theme/`.
  `MainContent` hosts navigation; `TestConstants` holds the test tags. Material 3 Expressive conventions: list
  screens (Settings, third-party licenses) use a collapsing flexible top app bar with plain `ListItem`s, not
  `SegmentedListItem` (grouped cards were tried and rejected as not looking like the usual Android settings);
  `NavigateBackButton` lives in `AppBars.kt`; buttons pass `shapes = …Defaults.shapes()` so they morph on press.
  `MainContent`'s navigation transitions (quarter-width slide plus fade) take their specs from
  `MaterialTheme.motionScheme`, read inside `AppTheme` before the `NavHost` since the transition lambdas aren't
  composable. The XML themes in `res/values*/themes.xml` inherit from `Theme.Material3Expressive.*`, which styles
  View-based UI such as `MainActivity`'s `MaterialAlertDialogBuilder` dialogs. Single-choice options use
  `ListItem(selected, onClick)` with a leading `RadioButton(onClick = null)` inside a `selectableGroup()`, not
  hand-rolled `selectable` rows. `*Emphasized` type styles mark focal text only: Settings section headers, the
  selected choice-dialog option, the sensor status dialog's accuracy label, and the `HINT` "hold level" message.
  The compass rose and strip are custom-drawn instruments and intentionally not restyled (their readouts keep the
  plain type scale).
- **`util/`**: sensor math. Logic without Android dependencies (`CompassReadingCalculator`,
  `MagneticFieldStrengthFilter`, `LocationProviderSelector`) is kept apart from code that needs Android APIs
  (`MathUtils`: `SensorManager` remap, `GeomagneticField`), so the former stays unit-testable on the JVM.

### Data Flow

Rotation-vector sensor events → `MainActivity` remaps them to a device-to-world matrix → `CompassViewModel` combines
that with the true-north setting and location, and runs `CompassReadingCalculator.next` through a `scan` (so regime
hysteresis can see the previous reading) → `CompassReading` `StateFlow` → Compose UI.

Magnetic-field sensor events → `MainActivity` forwards a copy of the raw calibrated vector → `CompassViewModel` runs
`MagneticFieldStrengthFilter.next` through a separate `scan` → field-strength `StateFlow`. This is deliberately kept
out of `CompassReading`, since folding a second sensor in would rerun regime selection on every magnetometer event.

Settings changes are debounced 1 second before being written to DataStore.

### Location Handling

True north is toggled from an Expressive `ToggleButton` (`TrueNorthToggleButton`) in the compass screen's
bottom-start corner as well as from Settings; both drive the same `trueNorthFlow`. Its checked state reflects the
setting, not whether a location fix is in effect yet; `LocationSection` explains that. Tests assert it with
`assertIsOn`/`assertIsOff` (toggleable semantics), not `assertIsSelected`. Instrumented tests
(`OPTION_INSTRUMENTED_TEST`) skip the real location request, as they do sensor registration.

Location only feeds `GeomagneticField` (declination, expected field strength), so coarse location is plenty. Google
Play's minimum scope location policy (effective January 27, 2027, for apps targeting API 37+) requires a Play Console
declaration for `ACCESS_FINE_LOCATION`, hence:

- **Permissions:** `ACCESS_COARSE_LOCATION` on every version; `ACCESS_FINE_LOCATION` only with `maxSdkVersion="30"`,
  because before Android 12 GPS needs fine permission, which de-Googled devices without a network provider depend on.
  The request asks for coarse only from Android 12 on. One manifest for Play and F-Droid; store flavors were rejected.
- **Providers:** `LocationProviderSelector.select` picks every enabled provider the permissions allow, and
  `MainActivity` listens to all of them at once via `requestLocationUpdates` (not `getCurrentLocation`); the first fix
  wins and the listener is removed from all. GPS is included with coarse only from Android 12 on: without Google Play
  services the AOSP fused provider never powers up GPS (it didn't even with fine), so fused alone gets no fix on a
  device without a network provider. Verified on emulators without Play services; the passive provider is never used.
- **Cached fix:** before the fresh fix, the newest `getLastKnownLocation` of the selected providers is applied
  immediately, of any age (declination barely changes over hundreds of km or months), and silently replaced by the
  fresh fix. Nothing is persisted by the app itself.
- **Not used:** the Android 17 location button, since it only grants precise location for one session and would need
  a tap each time.

The `repeatOnLifecycle(RESUMED)` block re-triggers location handling on every resume and whenever `trueNorth` changes,
but the permission (`registerForActivityResult`) is only requested when
`CompassViewModel.consumeLocationPermissionRequest` allows it: once per app start and once each time the user switches
true north on. Otherwise a missing permission just shows "permission denied". Requesting on every resume looped
endlessly after a denial, since even an automatically denied request briefly pauses the activity.

## Magnetic Field Strength

Requested in GitHub issue #129. The calibrated `TYPE_MAGNETIC_FIELD` stream (already registered for accuracy) is
reduced to its magnitude in µT and smoothed with an exponential low-pass (`SMOOTHING_FACTOR` 0.25, settling in ~1 s
at `SENSOR_DELAY_NORMAL`); the first sample passes through unfiltered. The uncalibrated stream is not used, since its
hard-iron offset would make the number device-specific and meaningless.

- **Sensor status dialog** always shows "Magnetic field: X µT" (`—` before the first event), plus "Expected here:
  Y µT" from `MathUtils.getExpectedMagneticFieldStrength` (`GeomagneticField.fieldStrength`, nT → µT) whenever a
  location is known, regardless of the true-north setting.
- **Compass screen readout** (`MagneticFieldStrengthReadout`): icon + whole-µT value in a top-end `CornerInfo`,
  only when the `show_magnetic_field_strength` setting is on (off by default, Settings → Compass only, no on-screen
  toggle). Hidden while no reading exists; shown in every regime including `HINT`, undimmed.
- Whole µT everywhere (phone magnetometers aren't better than ~±1 µT), via the translatable
  `magnetic_field_strength_value` format string.
- **Deliberately not done:** an interference warning/threshold (offsets vary too much between devices), greying out
  on low accuracy (the accuracy icon already covers it), and a store screenshot (off by default).
- `GeomagneticField` is stubbed in local unit tests (`isReturnDefaultValues`), so the expected value is verified in
  the instrumented `MathUtilsInstrumentedTest` instead.

## Compass Regimes (rose / sighting / hint)

The compass has three visualizations, chosen purely from **tilt**: the angle of the screen normal away from
straight up (0° = flat, screen up; 90° = upright/edge-on; 180° = flat, screen down). Selection and its hysteresis
live entirely in `CompassReadingCalculator.nextRegime`, keyed only on the current tilt and the previous regime
(no time debounce, no broader state machine), so a fast face-down flip jumps `ROSE` → `HINT` directly, skipping
`SIGHTING`.

|   Regime   | Screen orientation |                             Shows                              |          Enter threshold           |                Exit threshold                 |
|------------|--------------------|----------------------------------------------------------------|------------------------------------|-----------------------------------------------|
| `ROSE`     | roughly horizontal | The rotating compass rose, top-edge bearing                    | (initial regime)                   | tilt > 70° → `SIGHTING`                       |
| `SIGHTING` | roughly vertical   | Linear sighting strip, bearing of the phone's back (device −Z) | tilt > 70° from `ROSE`             | tilt < 52° → `ROSE`; tilt > 130° → `HINT`     |
| `HINT`     | roughly face-down  | Frozen, dimmed rose + "hold your phone level" message          | tilt > 130° from `SIGHTING`/`ROSE` | tilt < 110° → `SIGHTING`; tilt < 52° → `ROSE` |

Rationale: rendering the rose as an in-plane rotation implicitly assumes "screen faces up". Drawing it face-down
would need a mirrored rose, so `HINT` is the deliberate alternative rather than a sensor limitation. This also
fixed a pre-existing bug where the rose visibly swapped east/west when carried through face-down, since the phone
now passes `ROSE` → `SIGHTING` → `HINT` instead of the rose spinning 180° in-plane.

`CompassReading` fields:

|       Field       |                                  Meaning                                  |
|-------------------|---------------------------------------------------------------------------|
| `azimuth`         | `ROSE` bearing: phone's top edge, declination applied                     |
| `sightingBearing` | `SIGHTING` bearing: phone's back (device −Z), declination applied         |
| `tilt`            | 0–180°, drives regime selection                                           |
| `roll`            | rotation about the screen normal; computed but not yet surfaced in the UI |
| `regime`          | `ROSE` / `SIGHTING` / `HINT`, post-hysteresis                             |
| `reliable`        | gates haptic feedback only, see below                                     |

Both bearings are always populated regardless of the active regime, since `CompassDisplay`'s crossfade needs both
ready at every transition.

Other current design decisions:

- **`reliable` only gates haptics.** It's `false` whenever the active regime's reference axis is within ~17.5° of
  vertical, or unconditionally in `HINT`. It has no visual effect; `HINT` is the only visibly "degraded" state.
- **Haptics are hoisted and regime-agnostic.** `CompassHapticFeedback` (in `CompassHaptics.kt`) just ticks every 2°
  as a given `Azimuth` sweeps past a mark while `enabled`; `CompassDisplay` feeds it whichever bearing (`azimuth` or
  `sightingBearing`) matches the current regime, gated on `reliable` and briefly suppressed (~250 ms, tracked via
  `regimeSettling`) right after any regime change, since the active bearing basis jumps (top edge vs. back of phone).
- **`CompassDisplay` crossfades the three widgets** (250 ms `Crossfade`) and freezes the rose's last azimuth
  (`frozenRoseAzimuth`) for the `HINT` visual so it doesn't visibly keep spinning while hidden.
- **Sighting mode can be turned off in Settings** (`sighting_mode`, enabled by default). When off,
  `CompassReadingCalculator.nextRegime` makes `SIGHTING` unreachable: `ROSE` extends up to the 130° `HINT`
  threshold, and `HINT` exits straight back to `ROSE` below 52°. `HINT` itself is unaffected, since it fixes the
  face-down rendering problem rather than expressing a sighting preference.
- **`CompassScreen` uses one layout for every orientation and regime.** The compass display fills the whole content
  area and stays centered; `TrueNorthToggleButton` and `LocationSection` float over its bottom-start/bottom-end corners
  and the optional field-strength readout over its top-end corner (`CornerInfo`). Neither the display's size nor the
  texts' positions change across regimes or on rotation; only the widget inside the display crossfades.
- **The sighting strip forces LTR** regardless of app locale, since it's a physical instrument and degrees must
  always increase clockwise.
- **Screen orientation is not special-cased for `SIGHTING`.** `MainContent` sets `requestedOrientation` purely from
  the `screenOrientationLocked` setting, the same as every other regime. An earlier attempt froze orientation while
  `SIGHTING` was active (Android's orientation detector is unstable near-vertical), but `SCREEN_ORIENTATION_LOCKED`
  locks once and stops re-evaluating, so it also blocked deliberate rotations, not just detector jitter. Reverted.
- **Test tags:** `TestConstants.COMPASS_ROSE`, `COMPASS_STRIP`, `TRUE_NORTH_TOGGLE_BUTTON`,
  `MAGNETIC_FIELD_STRENGTH`. `HINT` has no tag; assert it via its visible text (`R.string.compass_hold_level`).
- **Non-goals:** a full 3D tilted rose, camera-passthrough sighting, a user-facing inclinometer/pitch readout, and
  mirroring the rose for face-down (that's what `HINT` replaces) were all considered and rejected. A roll indicator
  is deferred; `CompassReading.roll` is computed but currently unused in the UI.

## Tech Stack

- **UI:** Jetpack Compose + Material 3 Expressive (`MaterialExpressiveTheme`, `MotionScheme.expressive()`),
  Navigation Compose
- **DI:** Hilt + KSP
- **Persistence:** DataStore Preferences
- **Sensors:** Android `SensorManager` (rotation vector + magnetic field)
- **Build:** AGP 9.x, Kotlin 2.3.x, Java 11 toolchain
- **Testing:** JUnit4, Compose UI Test, kotlinx-coroutines-test, Fastlane Screengrab

## Branch Notes

`master` is the main branch used for releases and PRs.
