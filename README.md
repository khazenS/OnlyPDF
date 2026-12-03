# OnlyPDF

A fast, ad-free, open source PDF reader for Android.

OnlyPDF opens PDFs from WhatsApp, your browser, a file manager or the system file
picker and lets you read them smoothly. It has no ads, no tracking and no
telemetry, and it does not even request the internet permission.

> Status: early development (phase 3 of the [roadmap](#roadmap) is done).
> Library features and cloud sync are next.

## Features

- Appears in **"Open with"** for PDFs shared from other apps
- Open local files with the system file picker (Nextcloud and Google Drive work
  there too if their apps are installed)
- Continuous vertical scrolling, pinch zoom, double tap zoom, fling
- Sharp text at any zoom level: pages are re-rendered in tiles for the visible area
- Page indicator, fast scroll handle and "go to page"
- Recent files with thumbnails; each file remembers its page and zoom
- Page colors: normal, **night** (inverted) and sepia
- Full screen reading, optional "keep screen on"
- Password protected PDFs
- **Search** in the whole document with highlighted matches and previous/next
  (case-insensitive, Turkish letters included)
- **Select text** with a long press, adjust it with handles, copy or share it
- **Table of contents**, a **page thumbnail grid** and **bookmarks**
- Tap links inside the PDF: internal links jump to their page, web, e-mail and
  phone links open in the matching app
- **Two pages side by side** in landscape (optional)
- **Notes**, saved as standard PDF annotations so other PDF apps show them too:
  - highlight, underline and strike out selected text
  - pen and highlighter with color and thickness, low-latency drawing with
    [androidx.ink](https://developer.android.com/jetpack/androidx/releases/ink)
  - a stylus writes right away, its eraser tip or side button erases; fingers
    keep scrolling and zooming (palm rejection)
  - eraser, sticky notes, undo and redo, and a list of pages with notes
- Notes are saved automatically when you leave the reader or switch apps.
  Files that can't be changed (for example from WhatsApp) get a copy with your
  notes in `Documents/OnlyPDF`. "Save as" and "Share PDF" are in the menu.
- English and Turkish

## Privacy

OnlyPDF works fully offline. The app has no `INTERNET` permission, no analytics
and no ads. It does not ask for storage permission either: files are opened
through Android's Storage Access Framework, so the app only sees the files you
give it.

## Building

Requirements: JDK 21 and the Android SDK (the build downloads missing SDK
platforms itself).

```bash
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug           # install on a connected device or emulator
```

The debug build uses the application id `io.github.khazens.onlypdf.debug`, so it
can be installed next to a release build.

## Testing

```bash
./gradlew ktlintCheck            # code style
./gradlew testDebugUnitTest      # JVM + Robolectric tests, no device needed
./gradlew verifyRoborazziDebug   # compare UI screenshots with the recorded ones
./gradlew recordRoborazziDebug   # re-record screenshots after an intended UI change
./gradlew connectedDebugAndroidTest  # tests on a running emulator or device
```

The PDFs used by the tests live in [`testdata/`](testdata/) and can be
regenerated with `testdata/generate.sh`.

## Project structure

```
app/               Activity, "Open with" handling, screen switching, theme
core/pdf/          MuPDF wrapper: opening, passwords, rendering pages and tiles
core/data/         Room database (recent files, bookmarks) and DataStore (settings)
feature/library/   Home screen: recent files, "Open file", theme
feature/reader/    Reader screen, the zoomable page viewer and its renderer,
                   search, text selection, links and note tools (annotate/)
testdata/          Copyright-free PDFs for tests
```

The app follows a simple MVVM setup with Jetpack Compose, Kotlin coroutines and
manual dependency injection (`AppContainer`).

## Releases

Pushing a tag such as `v0.1.0` builds a signed APK and attaches it to a GitHub
release. The workflow expects these repository secrets:

| Secret | Value |
|---|---|
| `ONLYPDF_KEYSTORE_BASE64` | The release keystore, base64 encoded |
| `ONLYPDF_KEYSTORE_PASSWORD` | Keystore password |
| `ONLYPDF_KEY_ALIAS` | Key alias |
| `ONLYPDF_KEY_PASSWORD` | Key password |

## Roadmap

1. **Fast reading** (done)
2. **Studying** (done): search, text selection, table of contents, page
   thumbnails, bookmarks, two-page view, clickable links
3. **Notes** (done): text markup, pen and highlighter with stylus support,
   eraser, sticky notes, undo/redo, standard PDF annotations
4. **Library**: folders, tags, favorites, tabs, split screen, book mode
5. **Cloud**: Nextcloud (WebDAV) and Google Drive. This phase adds the internet
   permission and will be clearly noted here.
6. Reading statistics and an F-Droid release

## License

OnlyPDF is licensed under the [GNU Affero General Public License v3.0](LICENSE).
It uses [MuPDF](https://mupdf.com/) by Artifex Software, which is also licensed
under the AGPL.
