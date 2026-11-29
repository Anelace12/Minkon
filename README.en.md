<p align="center"><img src=".github/readme-images/app-icon.png" width="96" height="96" alt="Minkon cat and book icon"></p>
<h1 align="center">Minkon</h1>
<p align="center">Read your Komga library and NAS comics on an Android phone, tablet or E Ink reader.</p>
<p align="center"><a href="https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/Minkon-0.2.0.apk"><strong>Download reader 0.2.0</strong></a> · <a href="https://github.com/BallanceHZ/Minkon/releases">Release notes</a> · <a href="README.md">简体中文</a></p>

Minkon builds on Komiho for people who keep their own comics. Development uses OpenAI Codex for implementation, code review and regression testing. Browse a Komga library by series and volume, sync your place, or download a whole book before going offline. You can also open existing folders on your device, an SMB share or a WebDAV server.

## Supported devices

The reader requires **Android 8.0 or later**. One APK includes **ARM64 and ARMv7**. Choose a display mode on first launch or change it later in Settings → Appearance.

| Device | Display mode | What changes |
| --- | --- | --- |
| Android phone or tablet | Standard | A color library, paged or scrolling reading, and adjustable reading direction and zoom. |
| Monochrome E Ink reader | E Ink → Monochrome | Browse the shelf a screen at a time and use grayscale controls. Reserve space outside the page for the clock, battery and page count. |
| Color E Ink reader | E Ink → Color | Keep color covers and reading colors with the E Ink layout. |

The **iReader Air 3 Pro** has been tested on physical hardware. Supported SmartOS firmware also exposes a native ripple page turn with slow, standard and fast settings. Availability on other models depends on firmware. Color preservation was checked in software; physical color-panel output has yet to be tested. [Device and regression tests](docs/0.2.0-regression.md)

## How it relates to Mihon and Komiho

| Project | Reading experience and relationship |
| --- | --- |
| **Mihon** | A general-purpose Android comic reader with extension sources and several reading modes. Familiar left-to-right, right-to-left and scrolling controls carry over to Minkon. Minkon organizes browsing around a personal Komga library and file folders. [Mihon project](https://mihon.app/) |
| **Komiho** | The direct code baseline. It already provides native Komga access, progress sync, offline downloads, local / SMB / WebDAV reading, basic E Ink support and CPU resampling. [Komiho baseline](https://github.com/ruzhe85/Komiho/tree/8943788b73ecca24f8933f804bcd60346a3ada43) |
| **Minkon** | Adds separate monochrome and color E Ink settings, six header and footer positions, per-book overrides and revised shelf caching. Koharia informed the shelf and loading design. [Credits and licenses](THIRD_PARTY.md) |

When you return to the library, Minkon restores the shelf position and offers manual refresh. In a warmed synthetic Komga library on the Air 3 Pro, returning to Recent, Home and Library issued **6 / 5 / 2** metadata requests on the Komiho baseline and **0 / 0 / 0** on Minkon. After a cold start, saved catalogue snapshots can still be read when the server is unavailable. [Test conditions](docs/0.2.0-regression.md)

## Reading controls

- **Place the clock, battery and page count.** The header and footer each have left, center and right slots. Use multiple slots together and adjust item order, type size, color and padding.
- **Change just one volume.** In the reader’s Reading mode tab, choose the book, its series or the global default. Reading direction and screen orientation inherit independently. The General tab lets you switch the title bar between metadata and file names.
- **Compare scaling costs on your device.** The public build includes Lanczos3 and Catmull–Rom CPU resampling. Test the built-in sample in Settings → Reading or the current view in the reader’s Image tab. Komiho’s optional vendor GPU/NPU runtimes and extra models are excluded from this distribution. [Component details](THIRD_PARTY.md)

### Screenshots

<table>
  <tr>
    <td align="center"><img src=".github/readme-images/header-footer-editor.png" width="220" alt="Six-slot header and footer editor"><br><sub>Six-slot header and footer editor</sub></td>
    <td align="center"><img src=".github/readme-images/upscaling-benchmark.png" width="220" alt="On-device scaling test (emulator sample)"><br><sub>On-device scaling test (emulator sample)</sub></td>
  </tr>
</table>

## Install and connect

1. Install the reader and select a display mode. [Reader APK](https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/Minkon-0.2.0.apk) · [SHA-256 checksums](https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/SHA256SUMS.txt)
2. Add your Komga server address, including its deployment subpath if needed, then sign in with an account or API key. You can also open a device folder or NAS share directly.
3. To keep your files together, choose a main folder in Settings → Storage. Offline books go into `download/`, manual backups into `backup/` and saved pages into `pictures/`. Use `local/` or an existing comics folder for local reading.

### iReader toolbox

**Settings Entry 1.2** is an optional, separate app. It shows developer-mode and USB-debugging status and opens Android device information, developer options or system settings. The reader works on its own. [Tool APK](https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/Minkon-Settings-1.2.apk) · [Tool documentation](settings-entry/README.md)

<details>
<summary>Backups and device transfers</summary>

Use Backup and restore to export or import settings. Passwordless backups omit login credentials. Set a password to transfer credentials, and include reader settings to back up custom header and footer layouts. Back up the Komga catalogue and reading lists on the server.

</details>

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
