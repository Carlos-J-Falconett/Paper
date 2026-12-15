# Paper

Paper is an Android reading app for books, light and web novels, manga, manhwa, manhua and comics, designed to look and feel like e-ink. Your library is a real bookcase of spines. You pull a book off the shelf to look at it and open it to read. Everything you read is tracked quietly, so Paper can show you your reading back as a calendar, statistics and recap cards.

It reads files on the phone and streams from your own media servers: Paper's own server, plus Komga, Kavita, OPDS catalogs, Jellyfin/Emby, Plex, Audiobookshelf and WebDAV.

- **Package:** `com.paper.reader` · version 1.0.0
- **Android:** 8.0 (API 26) and newer; targets API 36
- **Built with:** Kotlin, Jetpack Compose, Room, DataStore, WorkManager, OkHttp, Filament (3D), PdfBox-Android, ML Kit text recognition
- **Tested on:** Samsung Galaxy Z Fold (inner and cover screens), plus phone and tablet screen sizes

---

## Contents

1. [The library](#1-the-library)
2. [Getting books into Paper](#2-getting-books-into-paper)
3. [Media servers](#3-media-servers)
4. [Reading](#4-reading)
5. [Comics, manga and webtoons](#5-comics-manga-and-webtoons)
6. [Books, novels, EPUB, PDF and text](#6-books-novels-epub-pdf-and-text)
7. [The Reading tab: progress, stats and recaps](#7-the-reading-tab-progress-stats-and-recaps)
8. [Settings](#8-settings)
9. [Screens, foldables and tablets](#9-screens-foldables-and-tablets)
10. [Privacy and data](#10-privacy-and-data)
11. [Building the app](#11-building-the-app)
12. [Project layout](#12-project-layout)
13. [Future development](#13-future-development)

---

## 1. The library

The **Shelves** tab is the library. It has two layouts, chosen in Settings:

- **Bookshelf:** books stand as spines on shelves.
- **Covers:** a grid of covers.

### The bookshelf

- **Continuous shelves.** Books fill each shelf like a real bookcase. A series that doesn't fit runs on to the next shelf, under a "(cont.)" name plate. A series' name plate spans all of its books.
- **Spines.** Each spine is cut from the book's cover, or uses dedicated **spine art** when the book has some. A book with neither gets a generated patterned spine that stays the same every time. Spines show a progress bar, and manga spines show their chapter range (e.g. `1–12`).
- **Sections.** By default, prose books come first, then separate sections for Manga, Manhwa, Manhua and Comics. **A–Z (Mixed)** puts everything into one alphabetical run instead.
- **Sorting.** Seven orders: By Type, A–Z (Mixed), Recently Read, Newest Added, Author A–Z, Progress, and Size / Length.
- **Search.** "Jump to story" in the header finds a title and scrolls to it.
- **Type and genre filter.** A dropdown in the header filters by type (Book, Light Novel, Web Novel, Manga, Manhwa, Manhua, Comic) and by genre. Each choice shows its count.
- **Slide to read names.** Slide a finger along a shelf: the book under it lifts, and its title appears above the shelf.

### Series, spin-offs and franchises

- Books of a series stand together. Paper reads volume and chapter numbers from the file names.
- **Spin-offs** sit with their main series. A spin-off is a series whose name starts with the main series' name: short stories, side stories, gaiden. Side series kept in the same folder are found as well (e.g. *Sword Oratoria* inside *DanMachi*). A wrong match can be separated from the book's long-press menu.
- In **All Types**, one franchise across formats is shelved together, such as a light novel with its manga adaptation. Filtering to a single type keeps them apart.

### Pulling a book out

- Tap a spine and the book slides off the shelf, turns in 3D and lands as a cover. Tapping any book of a series pulls out the whole series, spin-offs included, in labelled sections.
- A panel below shows the title, type and genres, reading progress and status. It also has buttons to rename, edit the series, delete, flag, follow or download.
- Tap a cover to open it. The book opens with a 3D page-turn that lands on the **exact page you last saw**, using a snapshot of the reader. Manga opens hinged on the right. Long strips unroll. On a wide screen it opens into a two-page spread.
- Tap outside to put the books back on the shelf.
- A series cover resumes where you left off. The panel's Contents button opens the chapter list.

### Customizing the bookcase

- **Up to 6 bookcases**, each with its own name, contents filter, sort order and look. On an unfolded foldable, 2 bookcases can stand side by side, and up to 3 on a wide tablet.
- **9 bookcase styles:** Paper Print, Warm Oak, Dark Walnut, Hinoki Cedar, Floating, Industrial, Glass & Brass, Midnight Study and Bookshop Cube. There are also 12 finish colors.
- **Customize** (per bookcase):
  - lighting: lamp, LED, candlelight, evening mood;
  - shadow depth;
  - back wall and cabinet frame;
  - density;
  - face-out featured covers;
  - spine palettes (cover-matched, by type, by status, and others);
  - bookmarks and reading cues;
  - smart shelves.
- **Book & Manga Size** slider per bookcase.

### Shelf dividers

Dividers mark places on the shelf. Books fill up to a divider and carry on after it.

- **Kinds:**
  - a solid color with a label;
  - wood (oak, walnut, ebony);
  - metal (steel, brass, copper);
  - a picture or animated GIF;
  - a **3D model** (`.glb`), such as a figure or a plant.
- Drag a divider to move it, even to another bookcase. Tap it to edit. Hold it to inspect: the divider rises out, pinch zooms it, and a 3D model turns in real 3D.
- Per divider you can set:
  - the **spacing** to the books on each side, including negative spacing so books overlap it;
  - **overhang**, so the divider hangs over the shelf edge, like vines or a character sitting on the shelf;
  - whether it **stands in front of** the books.

---

## 2. Getting books into Paper

- **Formats:** EPUB, PDF, TXT and Markdown, CBZ/ZIP, and folders of images. MOBI, AZW3 and CBR are not supported, and are reported as skipped.
- **Add Files / Add Folder from Phone** (the "+" on the last shelf). A folder import works out the structure on its own:
  - a folder of images becomes one chapter;
  - comics sharing a folder become a series;
  - numbered files (`Berserk v01`, `v02`…) become a series;
  - everything else becomes a standalone book.
- **Names.** A book added on its own is named after the title inside it: the EPUB title, PDF title or `ComicInfo.xml`. Files in a series keep their file names, since those carry the volume numbers.
- **The Paper folder.** With "All files access", books live in `/storage/emulated/0/Paper` (`Paper/<Series>/<file>`). There they're visible in Files and over USB, and they **survive an uninstall**. Without that access, they stay in the app's private storage.
- **Spine art:** set it by long-press, or include an image named `spine.jpg` or `<book> spine.png` in the import, or inside a CBZ/EPUB.
- **Covers online.** Paper looks up missing or better covers from Open Library, MangaDex and AniList. Manga chapters get their own volume's cover. Matching is strict, so it won't guess wrong. You can turn this off, or keep the original cover for any book.
- **Type detection.** Each title is classified automatically:
  - Book, Light Novel ("Vol. N" naming) or Web Novel (120+ chapters, or progression-fantasy words in the name);
  - Manga, Manhwa, Manhua or Comic, from name cues and by sampling page shapes. Tall strips mean webtoon, and sliced webtoons are detected too.

  Genres are guessed from keywords. You can correct the type, genres and reading direction for any title.

---

## 3. Media servers

### Paper Media Server

- Connects to your own Paper media server with a device token. Tokens are stored encrypted with the Android Keystore.
- **Catalog sync** uses a change feed and runs in the background with WorkManager. Server renames keep your files and reading progress. Server deletions never delete your downloads.
- **Browse** the server's Books and Manga libraries, with search and pull-to-refresh. **Follow** a series, or **Download All**.
- **Stream or download.** Read online straight away, or download for offline reading. Streamed books are cached whole and manga chapters are pre-fetched, so page turns don't wait. Downloads resume after an interruption.
- **Flag a bad chapter** (missing pages, wrong chapter, corrupt) from the reader, the shelf, Contents or the server browser. Flags sync to the server, so every device sees them. **Settings → Flagged Chapters** lists them, can copy a checklist, and clears them once the chapter is fixed.
- Your connection settings survive a reinstall: through Android backup, through a one-tap **Save / Restore Backup** file, or through local build defaults (see [Building](#11-building-the-app)).

### More servers

Settings → More Servers → Add Server. Titles from these servers appear on the same shelves and work with the same readers and downloads.

| Server | Sign-in | What Paper reads |
|---|---|---|
| Komga | username/password or API key | libraries, series, books, streamed pages |
| Kavita | API key (through OPDS) | libraries, series, streamed pages |
| OPDS (Calibre, Calibre-Web, Stump, Ubooquity, COPS, Codex) | optional | catalogs and series, page streaming where offered |
| Jellyfin / Emby | username/password or API key | book libraries (file downloads) |
| Plex | plex.tv sign-in or token | Photos libraries as comics (album = series) |
| Audiobookshelf | login or API token | library items that have an ebook |
| WebDAV / Nextcloud | optional | folders; a sub-folder becomes a series |

Servers must use HTTPS.

---

## 4. Reading

Shared by every reader:

- **Page turning:** tap the side thirds, use the arrows, or swipe. Each can be turned off. A page-curl **Flip** animation is also available. Two fingers never turn a page by accident.
- **Boundary navigation:** pull past the first or last page to go to the previous or next chapter or book, with "Start" / "Fin" feedback.
- **Zoom:** pinch or double-tap, up to 5×. In zoomed long strips, scrolling still works.
- **Two-page spreads** on wide screens (unfolded foldables, tablets, landscape).
- **Bookmarks:** one tap marks a page. The Reading tab lists every bookmark, filtered by All / Books / Manga.
- **Themes:** Light, Sepia and Dark, or follow the system. There's also a **Night Light** warm overlay and **Keep Screen Awake**.
- **Progress** saves as you read and survives switching between streaming and the downloaded copy.
- **Outer-screen cover** (foldables): while you read on the inner screen, the book's cover can show on the outer screen.
- **View Settings sheet** in the reader groups every option: this title's type and direction, page turning, typography or page display, and comfort.

---

## 5. Comics, manga and webtoons

- **Reading direction per type:**
  - Manga: right to left.
  - Comics: left to right.
  - Manhwa and manhua long strips: top to bottom, continuous.

  Printed manhwa pages read paged. The direction can be overridden per title.
- **Long strips.** Webtoon chapters open as one continuous strip. Pages are decoded at full width in GPU-safe tiles, with no seams. "Auto Long Strip" detects strips on its own.
- **Contents screen** for each series:
  - chapters grouped by volume, with a cover per chapter;
  - **Current** and **New** badges;
  - finished runs collapsed;
  - flagged chapters marked.
- **Page display options** (per title or all titles), applied live without changing the files:
  - crop margins;
  - split double pages;
  - shift page pairs;
  - Fit / Stretch / Fill;
  - brightness, contrast, gamma, saturation and sepia.
- **Enhance low-quality pages:**
  - faded scans get their levels restored;
  - low-resolution pages are sharpened on the GPU as they're drawn;
  - very low-resolution strip pieces are upscaled.
- **Speech-bubble magnifier.** Tap a speech bubble, thought, caption or narration box and it grows up to 2×, cut along the bubble's own outline. Sound effects and art are ignored, so a tap there still turns the page.

---

## 6. Books, novels, EPUB, PDF and text

- **EPUB:**
  - a native reader, paged or scrolling, in one or two columns;
  - typography settings: typeface, size, line spacing, margins and alignment;
  - a **Chapters** list built from the book's table of contents. Jumping ahead doesn't count as reading in your stats.
- **Highlights and notes.** Long-press and drag to select across lines, paragraphs and columns, with selection handles. Highlights come in 9 colors. Tap a highlight to see its note in a speech bubble, and edit it there.
- **Credit and promo pages:** scanlation credit chapters and Discord blurbs in EPUBs can be skipped automatically. You can also hide any page by flagging it.
- **Foldable camera:** on the Z Fold 7, EPUB text flows around the inner-screen camera, which Samsung doesn't report to apps, so no letters are hidden behind it.
- **PDF:** sideways or top-to-bottom paging, fit options, and dark paper.
- **Text and Markdown:** paginated, with pinch-to-resize text.
- **PDF → EPUB conversion.** Long-press a PDF book and choose **Convert to EPUB**. All conversion runs on the phone, and the original is kept:
  - text is extracted with PdfBox, and scanned pages are read with on-device OCR;
  - running headers and page numbers are removed;
  - paragraphs and hyphenation are rejoined;
  - chapters are found from bookmarks and headings.

  The result is an EPUB that gets all of the reader's typography settings.

---

## 7. The Reading tab: progress, stats and recaps

### Continue Reading

- One row per **story**, not per chapter, newest first, with cover, chapter, page progress and time since you last read.
- **Up next.** Once a chapter is finished, the row points to the next chapter.
- Finished stories move to a collapsed **Finished** section. Swipe a row away to remove it, which keeps your page positions.

### Reading calendar and stats

- A month calendar where each day you read shows that day's **cover**, with "+N" when you read several titles.
- Tap a day to see each title read that day: pages, words, chapters, and how far you got (e.g. `12% → 26%`).
- Month totals: days, pages, words and titles. Also your current **streak**.
- Tracking only counts real reading:
  - forward page turns count;
  - big jumps, going back, and chapter-list jumps don't;
  - rereads of finished books are counted separately.

### Recap

The **Recap** button opens three choices:

- **Monthly:** the month's four cards lie face down and you tap one to draw it. It lifts, turns over in 3D and grows to be read. Drag across it to tilt it in 3D. The cards are:
  - favorite story;
  - biggest reading day;
  - a **new personal record** (or your best effort);
  - fastest chapter.

  Cards you've turned stay face up. Arrows switch between months; it opens on the last full month.
- **Yearly:** shown, but locked as "In progress".
- **All Stats:** every statistic Paper tracks, visible or hidden, as face-down cards to flip, in ten sections:
  - reading volume;
  - time and pace;
  - habits (busiest hour and weekday, reader persona);
  - streaks;
  - stories;
  - highlights and bookmarks;
  - display and environment;
  - focus;
  - personal records;
  - library totals.

  You can view All time, This year or This month, and flipped cards stay flipped.

The recap cards are the **Celestial cards** deck: 27 bundled 3D card models (`app/src/main/assets/recap/cards/*.glb`), from *The Moon* to *Gravitational Waves*. Face down, each card shows its celestial art. Turned up, it shows its cream side with the stat written on it. Replacing or adding `.glb` files changes the deck.

**Personal records** are measured with rolling windows as you read:
- most words or pages in a minute, and in an hour;
- most chapters in one sitting;
- longest undisturbed stretch;
- earliest and latest reading;
- most titles in a day;
- longest streak.

A month's record is **new** when it beats every earlier day.

---

## 8. Settings

Settings has four groups:

1. **Appearance & Library:**
   - theme;
   - library layout (Bookshelf / Covers);
   - library sort;
   - bookshelf style and color;
   - multiple bookshelves;
   - full-color covers (the default is an e-ink treatment with ordered dithering);
   - covers and outer screen.
2. **Reading:**
   - page-turning defaults;
   - Books & PDF typography;
   - Comics & Manga page display and enhancement;
   - Display & Comfort (Keep Screen Awake, Night Light).
3. **Servers & Sync:** Paper Media Server (connection, live status, backup) and More Servers.
4. **Storage & Reports:** Book Folder, Manage Downloads, and Flagged Chapters (with an Excel export).

Loading anywhere in the app shows Paper's animated **book loader**, a small book turning its pages, including on pull-to-refresh.

---

## 9. Screens, foldables and tablets

Paper is built for foldables first and checked across sizes:

- Fold inner screen
- Fold cover screen
- small and regular phones
- phones in landscape
- tablets in portrait and landscape

The layout adapts to each:

- **Foldables:** two-page spreads and two-column EPUB when unfolded, side-by-side bookcases, the outer-screen cover, and camera-safe EPUB text.
- **Narrow screens:** the Library header gives the search field its own row.
- **Short landscape screens:** the tabs move to a side rail, the calendar keeps tappable days, and recap cards size to the height.
- **Reduced motion:** the system "Remove animations" setting skips the 3D flights and openings.

---

## 10. Privacy and data

- No accounts, no ads, no analytics. Paper talks only to the servers you add and to the cover providers (Open Library, MangaDex, AniList), and the cover lookup can be turned off.
- Server tokens and passwords are encrypted with the Android Keystore.
- Only HTTPS connections are allowed.
- Imports are guarded against malicious archives (Zip Slip, zip bombs).
- Your library, reading history and stats stay on the device, in a Room database (schemas in `app/schemas/`).

---

## 11. Building the app

Requirements: Android Studio (or the Android SDK with JDK 17+). The Gradle wrapper is included.

```bash
./gradlew :app:assembleDebug                         # build
./gradlew :app:testDebugUnitTest --max-workers=4     # unit tests
adb install -r app/build/outputs/apk/debug/app-debug.apk   # install, keeping the app's data
```

**Default server for your builds (optional).** Copy `paper.local.properties.example` to `paper.local.properties`, which is git-ignored, and set `paper.serverUrl` and `paper.serverToken`. A fresh install then connects on its own. The same values can come from the environment variables `PAPER_SERVER_URL` / `PAPER_SERVER_TOKEN`.

**Careful with device tests.** `connectedAndroidTest` normally uninstalls the app when it finishes, which erases the library on a real phone. `gradle.properties` sets `android.injected.androidTest.leaveApksInstalledAfterRun=true` to prevent that. Keep it.

**Sideloading.** The Paper folder needs "All files access" (`MANAGE_EXTERNAL_STORAGE`). This is fine for sideloaded builds, but restricted on Google Play.

---

## 12. Project layout

```
app/src/main/java/com/paper/reader/
├── PaperAppShell.kt, MainActivity.kt, AppContainer.kt   app shell, navigation, dependencies
├── core/
│   ├── database/   Room entities, DAOs, migrations
│   ├── domain/     library, shelf building, sync, downloads, reading log, stats, recap, records
│   ├── network/    Paper media server client
│   ├── sources/    Komga, Kavita, OPDS, Jellyfin/Emby, Plex, Audiobookshelf, WebDAV connectors
│   ├── storage/    imports, Paper folder, covers, caches, snapshots
│   ├── covers/     online cover lookup (Open Library, MangaDex, AniList)
│   ├── convert/    PDF → EPUB (PdfBox, ML Kit OCR, EPUB writer)
│   ├── settings/   preferences, encrypted tokens
│   └── ui/         theme, palette, buttons, book loader, shared components
├── feature/
│   ├── shelf/      bookshelf, covers grid, pull-out and opening, dividers, 3D models, bookcase styles
│   ├── reading/    Reading tab, calendar, stats, bookmarks
│   ├── recap/      Monthly and All Stats recaps, celestial cards
│   ├── contents/   manga Contents screen
│   ├── series/     local series editor
│   ├── server/     server browser
│   └── settings/   Settings, downloads, flagged chapters, server accounts
└── reader/
    ├── common/     reader host, page turning, zoom, spreads, boundaries, outer screen
    ├── comic/      comic/manga/webtoon reader, enhancement, bubble magnifier
    ├── epub/       native EPUB reader, highlights, camera-safe layout
    ├── pdf/        PDF reader
    └── text/       text reader
```

Tests are in `app/src/test` (JVM unit tests) and `app/src/androidTest` (on-device tests).

---

## 13. Future development

**Recaps**
- [ ] **Yearly recap:** unlock it with a yearly card deck (the data pipeline already exists).
- [ ] **Monthly shuffle animation:** gloved dealer hands shuffling and dealing the cards. A first version was shelved to be redesigned.
- [ ] Give more cards their own celestial art as the stat list grows (the 27 designs currently repeat in All Stats).
- [ ] Shareable recap images.

**Reading and the library**
- [ ] Larger calendar days on portrait phones (currently about 35 dp, kept compact so Continue Reading sits higher).
- [ ] Carry streamed (not downloaded) reading progress across server renames.
- [ ] Refresh the pulled-out panel's "Server only" status straight after a download.
- [ ] Genres from EPUB `dc:subject` and from server metadata, not only keywords.
- [ ] Allow a PDF or EPUB from the Books library to be retagged as manga and read right to left.
- [ ] MOBI, AZW3 and CBR support.

**Comics and manga**
- [ ] Speech-bubble magnifier: white-on-black caption strips, bubbles that open into a white gutter, and bubbles holding only "……".
- [ ] Export conversions for e-readers (KCC-style comic output).
- [ ] Skip Stretch for pages far from the screen's shape (sliced webtoons opened as pages).

**Servers**
- [ ] Test every added-server connector against real servers (built from each project's documentation and recorded API shapes): Kavita OPDS across versions, Jellyfin 10.10+ authentication, Plex photo albums.
- [ ] Include added servers in Save / Restore Backup.
- [ ] Per-library include/exclude for added servers.
- [ ] Use Komga's reading direction (WEBTOON) for page layout.
- [ ] Calibre Digest authentication (only Basic today).
- [ ] Decide whether to allow plain-HTTP servers on a local network (HTTPS only today).

**Foldables and devices**
- [ ] Confirm the outer-screen cover's behavior after folding and unfolding, and whether a system consent prompt appears.
- [ ] Larger touch targets for a few small text links and chips. They work today through Android's touch expansion.
