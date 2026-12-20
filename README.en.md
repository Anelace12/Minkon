<p align="center"><img src=".github/readme-images/app-icon.png" width="96" height="96" alt="Minkon cat and book icon"></p>
<h1 align="center">Minkon</h1>
<p align="center">An Android comic reader designed for E Ink, phones and tablets.</p>
<p align="center"><a href="https://github.com/Anelace12/Minkon/releases/download/v0.8.0/Minkon-0.8.0.apk"><strong>Download Minkon 0.8.0</strong></a> · <a href="release-notes/v0.8.0.md">What’s new in 0.8.0</a> · <a href="README.md">简体中文</a></p>

Minkon grew out of reading a personal Komga library on an iReader Air 3 Pro. Browse the shelf one screen at a time and pick up your last book from Recent. Bring your own comics from a server, a NAS or a folder on your device. Local reading works without a server.

<p align="center">
  <img src="docs/ui-qa/v0.5.1/emulator/api35-c047e846-en-after.png" width="29%" alt="Continue reading and source groups on Recent">
  <img src="docs/ui-qa/v0.5.0-hud/emulator/api35-ff0d3b93-toolbar.png" width="29%" alt="Reader toolbar and page navigation">
  <img src="docs/ui-qa/v0.5.0-hud/emulator/api35-ff0d3b93-slot.png" width="29%" alt="Header and footer editor with Wi-Fi and battery preview">
</p>

## Install or upgrade

