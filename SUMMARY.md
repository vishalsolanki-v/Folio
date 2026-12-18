# Folio: summary and plan

_Started on 15 December 2026, last updated on 17 December 2026. Everything here is on the branch `feat/offline-tools` and
will be version 1.1.0. It is not released yet._

Folio is a free Android app that opens almost any file, offline, with no ads, no account and no permissions. This
page explains why the current round of work started, what it made, what is left, and how Folio can find its users.

## Why we started

1. **Documents wasted space.** PDFs showed wide blank margins and small text. Word and Markdown had uneven gaps.
2. **Folio could only show files.** People also need to resize a photo, make a PDF or save a page, and they were leaving
   Folio for sites and apps like iLovePDF to do it.
3. **Nobody was finding it.** On the day this was written, the two releases had 74 downloads together (54 for 1.0.0
   and 20 for 1.0.1).

### What people complain about

We collected about 1,800 Play Store reviews of 9 popular file, PDF and photo apps and studied the ones with 1 to 3
stars. The counts are keyword matches in the reviews Google shows first, so they are a guide, not exact statistics.

| Complaint | Example |
|---|---|
| Ads before a file even opens | All Document Reader: 16 of 27 low reviews |
| Surprise charges after a trial | WPS Office: 204 of 232 low reviews mention payment |
| A paywall at the save step, and then the work is lost | iLovePDF: payment comes up in 56 of 111 |
| Free features that became paid | Xodo: 38 of 94 mention payment |
| Photo resizers full of ads | Photo & Picture Resizer: 40 of 77 |

Folio already had no ads and no charges. What it lacked was the tools.

## How we decided

- **Build what people are angry about, not what is fashionable.** AI summaries and PDF to Word were left out. Offline
  results would be poor, and reviews complain about AI getting in the way.
- **Start with forms.** Exam and job sites ask for a photo of an exact size, such as 200 × 230 pixels and 20 to 50 KB.
  The apps that do this are full of ads, so that tool came first.
- **Keep every promise.** No internet, no permissions, no tracking, no watermark. Originals are never changed: every
  tool makes a new file.
- **No new library unless it is needed.** None was added, not even for the scanner or the widgets. Merging PDFs waits
  because it needs one.
- **Don't guess facts that can hurt someone.** Websites disagree about exam photo limits, and we couldn't reach an
  official notice. The buttons name sizes, not exams, because a wrong limit could get a form rejected.
- **Test on a real phone.** That found problems the computer could not: Word files covering the Back button, renaming
  locking Folio out of a file, and a Downloads service that says it deleted a file and doesn't.
- **Review each feature with fresh eyes before committing it.** Reviews found, among others, a damaged PDF that could
  freeze every PDF in Folio, and a rename that lost the reader's place.
- **Small, separate commits,** so fixes can be released without waiting for features.

The reasons behind each technical choice are in [docs/decisions.md](docs/decisions.md).

## What is done

Version 1.1.0 is nearly ready. At the last check, 225 unit tests passed, and so did 128 tests on a real phone with
Android 10 (a Xiaomi). Four independent code reviews found nothing that blocks the release. An update from 1.0.1 was
rehearsed on a OnePlus with Android 15: Recents, pins, private copies, the theme and an unsaved edit all survived.

**Tools** (Home → Tools, or the More menu of an open file)

| Tool | What it does |
|---|---|
| Scan a document | Photographs paper with the phone's own camera app, straightens it, removes shadows, makes one PDF |
| Photo and signature for forms | Crops to exact pixels and lands inside the KB limits |
| Resize and convert pictures | Up to 50 at once, to JPG, PNG or WebP, with an optional KB limit. Crops and rotates. Removes the location |
| Pictures to PDF | Up to 100 pictures, dragged into order |
| PDF to pictures | All pages or some, at 150 or 300 dpi |
| PDF pages | Extract, delete or split. Takes out what a deleted page leaves hidden in the file |

**Reading:** PDF bookmarks with names, the book's chapter list, files that reopen where you left off, trimmed PDF margins,
and tighter Word and Markdown spacing.

**Home screen:** a Continue reading widget, a Quick tools widget with the tools you choose (both as small as an app icon),
shortcuts behind the Folio icon, and a short welcome guide.

**Settings:** how much space private copies may use, the widgets, and hiding file names in them.

**Fixes for people on 1.0.1:** Word files and web pages covering the Back button, renaming that locked Folio out of a
file, a second copy from WhatsApp weakening a saved one, lost private copies, and squeezed buttons on error screens.

### Every change, by commit

In the order they were made, after 1.0.1 (`84aa291`). "On 1.0.1" says whether the commit can be cherry-picked onto the
released version by itself. The first seven marked "yes" or "after" were also put together on 1.0.1: they build and pass
their unit tests, so they could go out as a release with fixes only.

