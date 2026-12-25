# iPhone player test

A one-screen iPhone app that tests whether AetherEngine plays a film and a live stream.
It holds no addresses, accounts or channels.

- `Vendor/AetherEngine` and `Vendor/FFmpegBuild` come from the NuvioTVOS source tree (GPL-3), commit `aa03df03`.
  `Vendor/AetherEngine/Package.swift` is trimmed to the engine library. Upstream engine:
  https://github.com/superuser404notfound/AetherEngine
- The app is GPL-3 (`LICENSE`). AetherEngine is LGPL-3 with an app store exception, and FFmpegBuild carries
  its own licence files; see each folder.

Build: run the `build-ipa` workflow.
