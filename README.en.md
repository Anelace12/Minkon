<p align="center"><img src=".github/readme-images/app-icon.png" width="96" height="96" alt="Minkon cat and book icon"></p>
<h1 align="center">Minkon</h1>
<p align="center">An Android comic reader for your Komga library, NAS and local files.</p>
<p align="center"><a href="https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/Minkon-0.2.0.apk"><strong>Download reader 0.2.0</strong></a> · <a href="https://github.com/BallanceHZ/Minkon/releases/tag/v0.2.0">Release notes</a> · <a href="README.md">简体中文</a></p>

Minkon builds on **Komiho**, carrying over the **Mihon** family’s gestures, double-page spreads and scrolling reader, along with Komiho’s native Komga, local, SMB and WebDAV support. Its additions focus on E Ink layouts, keeping your place on the shelf, and reading settings for individual volumes.

**Supported devices**　ARM64 and ARMv7 phones, tablets and E Ink readers running Android 8.0 or later. The same APK offers standard, monochrome E Ink and color E Ink modes. Choose one on first launch or switch in Settings → Appearance. The iReader Air 3 Pro has been tested on physical hardware.

## Features

- **Browse your own library.** Navigate Komga libraries by series and volume, sync reading progress or download a whole book for offline reading. Recent, Home and Library keep your shelf position. Saved catalogue snapshots are available at startup, and the toolbar offers manual refresh.
- **Choose a layout for your screen.** Monochrome mode offers grayscale text, backgrounds and filters with a paged shelf. Color E Ink mode keeps color covers and pages. Compatible iReader SmartOS firmware supports native ripple page turns at slow, standard or fast speeds.
- **Place the clock, battery and page count.** The header and footer each have left, center and right slots. Combine several items in a slot and adjust their order, type size, color and padding.
- **Change just one volume.** Reading direction and screen orientation inherit independently from book to series to global defaults. The title bar can show metadata or file names; shelf entries omit redundant series names and volume numbers when those are already shown.
- **Try both CPU resamplers on your device.** Compare Lanczos3 and Catmull–Rom using the built-in sample in Settings → Reading or the current view in the reader’s Image tab.
- **Keep files in one place.** Choose a folder in Settings → Storage. Offline books go in `download/`, backups in `backup/` and saved pages in `pictures/`. Use `local/` or an existing comics folder for local reading. Set a backup password to include login credentials.

<p align="center">
  <img src=".github/readme-images/header-footer-editor.png" width="208" alt="Header and footer editor">
  <img src=".github/readme-images/upscaling-benchmark.png" width="208" alt="CPU upscaling benchmark">
</p>

## Install and connect

[Download the Minkon reader](https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/Minkon-0.2.0.apk), choose a display mode and enter your Komga server address and account or API key. You can also open a device folder, SMB share or WebDAV server directly.

[iReader Settings Entry 1.2](https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/Minkon-Settings-1.2.apk) is an optional standalone APK. It displays developer-mode and USB-debugging status and opens Android device information, developer options and system settings. [Tool documentation](settings-entry/README.md)

## Development and credits

Development uses **OpenAI Codex** for implementation, code review and troubleshooting. Thanks to Komiho, MihonSY, TachiyomiSY and Mihon for the reader foundation. Koharia informed the shelf and loading design; Shihon and the iReader KOReader plugin informed SmartOS support. [Upstream projects and third-party notices](THIRD_PARTY.md) · [Apache License 2.0](LICENSE)