| Commit | Change | Kind | On 1.0.1 |
|---|---|---|---|
| `8facb38` | Word and web pages stay inside their own area | Fix | yes |
| `aaa9308` | No lost access after a rename or a duplicate open | Fix | yes |
| `b2951c7` | PDF: blank margins trimmed, page number steps aside | Better | yes |
| `9a02b01` | Word and Markdown: tighter, even spacing | Better | yes |
| `5f966cb` | Debug builds install beside the released app | Build | yes |
| `c3e5103` | Choose how much space private copies use | New | after `aaa9308` |
| `8022776` | Photo and signature for forms | New tool | yes |
| `6ce8e5e` | Changelog and decisions | Docs | |
| `5502702` | PDF: pages measured ahead of the reader, Go to page in the menu | Fix | |
| `d50f04d` | A failed private copy keeps the earlier one | Fix | yes |
| `bec86cb` | Form photos: double taps and narrow KB ranges | Fix | |
| `3a7c76c` | Resize and convert pictures | New tool | |
| `0aa991f` | Pictures to PDF | New tool | |
| `4fc08db` | PDF to pictures | New tool | |
| `5f5d4f5` | Bookmarks, contents, continue reading. Database version 2 | New | |
| `fca2787` | This summary | Docs | |
| `3dc091b` | PDF pages: extract, delete, split | New tool | |
| `1cdd70a` | Privacy policy and README match the app | Docs | |
| `7aa08e2` | Crop and rotate in the resize tool | New | |
| `a6f56a3` | Full changelog | Docs | |
| `68a7bcf` | Widgets, icon shortcuts, welcome guide. Database version 3 | New | |
| `6aaadc8` | Widgets as small as an icon, with chosen tools | New | |
| `8ff6391` | Scan a document | New tool | |
| `15b8d59` | Buttons on error screens no longer squeeze each other | Fix | yes, except its changelog line |
| `2af941d` | Version 1.1.0: release notes, screenshots, this summary, release helper | Release | |
| latest | Fixes from the full review and the tests on Android 10 | Fix | |

Where to look for what:

- **What changed for people using Folio:** [CHANGELOG.md](CHANGELOG.md)
- **Why it was built that way:** [docs/decisions.md](docs/decisions.md)
- **How to release it:** [docs/release.md](docs/release.md) and [docs/RELEASE_CHECKLIST.md](docs/RELEASE_CHECKLIST.md)

## What is pending

**Before 1.1.0 goes out**

- [x] Choose what goes in: everything, as 1.1.0.
- [x] Version number, release notes, README text and screenshots, privacy policy.
- [x] Rehearse the update from 1.0.1, with both versions signed by the same test key.
- [ ] Scan real paper. The scanner has only seen generated photos: the right page in 543 of 553.
- [x] Review everything once more and test on an older, slower phone (Android 10). About 30 problems were found and fixed,
      most of them in 1.0.1 too; the changelog lists them.
- [x] Use every tool by hand on that phone, with light theme, widgets and the real camera, and measure its speed: Folio
      starts in about 0.8 seconds and scrolls smoothly.
- [ ] Listen to it with TalkBack. What it says was checked, but not with the screen reader on.
- [ ] Test on Android 8 or 9. Saving pictures works differently there and has not been tried.
- [ ] Bring down PDF memory use: about 360 MB after very fast scrolling, against our own target of 250 MB.
- [ ] Merge to `main`, then sign with the release key, which is kept on another computer.
- [ ] Update a phone from the real, signed 1.0.1.

**Ideas for later**

1. Fill and sign PDF forms: **built for 1.2.0** on the branch `feat/fill-sign`, with a 15 MB app (from 25 MB). Not
   merged; waits for 1.1.0 to go out first.
2. Merge, compress and password-protect PDFs (a library has to be chosen first)
3. Hindi
4. Read aloud, with the phone's own offline voices
5. Buttons named after exams, once we have the official notices

A second look at the Play Store on 16 December, at about 130 apps, found the loudest complaints about document scanners:
page limits, watermarks and uploads. That is why the scanner went into 1.1.0.

Older quality work, such as accessibility and Excel details, is in [docs/ROADMAP.md](docs/ROADMAP.md).

## How Folio finds its users

### Who it is for

| Who | What they need | What we show them |
|---|---|---|
| People filling in exam and job forms | A photo of an exact size, today | "Exact pixels and KB. No ads." |
| Students with PDF books | Bookmarks, chapters, the last page | "Your book opens where you stopped." |
| Anyone who gets files on WhatsApp | One app that just opens them | "Opens PDF, Word, Excel and ZIP. Offline." |
| People who care about privacy | Proof, not promises | "No internet permission. Check it yourself." |

