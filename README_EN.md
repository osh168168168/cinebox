# CineBox

**A minimal, open-source media player for Android TV / TV boxes.**

<img src="docs/assets/banner.svg" alt="CineBox" width="720">

CineBox is a *shell player*: it ships with **no content, no default sources and no third-party SDKs**. You bring your own M3U / M3U8 playlist — your self-hosted IPTV, your home media server, a stream you are licensed to watch — and CineBox turns it into a D-pad friendly grid backed by ExoPlayer.

## Features

- Multiple M3U subscriptions over http/https, cached locally for 6 hours
- Tolerant parser: `#EXTINF` attributes, `#EXTGRP`, commas inside attribute values, plain URL lists, HLS media playlists
- AndroidX Media3 / ExoPlayer playback (HLS, MP4, TS)
- Remote-first UI: focus scaling, ±10 s seek with left/right, auto-hiding controls
- Resume playback, subtitle toggle, aspect ratio cycling (fit / zoom / fill)
- Add a source from your phone by sharing the m3u link to CineBox
- Only two permissions: `INTERNET`, `ACCESS_NETWORK_STATE`. No ads, no analytics, no accounts.

## Install

Grab the latest APK from [Releases](https://github.com/osh168168168/cinebox/releases), or download the `CineBox-debug` artifact from the latest successful [Actions](https://github.com/osh168168168/cinebox/actions) run:

```bash
adb install -r CineBox-1.0.0.apk
```

Requires Android 5.0 (API 21) or newer. Works on TV boxes, Android TV, phones and tablets.

## Build

```bash
git clone https://github.com/osh168168168/cinebox.git
cd cinebox
echo "sdk.dir=/path/to/Android/Sdk" > local.properties
./gradlew :app:assembleDebug
```

JDK 11 or 17, Android SDK Platform 33, Gradle 7.6. The wrapper jar is binary and not committed — install Gradle 7.6 and run `gradle :app:assembleDebug`, or generate the wrapper locally with `gradle wrapper --gradle-version 7.6`.

## Tech

Kotlin 1.8 · AGP 7.4 · Gradle 7.6 · Media3 1.1.1 · minSdk 21 · targetSdk 33
No runtime dependency other than Media3.

## Disclaimer

CineBox does **not** provide, index, host or distribute any media content or playlist. It is a player only. You are responsible for the playlists you add and for complying with the copyright laws of your jurisdiction. Provided "as is" under Apache-2.0, without warranty of any kind.

## License

[Apache License 2.0](LICENSE) © 2026 CineBox contributors
