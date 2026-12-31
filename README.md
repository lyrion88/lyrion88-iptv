<img src="assets/icon.svg" width="64" height="64" alt="">

# Lyrion88 IPTV

**English** · [Deutsch](README.de.md)

An IPTV player with a programme guide for Fire TV sticks (Fire OS, Android), built for the remote control. It plays your own
Xtream Codes account. The interface is in German.

**The app contains no channels, films or accounts and does not provide any.** You need your own account with a provider that
is entitled to offer the content.

![Channel list](docs/bilder/live.png)

## Features
- Live TV, films and series in your provider's categories, search, favourites and the last 10 watched
- Programme guide (EPG) as a time grid, with manual channel mapping if needed
- Resume where you left off, seasons and episodes, next episode, rewind and fast-forward at four speeds
- Two channels at once, side by side or picture in picture
- Audio tracks, subtitles, aspect ratio, passthrough to a soundbar, built-in decoders for MP2, DTS and TrueHD
- Profiles with their own history
- Handles 10,000 channels and 50,000 titles

![Programme guide](docs/bilder/epg.png)

The screenshots show made-up channels from the included test server.

## Devices
Fire TV sticks with Fire OS 6 or later. Developed and tested on the Fire TV Stick 4K Max. Sticks with Vega OS cannot run
Android apps.

## Install
1. Download the APK from [Releases](https://github.com/lyrion88/lyrion88-iptv/releases).
2. On the Fire TV, open the developer options under "My Fire TV" and turn on "ADB debugging".
3. `adb connect <address of the stick>` and `adb install -r Lyrion88-IPTV-<version>.apk`

Without a computer, a downloader app works too, once you allow it to "Install unknown apps". Updates are installed the same way
and keep all your data. What is new: [CHANGELOG.md](CHANGELOG.md)

Fingerprint of the signing certificate (SHA-256), check it with `apksigner verify --print-certs`:
`099c1c74f232fa97385bd9a79bbba173e54a761bd049c90a33f7a7fb0d0a7916`

## Build it yourself
You need JDK 21 in `JAVA_HOME` and the Android SDK, set as `sdk.dir` in `local.properties`.

```sh
./gradlew :core:test :data:testDebugUnitTest :app:testDebugUnitTest
./gradlew :app:assembleRelease    # APK in app/build/outputs/apk/release
adb install -r app/build/outputs/apk/release/app-release.apk
```

This APK is signed with your computer's debug key. It therefore cannot be installed over the one from Releases, and you should
use a key of your own before passing it on. Always judge performance with the release build, the debug build is much slower.

To test without a provider: [tools/mock-xtream](tools/mock-xtream/README.md) (German).

## Sync between devices (optional)
Without a server the app keeps everything on the device. A server is not included, [docs/SYNC.md](docs/SYNC.md) (German)
describes what it has to do. If you run one, you can preset its name with `sync.server=sync.example.org` in
`local.properties` or `-PsyncServer=…`. Otherwise the app asks for it.

## License
Copyright (C) 2026 lyrion88

This program is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as
published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.

This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the [GNU General Public License](LICENSE) for more details.

In short: you may use, change and share the app. If you pass it on, changed or not, you must also make the source code
available under the same license. One reason for this choice is the built-in decoder library NextLib, which is itself licensed
under the GPL-3.0. All third-party components: [LICENSES/THIRD-PARTY.md](LICENSES/THIRD-PARTY.md).

The icon, banner and profile pictures were made with an AI image generator and are covered by the same license as far as any
rights exist in them. Please give modified versions a name of their own.

This project is not affiliated with Amazon. Fire TV is a trademark of Amazon.com, Inc. or its affiliates.
