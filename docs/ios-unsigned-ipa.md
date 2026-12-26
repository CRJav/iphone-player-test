# iOS unsigned IPA

This repository can build the Kotlin Multiplatform iOS app as an unsigned arm64 IPA. **Build Unsigned iOS IPA** is the only workflow, started by hand; it uploads the IPA as an Actions artifact kept for one day and does not create a tag, GitHub Release, or source push. It does not sign the app.

## Build locally

Use macOS with Xcode, Java 17, and an Android SDK available to Gradle. From the repository root:

```sh
export NUVIO_IOS_DISTRIBUTION=full
./scripts/prepare-ios-dependencies.sh
xcodebuild -project iosApp/iosApp.xcodeproj \
  -scheme iosApp \
  -configuration Release \
  -destination 'generic/platform=iOS' \
  -derivedDataPath "$PWD/build/ios-derived-data" \
  CODE_SIGNING_ALLOWED=NO build
```

The dependency script downloads the pinned Nuvio Engine Apple framework and checks its SHA-256 before use. The build reads `NUVIO_SUPABASE_URL`, `NUVIO_SUPABASE_ANON_KEY` and `LIVETV_APP_KEY` from ignored `local.properties` or the build environment. JavsiosApp has no backend: the workflow uses a reserved `.invalid` address, leaves `LIVETV_APP_KEY` empty and needs no repository secrets.

To package the built app:

```sh
app="$PWD/build/ios-derived-data/Build/Products/Release-iphoneos/Nuvio.app"
out="$PWD/dist/ios"
mkdir -p "$out/Payload"
ditto "$app" "$out/Payload/Nuvio.app"
(cd "$out" && ditto -c -k --sequesterRsrc --keepParent Payload Nuvio-full-unsigned-arm64.ipa)
shasum -a 256 "$out/Nuvio-full-unsigned-arm64.ipa" > "$out/SHA256SUMS"
```

## Sideloading

The IPA is unsigned, as intended for the manual artifact. Before installing it, sign it with an Apple signing identity and a provisioning profile that covers the device, using a signing method you trust. This repository and its workflow do not provide a signing identity, profile, or signing secret. Follow the chosen signing tool's current instructions.

## Versioning and app identity

The iOS build uses app bundle ID `com.javsiosapp.app`, widget bundle ID `com.javsiosapp.app.DownloadsWidgetExtension`, and the app-specific `javsiosapp://` scheme.

It uses its own IDs and scheme so it can be installed beside the original app and other Nuvio apps. `nuvio://`, `nuvioiptv://` and `stremio://` links tapped outside the app open those apps, not this one; add-on addresses can be pasted in the app instead.

## Historical local verification (the original app)

The following build, test, and simulator observations are from earlier work and were not repeated while preparing the dependency and release-readiness files in this task.

The focused iOS XCTest run passed `ProfileRootNavigationTests` (2 tests, 0 failures). The focused Gradle iOS simulator run passed `AppUrlBridgeTest`, `InfusePlaybackTest`, and `SimklAuthV2Test` (11 tests each, 33 total, 0 failures, errors, or skips).

The debug simulator app was installed and launched on the built-in iPhone 18 Pro simulator. I chose “Continue Without Account” and created a local-only profile named “Local Test” without entering credentials. The app process stopped after tapping “Create Profile.” One relaunch through the same T3 device session did not leave the app running, so the main tabs and Profile-to-Settings route could not be checked visually. No provider or stream was opened. The available T3 app log was inactive and empty; the launch console had no app exception or termination reason, so the cause remains unknown.

## Historical local build artifact (the original app)

On 2 December 2026, the full Release archive completed with `CODE_SIGNING_ALLOWED=NO` and the `full` iOS distribution setting. The app and widget are arm64 and unsigned. The app uses `com.nuvio.iptv.app`, the widget uses `com.nuvio.iptv.app.DownloadsWidgetExtension`, and iOS declares `nuvioiptv://`. The source version is `1.1.0-beta.3`, build `161`; update the marketing version to three numeric parts before a public release.

The local artifact path and hash are omitted because they identify a machine-local build. The IPA zip passed its integrity check and contains the app and widget. The generated Supabase URL and anon key match the approved native app source; the generated Live TV app key matches the approved local build source. All three values appear in the app executable. Checks printed only pass/fail results, never the values.

The focused checks passed: 7 iOS XCTest cases across `NativeRootTabTests` and `ProfileRootNavigationTests`, 33 Gradle iOS simulator tests, and 33 Android host tests across `AppUrlBridgeTest`, `InfusePlaybackTest`, and `SimklAuthV2Test`. Profile selection clears the Settings path to the root; nested Settings pages still pop back to that root, and the top-level tab list has Sports and Profile without More.

The T3 visual check did not reach the main tabs. After choosing “Continue Without Account,” I made a local profile and the app process stopped after “Create Profile.” One relaunch through the same T3 session still returned “app is not running.” The app log was inactive and empty, and the launch console had no app exception or termination reason. The cause remains unknown; no provider or stream was opened and no credentials were entered.