For reading comics, install the first APK only. See the [v0.8.0 release](https://github.com/Anelace12/Minkon/releases/tag/v0.8.0) or download the [SHA-256 checksums](https://github.com/Anelace12/Minkon/releases/download/v0.8.0/SHA256SUMS.txt).

| File | What to install |
| --- | --- |
| [Minkon-0.8.0.apk](https://github.com/Anelace12/Minkon/releases/download/v0.8.0/Minkon-0.8.0.apk) | The reader. One APK covers ARM64 and ARMv7 devices running Android 8.0 or later. |
| [Minkon-Settings-1.2.apk](https://github.com/Anelace12/Minkon/releases/download/v0.8.0/Minkon-Settings-1.2.apk) | Optional [iReader Settings Entry](settings-entry/README.md). Open device information, developer options or system settings and check USB debugging status. |

To upgrade from the official 0.7.2 release, back up important data and install the new reader APK over the existing app. If Android reports a signature mismatch, keep the installed app and check where the APK came from. Debug and release builds store their data separately.

After the upgrade, Minkon may need to fetch some Komga covers and SMB or WebDAV files again to cache them separately for each account. Before going offline, open the files you need or download whole Komga volumes.

## Open your first book

Choose **Monochrome E Ink**, **Color E Ink** or **Standard mode**. You can switch later in Settings → Appearance. Choose a source or tap **Skip to bookshelf** and add one later in **Manage sources**.

| Where your comics are | How to connect |
| --- | --- |
| On your device | Tap **Read local comics**, choose a folder, grant access and tap **Done**. Folder access is enough to read the files inside it. |
| Komga | Choose HTTP or HTTPS. Paste a full URL such as `https://books.example.org:8443/komga` or enter the host, port and base path separately. Test with your username and password or API key, then save. |
| SMB share | Enter the NAS host and account. Use `share/subfolder` for the path or leave it empty to browse shares. Use SMB 2 or 3. |
| WebDAV | Paste a full URL or enter the host and path separately, then enter your account details. Preserve the case of the server path, such as `/dav/comics`. |

Leave the port empty to use the default of 80 for HTTP, 443 for HTTPS or 445 for SMB. Rotating the screen keeps your form in memory and masks passwords and keys again. Unsaved entries disappear when you leave the form or the app process ends.

## Reading on E Ink

- **Resume a book.** Recent puts the latest unfinished volume from your visible sources at the top. In a long series, the bottom bar shows the target volume and page. Tap **Locate** to find its cover. To reopen your last book at startup, choose Manage sources → Startup → Continue reading.
- **Change one volume.** Tap the middle of the page and open Settings → Read. Set the reading mode and screen orientation independently for a book, a series or the global defaults. The matching panel opens automatically, including for inherited modes. Tap its name again to collapse it. Options inside these panels apply to all books. Choose left-to-right or right-to-left paging, spreads or webtoon scrolling.
- **Tune the panel.** In Settings → E Ink inside the reader, monochrome screens default to 16 gray levels. Choose 4 or 8 levels or turn quantization off. Five curves are available with quantization. Turn grayscale off on color E Ink to keep the original colors. Compatible iReader SmartOS devices support three ripple speeds for horizontal paging. Hardware refresh is detected separately and falls back to a software flash.
- **Arrange the page.** Open Header & footer from the toolbar or Settings → View. Select the page number, then tap **Move to** to choose a position on the left, in the center or on the right of either row. Tap the preview to see it full screen and tap again to return. Select Wi-Fi and battery to see the connection and battery percentage together. On E Ink these update on page turns and other reader actions by default. Tap the current page number on the slider to jump to a page.
- **Compare CPU resampling.** Try Lanczos3 and Catmull–Rom on a sample in Settings → Reading or on the current page in the reader’s Image tab. Tap **Use** to apply your choice.

## Common questions

**Why is the next page still loading after Wi-Fi reconnects?** Your server may take longer to come back after the device wakes. Minkon retries a limited number of times in the foreground. You can also tap **Retry**. If a shelf refresh fails, browse saved history and retry just that source.

**Can I read offline when I see a cover?** The cover and a few pages may be cached. Download the whole volume from the Komga series page and check for **Downloaded** before going offline. Komga can serve pages online even when the device cannot open the original file. Unencrypted CBZ works best for downloads. Encrypted archives, damaged images and page counts that differ from the server can fail validation.

**Which files can I open?** Local reading supports CBZ/ZIP, CBR/RAR, PDF and folders of images. Over SMB and WebDAV, ZIP/CBZ pages can be cached individually. RAR and 7z may require enough space to cache the whole archive first.

**What if two devices show different pages?** Komga opens at your local position first. **Keep local** uploads that position. **Use server** jumps to the server’s page. Choose **Later** to keep reading and review the difference from the toolbar.

## Storage and privacy

Choose a Minkon folder in Settings → Storage. Whole books, backups and saved pages go in `download/`, `backup/` and `pictures/`. Put local comics in `local/` or point the browser at an existing folder.

Backups can include reader preferences, header and footer layouts and source settings. **To move login credentials, include source settings and set a backup password.** New plain ZIP backups omit credentials but can still contain server addresses, paths and reading history. Keep the password for encrypted `.kmh` backups safe. Copy your original comics and downloaded books separately.

Restoring an SMB or WebDAV backup without credentials leaves existing logins intact. If source identities clash, sign in again on the separately imported source. History-only imports skip conflicting records when the account cannot be verified.

When [reporting an issue](https://github.com/Anelace12/Minkon/issues), include the app version, device, firmware, display mode, source type and steps to reproduce it. Remove private titles, addresses, account details and keys from logs and screenshots.

## Development and credits

[0.5.2 device review](docs/releases/v0.5.2-review.md) · [0.6–0.7 development archive](release-notes/v0.7.0-dev.md) · [0.8 development archive](release-notes/v0.8.0-dev.md) · [Road to 1.0](docs/roadmap.md)

Minkon builds on Komiho’s Komga integration, progress sync, whole-book downloads and local and network reading. Thanks to the contributors to Komiho, MihonSY, TachiyomiSY and Mihon. Koharia informed the shelf and loading experience. Shihon and the iReader KOReader plugin informed SmartOS support.

**OpenAI Codex** assisted with implementation, code review and troubleshooting. **Antigravity** also contributed to development. [Upstream projects and third-party notices](THIRD_PARTY.md) · [Apache License 2.0](LICENSE)
