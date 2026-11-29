# Minkon

[简体中文](README.md) · [Download](https://github.com/BallanceHZ/Minkon/releases/latest) · [Credits and licenses](THIRD_PARTY.md)

Minkon is an Android 8+ comic reader for local files and home servers. Connect a self-hosted Komga library to browse series and books, or open comics from a device folder, SMB share or WebDAV server. Choose standard, monochrome E Ink or color E Ink on first launch.

## Install

Choose an APK from the **Assets** section of the same GitHub Release. [Latest release](https://github.com/BallanceHZ/Minkon/releases/latest)

| Asset | Purpose |
| --- | --- |
| `Minkon-0.2.0.apk` | Comic reader. Android package `app.minkon.reader`. |
| `Minkon-Settings-1.2.apk` | Optional standalone shortcut to Android settings. Useful on devices whose launcher hides system settings. |

For Komga, enter the HTTP or HTTPS server address, including its deployment subpath if applicable, and sign in with an account or API key. For SMB, enter the server, share and the credentials for that share. Updates signed with the same certificate can replace an existing installation.

## Reading and storage

- **Library and progress.** Browse Komga libraries, series and individual books, sync reading progress, and download books for offline reading. Recent, Home and Library reuse loaded data between visits and can show local catalogue snapshots at startup. Use the toolbar to refresh from the server.
- **Reading scopes.** In the reader’s Reading mode tab, edit the current book, its series or the global default. Reading direction and orientation inherit separately. Choose metadata titles or file names for the Komga reader title bar in Reading settings or the reader’s General tab.
- **E Ink.** The monochrome interface offers paged shelves, grayscale controls and adjustable contrast. Six positions across the header and footer can show the time, battery level, page count, progress, series or book title. Adjust size, order and padding, then overlay the status on the page or reserve room for it.
- **iReader page turns.** On supported SmartOS devices, enable the native page-turn effect in Settings → Appearance. It has three speed settings and follows reading direction and screen rotation. Availability and panel behavior depend on the device and firmware.
- **Upscaling benchmark.** Test the built-in sample in Settings → Reading, or the current view in the reader’s Image enhancement tab. Compare on-device Lanczos3 and Catmull–Rom timings at the same scale. Select Use to apply a result.
- **Main folder.** Grant access to a writable folder in Settings → Storage. Minkon uses `download/` for offline books, `backup/` for manual backups and `pictures/` for saved pages. Choose `local/` or another comic folder for local browsing.
- **Backup.** Use Backup and restore to export settings or restore a backup. Passwordless backups omit sign-in credentials. Set a backup password to transfer credentials to another device. Include reader settings to back up customized header and footer layouts. Back up Komga's catalogue, collections and reading lists on the server.
- **Image processing.** The public build offers Lanczos3 and Catmull–Rom CPU resampling. See [third-party notices](THIRD_PARTY.md) for native libraries, optional backends and model distribution.

## Toolbox

The settings shortcut displays developer-mode and USB-debugging status and opens Android's device information, developer options and system settings. Android manages those switches, and manufacturers may restrict the available screens. The separate companion APK follows the example of Shihon, whose README lists a standalone SmartOS diagnostic tool. [Tool documentation](settings-entry/README.md) · [Shihon's download section](https://github.com/conezcc/Shihon/blob/078878616ad79fa7b9d59f2924d3ed6de263d5e3/README.md#下载与安装)

## Build

Install JDK 17 and the Android SDK. Set `ANDROID_HOME` to the SDK directory and use the project's Gradle Wrapper.

```sh
sdkmanager "platform-tools" "platforms;android-36" "build-tools;36.0.0" "ndk;28.2.13676358" "cmake;3.22.1"
./gradlew :app:testDebugUnitTest :app:assembleDebug :settings-entry:assembleDebug -PkomihoAbi=arm64-v8a
```

Debug packages have a separate `.debug` application ID. For a personal release build, use your own PKCS12 key at `keystore/minkon-release.p12`, alias `minkon`, and supply the password privately through `MINKON_STORE_PASSWORD`. Keep signing material and its backups outside version control. The public configuration excludes the optional vendor backend and extra model assets by default.

```sh
./gradlew :app:assembleRelease :settings-entry:assembleRelease -PkomihoAbi=arm64-v8a
```

For a combined ARM64 and ARMv7 APK, pass `-PkomihoAbi=arm64-v8a,armeabi-v7a -PkomihoUniversal=true`. Each module writes its APKs under its own `build/outputs/apk/release/` directory.

## Project origins

Minkon directly derives from **Komiho**, starting at commit `8943788`. Its inherited Android reader comes through MihonSY, TachiyomiSY and Mihon. Koharia provided design references for the Komga library, image loading and retry behavior. Shihon and the iReader KOReader plugin documented SmartOS page-turn behavior used in Minkon's implementation. [Komiho baseline](https://github.com/ruzhe85/Komiho/tree/8943788b73ecca24f8933f804bcd60346a3ada43) · [MihonSY](https://github.com/ruzhe85/MihonSY) · [TachiyomiSY](https://github.com/jobobby04/TachiyomiSY) · [Mihon](https://github.com/mihonapp/mihon) · [Koharia](https://github.com/Mister-album/Koharia) · [Shihon](https://github.com/conezcc/Shihon) · [iReader plugin](https://github.com/XNTEABDSC/ireader.koplugin)

The app project is licensed under Apache License 2.0. Bundled components retain their own licenses. [Third-party notices](THIRD_PARTY.md) · [License](LICENSE)

[0.2.0 regression and device tests (Chinese)](docs/0.2.0-regression.md)
