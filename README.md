<img src="docs/icon.png" alt="OnlyPDF icon" width="96" align="right">

# OnlyPDF

A fast, private, open source PDF reader and note taker for Android.

## Why OnlyPDF

- **No ads, no tracking, no internet.** The app does not even request the
  internet permission, and it needs no storage permission either: it only sees
  the files you open with it.
- **Open source** under the AGPL v3.
- **Your notes stay in the PDF.** Highlights, drawings and sticky notes are
  saved as standard PDF annotations inside the file, so other PDF apps on your
  phone or computer show them too.
- **Safe saving.** The original is backed up before it is written and restored
  if anything goes wrong, so a failed save never leaves you with a broken file.
- **Works with files you can't change.** PDFs opened from WhatsApp or a browser
  are often read-only; OnlyPDF then saves a copy with your notes in
  `Documents/OnlyPDF`.
- **Made for a stylus.** A pen writes right away, its eraser tip or side button
  erases, and your palm and fingers keep scrolling and zooming.
- **Fast.** Smooth scrolling with [MuPDF](https://mupdf.com/), and text stays
  sharp at any zoom level.

## Download / Install

Requires Android 8.0 or newer.

1. Open the [latest release](https://github.com/khazenS/OnlyPDF/releases/latest)
   on your phone and download one APK:
   - `OnlyPDF-<version>-arm64-v8a.apk` for almost all modern phones
   - `OnlyPDF-<version>-universal.apk` if you are not sure (larger, works everywhere)
   - `armeabi-v7a` is for old 32-bit phones, `x86_64` for emulators and some
     tablets/Chromebooks
2. Open the downloaded file. If Android asks, allow your browser or file
   manager to **install unknown apps**.
3. Tap **Install**. Updates are installed the same way, over the old version.

## Features

**Reading**
- Appears in "Open with" for PDFs from other apps; opens files with the system
  file picker (including Nextcloud or Google Drive if their apps are installed)
- Continuous scrolling, pinch and double tap zoom, page indicator, fast scroll
  and "go to page"
- Recent files with thumbnails; each file remembers its page and zoom
- Night (inverted) and sepia page colors, full screen, "keep screen on"
- Password protected PDFs, two pages side by side in landscape

**Studying**
- Search the whole document with highlighted matches
- Select, copy and share text
- Table of contents, page thumbnail grid and bookmarks
- Clickable links inside the PDF

**Notes**
- Highlight, underline and strike out text
- Pen and highlighter with colors and thickness, low-latency drawing
- Eraser, sticky notes, undo/redo and a list of pages with notes
- Automatic saving, plus "Save as" and "Share PDF"

English and Turkish.

## Building and testing

Requirements: JDK 21 and the Android SDK.

```bash
./gradlew assembleDebug              # debug APK (id io.github.khazens.onlypdf.debug)
./gradlew assembleRelease            # one APK per ABI plus a universal APK
./gradlew ktlintCheck testDebugUnitTest verifyRoborazziDebug
./gradlew connectedDebugAndroidTest  # on a running emulator or device
```

Test PDFs live in [`testdata/`](testdata/) (regenerate with `testdata/generate.sh`).

Code layout: `app/` (activity, "Open with"), `core/pdf/` (MuPDF wrapper),
`core/data/` (Room and DataStore), `feature/library/` (home screen),
`feature/reader/` (reader, search, selection, notes).

## Releasing

Push a tag `vX.Y.Z`. The release workflow builds signed APKs with version name
`X.Y.Z` and version code `X*10000 + Y*100 + Z` (all ABI APKs share it) and
attaches them to a GitHub release. It needs these repository secrets:
`ONLYPDF_KEYSTORE_BASE64` (base64 of the keystore), `ONLYPDF_KEYSTORE_PASSWORD`,
`ONLYPDF_KEY_ALIAS`, `ONLYPDF_KEY_PASSWORD`.

## License

OnlyPDF is licensed under the [GNU Affero General Public License v3.0](LICENSE).
It uses [MuPDF](https://mupdf.com/) by Artifex Software, also AGPL licensed.
