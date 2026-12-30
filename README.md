<div align="center">

# JavsiosApp

**This is a changed version of [Nuvio + IPTV for iOS](https://github.com/CoreyHayward/NuvioPlusIPTV-IOS), made from its commit [`7f89ae8`](https://github.com/CoreyHayward/NuvioPlusIPTV-IOS/commit/7f89ae8) (release build 244). It is a personal build, not made or supported by the original's authors. The original is a Kotlin Multiplatform fork of [Nuvio Mobile](https://github.com/NuvioMedia/NuvioMobile).**

[![License](https://img.shields.io/badge/license-GPL--3.0-blue?style=for-the-badge)](LICENSE)
[Features](#features) · [First run](#first-run) · [Install](#install) · [Build](#build-from-source) · [Privacy and security](#privacy-and-security)

</div>

---

## What was changed (December 2026)

- Its own name, identifiers and link scheme (`javsiosapp://`), so it installs beside the original.
- Setup Sync and the in-app updater are switched off and hidden. There is no account backend: use the app signed out.
- A row of sport posters on the Sports page.
- League tables work out recent form from whole months of results, because the feed refuses a range of days.
- The release, store and update workflows were removed. One manual workflow builds the unsigned IPA.

## iOS support

- iPhone and iPad, running iOS 16.1 or later.
- The full IPA build includes Nuvio plugins and peer-to-peer playback.
- The app does not include channels, playlists, or media. Add sources that you own or are authorized to use.

## Features

- **Nuvio library:** add-ons, Library, Continue Watching, Trakt, Simkl, MDBList, subtitles, and video playback.
- **Live TV:** M3U, Xtream, and Stalker/Ministra sources; XMLTV guides; catch-up; Multiview; channel groups, favorites, search, and backup channels.
- **On Demand:** provider movies and series, search, categories, and downloads for offline viewing.
- **Sports:** scores, schedules, team and league follows, channel matching, game details, and reminders.
- **Calendar:** followed show releases and sports events, with reminders.
- **Recordings:** schedule recordings to app storage and browse and play recordings already on SMB shares.

## Current iOS limitations

- **VPN:** No in-app VPN profile import or routing for playback, playlist, or guide traffic.
- **Sports alerts:** Live score updates run while the app is active. They do not continue as background push notifications while iOS suspends the app. Scheduled game reminders use local notifications and can still fire.
- **Background tasks:** iOS may suspend downloads after the app enters the background. Scheduled recordings cannot start while the app is suspended; a recording already in progress may continue for a limited time.
- **Channel tools:** No per-channel audio delay or automatic sports channel availability checks.
- **Recordings:** Recordings cannot be saved to document-provider folders or uploaded to SMB shares. SMB recordings can be browsed and played, but cannot be saved offline from SMB. Commercial detection and HEVC recording conversion or optimization are unavailable.
- **Network recovery:** iOS can reconnect to a stream that ends or freezes, but it does not automatically retry when network connectivity returns while the app remains open.

## First run

1. In **Settings → Live TV**, add an M3U playlist or Xtream login. Stalker/Ministra portals are also supported.
2. Add an XMLTV guide or guide file if your source does not provide one.
3. Open **Live TV**, **Sports**, or **On Demand**. In Sports, follow the teams and leagues you want to see; use Calendar to follow shows and review upcoming events.

## Install

The **Build Unsigned iOS IPA** workflow produces an unsigned arm64 IPA. Before installing it on a device, sign it with an Apple signing identity and provisioning profile compatible with the app and device. This repository does not provide signing credentials.

It is started by hand, uploads the IPA as an Actions artifact kept for one day, creates no GitHub Release and needs no repository secrets. Increase `CURRENT_PROJECT_VERSION` for each distinct IPA.

See [iOS build and sideload instructions](docs/ios-unsigned-ipa.md) for local build requirements, configuration, packaging, and signing details.

## Build from source

Local iOS builds require macOS with Xcode, Java 17, and the build dependencies described in the [iOS build guide](docs/ios-unsigned-ipa.md). That guide includes the dependency preparation script, the `xcodebuild` command, required local configuration, and IPA packaging steps.

See [the workflow](.github/workflows/ios-build-ipa.yml) for the settings it builds with.

## Privacy and security

This build has no account backend and Setup Sync is off, so it sends no settings to one. The app still contacts the sources and services it shows data from. The [proposed iOS privacy supplement](docs/ios-privacy-policy-proposed-update.md) is the original's unpublished draft. The published Nuvio privacy policy does not state that it covers this app.

No separate security-reporting contact or process has been published. Do not post credentials or sensitive security reports in public issues or community channels.

## Credits and legal

This changed version builds on [Nuvio + IPTV for iOS](https://github.com/CoreyHayward/NuvioPlusIPTV-IOS), which builds on [Nuvio Mobile](https://github.com/NuvioMedia/NuvioMobile). It is licensed under the GNU General Public License v3.0. See [LICENSE](LICENSE), [third-party notices](THIRD_PARTY_NOTICES.md), the [iOS dependency inventory](docs/ios-dependency-inventory-2026-12-02.md), and the [CycloneDX SBOM](docs/ios-dependency-sbom.cdx.json) for licensing and dependency records.

This app is a client-side player. It does not provide channels, playlists, or media. Downloads and recordings are saved when you choose to use those features. Use only sources you own or are authorized to access.
