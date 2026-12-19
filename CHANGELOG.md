# Changelog

What changed in each Folio release. The newest is at the top. Each entry is also the text of its
[GitHub release](https://github.com/vishalsolanki-v/Folio/releases).

## 1.2.0 (19 December 2026)

Fill in and sign PDFs on your phone, and a much smaller app. 1.1.0 was never released on its own, so this update also
brings everything listed under 1.1.0 below. Install it over 1.0.1: your Recents, pins, folders and settings stay.

### New

- **Fill in and sign a PDF.** Type into a form's own boxes: tap a blue box, or open the list of boxes. Tick boxes, pick
  from lists, and add text, ticks, today's date and your signature anywhere on any PDF, also on scanned forms without
  boxes. Pinch to zoom, drag things into place, make them bigger or smaller, and undo. Sign with your finger, or take
  your signature from a photo of it on paper, in black or blue. Folio can remember it, only on your phone; Settings can
  forget it. You get a new PDF, and the original stays as it is. A locked PDF keeps its password.
  - Hindi and other scripts are written correctly. Where a form's box can't hold them, the text goes on the page over
    the box, and Folio tells you.
  - A PDF that already has a digital signature shows that signature as changed after you add to it. Folio says so
    before you start.
  - Your signature is a picture of your signature, as in other free apps. It is not a certificate-based digital
    signature, which some government and company websites ask for.

### Changed

- **Folio is 40% smaller: about 15 MB instead of 25 MB.** It now carries only what phones use: the parts for Intel
  processors, used by computer emulators, and conversion tables for old Chinese, Japanese and Korean text encodings that
  Folio never used are left out.

## 1.1.0 (not released on its own; included in 1.2.0)

Folio can now do everyday jobs with your files, not only open them: six offline tools for pictures and PDFs, plus
bookmarks, continue reading and home screen widgets. Still no permissions, no internet and nothing collected. Every tool
makes a new file and leaves the original as it is. Install it over 1.0.1: your Recents, pins, folders and settings stay.

### New tools

Open them from **Tools** on the home screen, or from the More menu of an open picture or PDF.

- **Scan a document:** photograph paper with your phone's own camera app and get one clean PDF, up to 100 pages. Folio
  finds the edges, straightens the page and takes out shadows; you can move the corners, rotate, reorder and choose
  Clean, Black and white or Photo. No watermark, nothing uploaded, and still no camera permission.
- **Photo and signature for forms:** crop to a form's exact pixels and get a JPG inside its KB limits. There are buttons
  for common sizes, or type your own. Check the numbers against your form, because limits change.
- **Resize and convert pictures:** up to 50 at once, to JPG, PNG or WebP, smaller in pixels or under a KB limit. Crop
  any of them, freely or to a shape such as square or 4:3, rotate it, and pinch to zoom for an exact crop. File names
  and dates stay, and location is left out. Results go to Pictures/Folio.
- **Pictures to PDF:** up to 100 photos or scans in one PDF, in the order you drag them. A4, Letter or the picture's own
  shape, with no margin unless you want one.
- **PDF to pictures:** save all pages or some ("1-3, 7") as JPG or PNG, at 150 or 300 dpi, into Pictures/Folio.
- **PDF pages:** extract the pages you need, delete the ones you don't, or split a PDF into smaller ones. Tap pages or
  type "1-3, 7". Text stays text, and a password stays. Folio also takes out what a deleted page usually leaves hidden
  in a file, such as what was typed into its form fields, its chapter title and its pictures. If it can't check a PDF
  fully, it tells you.

### New in reading

- **Bookmarks in PDFs:** tap the bookmark button to mark a page, and name, open or remove your marks from the list. A
  book's own chapters are listed next to them. Bookmarks belong to the file's content, so they stay when you rename or
  move it, or get it again.
- **PDFs and slides open where you left off,** with a button back to page 1.
- **Go to page** is now in the More menu of a PDF.

### New on the home screen

- **Continue reading widget:** your last PDF or presentation, the page you are on and how far that is. One tap opens it
  there. You can hide the file's name, and it isn't offered for the lock screen.
- **Quick tools widget:** the tools you use most, one tap away. Choose which ones when you add it, even just one, and
  add a second widget for others.
- Both widgets can be made as small as an app icon, and show as much as fits.
- **Hold the Folio icon** for four of the tools, and for Continue reading once there is something to continue.
- **A short welcome guide** when you first open Folio. Skip it whenever you like, or try a tool straight from it. It is
  shown once after this update too, and stays in Settings → About.

### New in settings

- **Home screen:** add either widget from here, if your home screen app allows it, change the tools on one you have, and
  hide file names in widgets.
- **Choose how much space copies use** (Settings → Storage), from 100 MB to 2 GB. A single file may now take a quarter
  of that, which is 75 MB unless you change it (it was 25 MB), so bigger files from WhatsApp or email stay in Recents
  too. Folio stops keeping copies while your phone has less than 500 MB free.

### Fixed

- On Android 10 and older, the keyboard covered what you typed low in the text editor, and the Open button under a
  PDF's password.
- **Word files and web pages no longer hide the top bar.** On some phones the page was painted over Back, Search and the
  menu.
- **Renaming can no longer lock Folio out of a file.** From Android 12, renaming a single file in the phone's storage
  takes away the app's access to it, so the file stopped opening from Recents. Folio now tells you to add the file's
  folder first, and renames it from there with access kept. On older Android it keeps access directly.
- **Opening a file again from another app no longer weakens a saved one.** If a file you picked or pinned arrived again
  from WhatsApp or email, Folio could lose its lasting access to it. The saved one now stays.
- **A private copy is no longer lost when a newer one can't be made,** for example because the phone is full.
- **Files you open and close straight away are always listed in Recents.**
- **A PDF you leave while it is still opening no longer stays in memory.**
- **Buttons on the "This file looks damaged" screen** no longer squeeze each other.
- **A photo that didn't finish downloading no longer closes Folio.** It shows the part that is there and says the rest
  is missing.
- **Zoomed into a PDF, you can reach the very top and bottom,** and search takes you to the word instead of past it. A
  phrase that goes on in the next line is found too.
- **Huge files no longer freeze Folio:** data files with everything in one line, very long Markdown, and ZIP files that
  unpack to gigabytes. Large spreadsheets show their first rows at once and load the rest behind them.
- **Hindi and other text is no longer garbled by one bad character.** When Folio can't tell how an old file was saved,
  it says so.
- **The editor** no longer asks to discard changes you have just saved, offers an outdated draft after saving, or closes
  after a later save. If a save stops halfway it tells you, so you can save a copy.
- **Web links in Markdown ask first,** and show the address they really go to.
- **Sharing the same file twice to Folio,** or a ZIP with two files of one name, no longer crashes it. A very large Word
  file or web page gets a message instead of closing the app.
- **Video** plays on when you turn the phone, and keeps the screen on while it plays but not after it has ended.
  Recordings saved as `.m4a` open as sound.
- **Recents never mixes up two different files** that share a name and size.
- **Xiaomi phones:** text on the selected button is readable in dark mode, and Android's own buttons stay visible over
  white pages.
- **Long Markdown files** open at once and scroll smoothly.
- **Screen readers** say which setting is on and which choice is selected, and can crop a form photo.
- **Small things:** a turned phone keeps your selection, buttons can be scrolled to when the screen is low, a double tap
  opens a file once, a folder's list is up to date when you return to it, and removing a folder asks first.

### Changed

- **PDF: "Trim margins"** (More menu, on by default) hides the blank printed margins so text is larger, and a half-empty
  page only takes the space it needs. Nothing on a page is cut off, and printing is unchanged.
- **PDF: the page number steps aside** two seconds after you stop scrolling, so it no longer covers text.
- **Word:** tighter spacing throughout, and tables no longer have an empty box beside them.
- **Markdown:** headings and paragraphs are spaced evenly.
- **"Clear recents and copies"** also forgets the pages you stopped at and empties the widget. Bookmarks and added
  folders stay.
- **Text shared to Folio** is deleted after a day, or at once with "Clear recents and copies". It used to stay.
- **Leaving a tool with unsaved results asks first.**
- **The privacy policy** now lists everything Folio remembers on your phone, and what clearing removes.

### Good to know

- Some phones, such as Xiaomi's, first ask whether Folio may add things to the home screen. If that is refused, Folio
  tells you how to add a widget by hand.
- The scanner may not find white paper on a white table. Set the corners yourself, or put something darker under the
  page.
- A new PDF made from some pages has no chapters or attachments, and some links inside it no longer work.
- A picture can be used only once in a PDF you make, and pages can be extracted but not put in a new order.
- If another app changes and saves a PDF, its content is different, so its bookmarks and last page don't carry over.
- Going back to 1.0.1 means uninstalling first, which clears Recents, bookmarks and settings.

### For developers

- The database is now version 3. It adds the tables `bookmark` and `reading`, and two columns to `recent`; the migration
  has a test with real version 1 rows.
- Debug builds install next to the released app, as "Folio debug" (`online.vishalsolanki.folio.debug`), so tests can't
  touch a real install.
- Widgets use Android's own classes. Glance would bring in WorkManager, which adds permissions.
- No new library and no new permission. `pdfiumandroid-core`, already part of the PDF library, is now named as a
  dependency of its own.
- `tools/finish_release.py` checks a signed APK and fills in the README. [`SUMMARY.md`](https://github.com/vishalsolanki-v/Folio/blob/main/SUMMARY.md)
  lists every commit of this release.
- Pages are removed by PDFium. `PdfLeftovers` then cuts what they left behind and has PDFium save once more.
- Tests: 225 unit tests and 128 on a phone, including the scanner, widgets, page removal, crop maths, saving after
  leaving a screen, and Android closing the app behind the camera or the save dialog.

## 1.0.1 (25 November 2026)

A reliability update: crash fixes, and fixes for editor cases where edits could be lost or come back. No new
permissions, no network access, nothing collected. Install it over 1.0.0: your Recents, pins, folders and settings
stay.

### Fixed

- **Tall PDF pages no longer crash Folio.** A very long single page (a receipt, or a web page saved as one page)
  crashed the app in landscape. It now opens, slightly softer when zoomed.
- **Sharing text with a long title in Hindi, Chinese or another non-Latin script no longer crashes Folio.** Files
  with long non-Latin names received from WhatsApp or email now keep their private copy too, so they stay in Recents.
- **Links to files from other apps no longer crash the viewer.** Some apps send a plain file link instead of a
  shared file. Folio now opens these safely, and it never opens its own private files (such as drafts) for another
  app.
- **Discard now really discards.** After choosing Discard when leaving the editor, "You have unsaved changes from
  earlier" no longer comes back the next time you edit that file.
- **"Save copy" always saves what you typed.** If Android closed Folio in the background while the save screen was
  open, the copy could be empty or miss your edits. It now uses your latest draft.
- **Typing while a save is running is no longer lost.** Characters typed during a save now count as unsaved changes,
  so Folio asks before closing.
- **Choosing Save when leaving the editor no longer closes it later by surprise.** If that save didn't go through
  (for example, you went back to fix a JSON error), a later save keeps you in the editor.
- **Restoring a draft while the editor is still loading no longer loses it.** Restore and Discard on the "unsaved
  changes" banner wait until the editor is ready.

### Changed

- The release APK no longer carries Google's encrypted "dependency metadata" block. It was unreadable to users and
  served no purpose outside Google Play.
- The README now lists the signing-certificate fingerprint, so you can check that an update really comes from this
  project.

### For developers

- Release builds now fail if the release key (`keystore.properties`) is missing, instead of silently signing with
  the debug key. Use `-Pfolio.debugSignedRelease` for a local test build.
- New tests: PDF render size, long file names, opening `file://` links, shared text with long titles, and the editor
  draft, discard and save-copy edge cases.
- New project docs: [audit](docs/AUDIT.md), [roadmap](docs/ROADMAP.md), [test matrix](docs/TEST_MATRIX.md) and
  [release checklist](docs/RELEASE_CHECKLIST.md).

## 1.0.0 (1 November 2026)

First public release.

- Opens PDF, Word (`.docx`), Excel (`.xlsx`), CSV, PowerPoint (`.pptx`), text, Markdown, code, images, audio, video
  and ZIP files, offline.
- Edits text, Markdown, CSV, code and web pages, with drafts that survive a crash.
- Recents with search, filters, sort, pins and multi-select; folders you add yourself.
- Light, Dark and Black themes; Light, Sepia and Dark paper.
- No internet permission, no other permissions, no ads, no account, nothing collected.
