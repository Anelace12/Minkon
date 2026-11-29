<p align="center"><img src=".github/readme-images/app-icon.png" width="96" height="96" alt="Minkon cat and book icon"></p>
<h1 align="center">Minkon</h1>
<p align="center">An Android comic reader for your Komga library, NAS and local files.</p>
<p align="center"><a href="https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/Minkon-0.2.0.apk"><strong>Download reader 0.2.0</strong></a> · <a href="https://github.com/BallanceHZ/Minkon/releases/tag/v0.2.0">Release notes</a> · <a href="README.md">简体中文</a></p>

## Why Minkon exists

I keep my comics in Komga on a NAS and read them on an iReader Air 3 Pro. I wanted to glance at the battery while reading, return to the same row on the shelf, and change the reading direction for one unusual volume. **Minkon grew out of those small frustrations. It builds on Komiho, with most of the attention going to E Ink reading.**

Komiho already provides native Komga libraries, progress sync, whole-book downloads, and local, SMB and WebDAV reading. The familiar Mihon-family controls for paged reading, spreads and webtoons are here too.

**Devices**　One ARM64 / ARMv7 APK for Android 8.0 or later. Choose standard, monochrome E Ink or color E Ink on first launch. You can change it later in Settings → Appearance.

## Reading on E Ink

**Make room for the page.** Tap the middle of the screen and open Header & footer. I can put the clock in the top left, the page count in the bottom center and the battery in the bottom right. Each of the six slots can hold several items, and one item can appear in both bands. Adjust type, color, order and padding, then reserve space for the bands or overlay them on the page.

**Match the controls to the panel.** Monochrome mode offers shades of gray for reading filters, text and backgrounds, and hides the reading-direction popup by default. Color E Ink keeps color covers and pages. The shelf can turn a screen at a time, with an outline around the selected book. Even the little cat peeking over a book was designed to read clearly at launcher size.

**Set the pace of a page turn.** On compatible iReader SmartOS firmware, native ripple turns follow reading direction and screen rotation. Choose slow, standard (the default) or fast. The Air 3 Pro is the physical device used for this adaptation.

## Back to your shelf

**Pick up where you were browsing.** Recent, Home and Library keep loaded entries and your shelf position. At startup, Minkon can show a saved catalogue snapshot. Tap refresh when you’ve just added a book; otherwise the active tab is checked periodically while the app is in the foreground. Library search stays within the selected library and clears its results when switching sources. Long series with more than 200 books can be browsed all the way to the last volume.

**Set just this volume to read right to left.** The reader menu shows whether you’re editing a book, its series or the global default. Reading direction and screen orientation inherit independently. You can show Komga metadata or the original file name in the title bar. When a card already shows the series on a separate line, “Series Name Vol.2” becomes “Vol.2” while distinct subtitles are preserved.

**Try the resamplers on your own device.** Lanczos3 and Catmull–Rom come from upstream. Minkon adds a timing comparison with a built-in sample in Settings → Reading or the current view in the reader’s Image tab. Tap Use to apply the setting you prefer. The public build uses CPU resampling. [Component and model details](THIRD_PARTY.md)

<p align="center">
  <img src=".github/readme-images/header-footer-editor.png" width="208" alt="Header and footer editor">
  <img src=".github/readme-images/upscaling-benchmark.png" width="208" alt="CPU upscaling benchmark">
</p>

## Keep your files together

Choose a Minkon folder in Settings → Storage. Whole books go in `download/`, backups in `backup/`, and pages saved from the reader in `pictures/`. Put local comics in `local/` or point the browser at an existing folder. You can include your custom header and footer layouts in a backup. Set a password to carry login credentials to another device.

## Install and toolbox

[**Install Minkon 0.2.0**](https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/Minkon-0.2.0.apk), select a display mode, then enter your Komga address and account or API key. For local comics, just choose your folder.

[iReader Settings Entry 1.2](https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/Minkon-Settings-1.2.apk) is a small, optional companion. It opens device information, developer options and system settings on devices that hide those shortcuts, and shows USB debugging status. [Tool documentation](settings-entry/README.md)

## Development and credits

Minkon is developed with **OpenAI Codex** for implementation, code review and troubleshooting. Thanks to Komiho, MihonSY, TachiyomiSY and Mihon for the code foundation. Koharia informed the shelf and loading design; Shihon and the iReader KOReader plugin informed SmartOS support. [Upstream projects and third-party notices](THIRD_PARTY.md) · [Apache License 2.0](LICENSE)
