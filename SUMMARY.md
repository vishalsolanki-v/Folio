# Folio: summary and plan

_Written on 15 December 2026, on branch `feat/offline-tools` (not released yet)._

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
- **No new library unless it is needed.** None was added. Merging PDFs waits because it needs one.
- **Don't guess facts that can hurt someone.** Websites disagree about exam photo limits, and we couldn't reach an
  official notice. The buttons name sizes, not exams, because a wrong limit could get a form rejected.
- **Test on a real phone.** That found problems the computer could not: Word files covering the Back button, renaming
  locking Folio out of a file, and a Downloads service that says it deleted a file and doesn't.
- **Review each feature with fresh eyes before committing it.** Reviews found, among others, a damaged PDF that could
  freeze every PDF in Folio, and a rename that lost the reader's place.
- **Small, separate commits,** so fixes can be released without waiting for features.

The reasons behind each technical choice are in [docs/decisions.md](docs/decisions.md).

## What is done

15 commits after 1.0.1. At the last check, 145 unit tests and 84 tests on a real phone (a OnePlus) passed.

**New tools** (Home → Tools, or the More menu of an open file)

| Tool | What it does |
|---|---|
| Photo and signature for forms | Crops to exact pixels and lands inside the KB limits |
| Resize and convert pictures | Up to 50 at once, to JPG, PNG or WebP, with an optional KB limit. Removes the location |
| Pictures to PDF | Up to 100 pictures, dragged into order |
| PDF to pictures | All pages or some, at 150 or 300 dpi |

**Better reading**

- PDF bookmarks with names, and the book's own chapter list
- PDFs and slides reopen where you left off
- Trimmed PDF margins, and tighter Word and Markdown spacing
- A setting for how much space private copies may use, from 100 MB to 2 GB

**Fixes for people on 1.0.1**

- Word files and web pages could cover the Back button and menu
- Renaming a file could lock Folio out of it
- Opening a file again from WhatsApp could weaken access to a saved one

Details are in [CHANGELOG.md](CHANGELOG.md).

## What is pending

**Before the next release**

- [ ] Choose what goes in. The three fixes can ship alone as 1.0.2. With the tools it should be called 1.1.0.
- [ ] Merge to `main`, then sign with the release key, which is kept on another computer.
- [ ] Upgrade a phone from the real 1.0.1 and check that Recents survive. The database changes for the first time. The
      upgrade has an automatic test, but a signed build should be checked too.
- [ ] **Correct the [privacy policy](docs/privacy-policy.md) and the README.** Both say "Clear recents and copies"
      deletes everything Folio keeps. With this release it keeps bookmarks, so that would no longer be true. They should
      also say that bookmarks and last pages are stored on the phone.
- [ ] Update the README's feature list and the screenshots.
- [ ] Test on Android 8 or 9. Saving pictures works differently there and has not been tried.
- [ ] Bring down PDF memory use: about 360 MB after very fast scrolling, against our own target of 250 MB.

**Features**

1. Extract, split and delete PDF pages (next)
2. Crop and rotate one picture in the resize tool
3. Merge and compress PDFs (a library has to be chosen first)
4. Fill and sign PDF forms
5. Read aloud, with the phone's own offline voices
6. Buttons named after exams, once we have the official notices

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
- **First screenshots:** the form photo tool, a PDF book with bookmarks, a Word file, the Tools list, and Android's own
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

1. Release the fixes, or everything as 1.1.0.
2. Open the Play account and start the 14-day closed test. Nothing else has a fixed waiting time.
3. During the test, finish extract, split and delete pages, and prepare the listing.
4. Publish, with the form photo tool as the headline.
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