"Offline and no ads" is not unique: PDF Plain and Simple and PDF Toolkit say something similar. Folio's difference is
**almost every file type, plus the tools, with no permissions at all**. Start with the first group. Their need is
urgent and easy to show in one picture.

### Step 1: get on the Play Store

This matters more than any feature. These people search on Play, and installing Folio today means tapping through
several security warnings.

- **Cost:** a one-time fee of US$25.
- **Test first:** a new personal account needs at least 12 testers who stay in a closed test for 14 days without a
  break. Invite more than 12, because anyone who leaves early doesn't count.
- **A rule for APK downloads too:** Google is starting to block new installs of apps from unverified developers. It
  began on 30 September 2026 in Brazil, Indonesia, Singapore and Thailand, and goes worldwide from 2027. We found no
  date for India. A verified Play account covers this.
- **Keep the same signing key.** If Play signs with another key, people who installed the APK can't update from Play.

### Step 2: a listing that answers the search

- **Name:** `Folio: PDF reader, file opener`
- **Short description** (80 characters at most): `Open PDF, Word and more offline. Resize photos, make PDFs. No ads, no account.`
- **First screenshots:** the form photo tool, the scanner, a PDF book with bookmarks, a Word file, the Tools list, and Android's own
  page showing "No permissions requested".
- **No ranking claims** such as "best" or "#1". Google doesn't allow them.
- **Test it:** Play can compare two versions of a listing for free.

### Step 3: be found outside the store

- **One helpful page per problem** on the Folio website: "Make a photo between 20 and 50 KB", "Resize a signature",
  "Turn photos into a PDF without uploading them". Each shows the steps and links to the app. Check how often people
  search for each one before writing it. We haven't measured that yet.
- **Short videos** of 20 to 30 seconds, one job each, in Hindi and English.
- **Time it** for when large exams open their forms.
- **Show it where people ask:** student groups, Android and privacy communities. Follow each group's rules, say that
  you made the app, and answer questions instead of only posting links.

### Step 4: let users bring users

- A "Share Folio" row and a "Rate Folio" row in Settings. Both only open another app, so Folio stays offline.
- Ask for a rating only after a tool has worked, at most once, and never while someone is reading.
- Reply to every review, and turn repeated complaints into the next fix.
- **Hindi.** The first group is in India, and Folio is English only. This needs the app's text moved into translation
  files first.

### Other app stores

- **IzzyOnDroid: not possible.** The roadmap names it, but its rules reject apps with AI-written code, and parts of
  Folio were written with an AI assistant. We should not hide that or apply anyway.
- **F-Droid:** read its current rules on this, and on ready-made PDF components, before spending time on it.
- **GitHub and Obtainium:** keep both. They suit the privacy group.

### How we will know it works

Folio collects nothing, so we use what the stores already count: Play installs, uninstalls and ratings, GitHub
downloads, and feedback emails. These targets are guesses to aim at, and should be reset after the first month:

| When | Aim |
|---|---|
| Closed test | 20 testers, and no crash left unfixed |
| One month on Play | 500 installs, a rating of 4.3 or more |
| Three months | 5,000 installs, and at least one search term that brings people every day |

### Money

Nothing is planned. Ads, tracking, watermarks and paying to save are ruled out, because they are exactly what people
are escaping from. If Folio needs income later, the fair choices are donations or a one-time price for a new, large
feature. Nothing that is free today should become paid.

## What to do next, in order

1. Release 1.1.0.
2. Open the Play account and start the 14-day closed test. Nothing else has a fixed waiting time.
3. During the test, prepare the listing.
4. Publish, with the form photo tool and the scanner as the headlines.
5. Put up the first three help pages and the first video.
6. Read every review for a month, then choose the next feature from what people ask for.

## Sources

- Reviews read on 15 December 2026: [All Document Reader](https://play.google.com/store/apps/details?id=alldocumentreader.office.viewer.filereader),
  [WPS Office](https://play.google.com/store/apps/details?id=cn.wps.moffice_eng),
  [iLovePDF](https://play.google.com/store/apps/details?id=com.ilovepdf.www),
  [Xodo](https://play.google.com/store/apps/details?id=com.xodo.pdf.reader),
  [Photo & Picture Resizer](https://play.google.com/store/apps/details?id=com.simplemobilephotoresizer)
- Google Play: [closed test rule](https://support.google.com/googleplay/android-developer/answer/14151465),
  [registration fee](https://support.google.com/googleplay/android-developer/answer/6112435),
  [listing advice](https://support.google.com/googleplay/android-developer/answer/13393723)
- [Android developer verification](https://developer.android.com/developer-verification) and its
  [rollout](https://android-developers.googleblog.com/2026/03/android-developer-verification-rolling-out-to-all-developers.html)
- [IzzyOnDroid's rules for apps](https://izzyondroid.org/docs/general/AppInclusionPolicy/)
