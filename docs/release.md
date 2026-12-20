# Releasing Folio

## Now: APK on GitHub Releases (sideloaded)

Folio ships as an APK from GitHub Releases, linked from https://www.vishalsolanki.online/apps/folio.
The application ID is `online.vishalsolanki.folio` (final).

**The signing key is the app's identity.** Without Play App Signing, every update must be signed with this exact key,
forever: a lost key means users must uninstall to update. Keep `folio-release.jks` and its passwords in two safe
places outside the repo (e.g. a password manager plus an offline drive). If Folio later goes to Play, upload this same
key to Play App Signing so existing installs keep updating.

Each release:
1. Bump `versionCode` (+1) and `versionName` in `app/build.gradle.kts`.
2. `./gradlew testDebugUnitTest lintDebug`, then commit everything and push. The release APK is built from that
   commit, never from a working tree (see "Reproducible builds" below).
3. Build the signed APK from a clean clone, with Eclipse Temurin 21 (below) →
   `app/build/outputs/apk/release/app-release.apk`, signed with the release key from `keystore.properties`.
4. Check that F-Droid will be able to reproduce it (below).
5. `python tools/finish_release.py app/build/outputs/apk/release/app-release.apk "<day month year>"` checks the APK (signer,
   version, permissions, alignment), makes `Folio-<version>.apk`, and puts version, date, size and SHA-256 into the
   README and the date into the changelog. Run it from the main checkout on the clone's APK, then commit those two files.
6. GitHub: new release tagged `v<version>` **on the commit the APK was built from** (not the README commit after it: the
   APK records its commit, and F-Droid builds the tag), attach the APK, paste the changelog and the SHA-256.
7. F-Droid picks up the new tag on its own (see "F-Droid" below).
8. Portfolio repo `src/data/apps.ts`: `version`, `size`, `sha256`, `released`, and a new `changelog` entry on top.
   The site's update notice ("Check for updates" in the app) compares against `version`.

## Reproducible builds

F-Droid rebuilds each release from source and, if its unsigned APK matches ours byte for byte apart from the signature,
publishes **our** signed APK. Then F-Droid and GitHub installs can update each other. A release can only be reproduced
if it is built exactly like this:

- **JDK: Eclipse Temurin 21** (`D:\Android\jdk\jdk-21.0.13.1+2`, set as `JAVA_HOME` by `D:\Android\env.sh`).
  `gradle/gradle-daemon-jvm.properties` asks for JDK 21, the default on F-Droid's build server. Never the JDK bundled
  with Android Studio: it compresses files differently. In Android Studio, set Settings → Build Tools → Gradle →
  Gradle JDK to the Temurin folder if it complains.
- **From a clean clone of a pushed commit.** The APK records the commit (`META-INF/version-control-info.textproto`), and
  untracked files under `app/src` would be compiled in. Clone next to the repo so `keystore.properties`' relative
  `storeFile=../keys/...` still finds the key.
- **On the command line**, without caches:

```
source /d/Android/env.sh
cd "D:/code/Document App"
git clone Folio folio-<version> && cd folio-<version> && git checkout <commit>
cp ../Folio/keystore.properties .
./gradlew clean assembleRelease --no-build-cache --no-configuration-cache --no-daemon
```

**Check it reproduces** (what F-Droid's build server will do): build the same commit again, unsigned, in a second clean
clone, and copy the signature across. `-Pfolio.unsignedRelease` builds without a key and without signing.

```
cd "D:/code/Document App"
git clone Folio folio-<version>-check && cd folio-<version>-check && git checkout <commit>
./gradlew clean assembleRelease -Pfolio.unsignedRelease --no-build-cache --no-configuration-cache --no-daemon
/d/Android/rbenv/Scripts/apksigcopier copy ../folio-<version>/app/build/outputs/apk/release/app-release.apk \
    app/build/outputs/apk/release/app-release-unsigned.apk copied.apk
cmp copied.apk ../folio-<version>/app/build/outputs/apk/release/app-release.apk && echo reproducible
```

`apksigcopier` is installed in `D:\Android\rbenv` (`pip install apksigcopier` in a venv). Copying our signature onto
the unsigned build must give back the signed APK byte for byte. (`apksigcopier compare` does the same check but can't
find `apksigner.bat` on Windows.) If `cmp` reports a difference, don't publish: compare the two APKs' entries (for
example `unzip -lv` on both) to find what changed. Delete both clones afterwards.

Checked on commit `be3348b` (1.2.0 plus this setup): two clean clones at different paths, with separate Gradle caches
and different worker counts, gave the same unsigned APK, baseline profile included. A Linux build (WSL Ubuntu, Temurin 21) gave the same
SHA-256 as the Windows builds: `7e1b8e0b…2d35`.
Native libraries are packaged as the libraries ship them (`keepDebugSymbols`), so no NDK is involved.

## F-Droid

Recipe: `metadata/online.vishalsolanki.folio.yml` in fdroiddata (MR !63289). It builds the tag's commit with
`-Pfolio.unsignedRelease` and checks it against `Folio-<version>.apk` from the GitHub release:

```yaml
Binaries: https://github.com/vishalsolanki-v/Folio/releases/download/v%v/Folio-%v.apk

Builds:
  - versionName: <version>
    versionCode: <versionCode>
    commit: <full commit hash of the tag>
    subdir: app
    gradle:
      - yes
    gradleprops:
      - folio.unsignedRelease

AllowedAPKSigningKeys: 19bf74536960acb7421491ba83096bf9f68ac68ea7ad5547810c557c328fe218
```

With `AllowedAPKSigningKeys`, F-Droid only ever publishes our signed APK: a release that doesn't reproduce is simply
not published there. F-Droid's bot adds new versions from tags on its own, so the APK must be on the GitHub release,
named exactly `Folio-<version>.apk`, when the tag appears.

Obtainium users get the update from the GitHub release automatically.

Google's developer verification reaches India in 2027: before then, verify a developer account so sideloaded
installs keep working without extra steps.

## Later: Google Play

Everything below is a draft for the owner to review. Nothing has been uploaded.

## 1. Decide before the first upload (can't be changed later)

- **Application ID.** Settled: `online.vishalsolanki.folio` (the Kotlin namespace stays `com.folio.app`).
- **Developer account type.** Personal accounts created after November 2023 must run a closed test with at least
  12 testers for 14 days before production. Organisation accounts are exempt.

## 2. Upload key (do this yourself; Folio never needs it in git)

1. Create a key once (keep the file and passwords somewhere safe, outside the repo):
   `keytool -genkeypair -v -keystore folio-upload.jks -keyalg RSA -keysize 4096 -validity 10000 -alias folio`
2. Create `keystore.properties` in the project root (it is git-ignored):
   ```
   storeFile=../folio-upload.jks
   storePassword=...
   keyAlias=folio
   keyPassword=...
   ```
3. Use **Play App Signing** (default for new apps): Google holds the app signing key, you keep the upload key.

Without `keystore.properties`, release builds fail. For a local test build, pass `-Pfolio.debugSignedRelease` to sign
with the debug key instead. Those builds must never be uploaded or published: they can't update anyone's install.

## 3. Build

```
./gradlew testDebugUnitTest lintDebug :app:licensee
./gradlew :app:generateReleaseBaselineProfile   # optional refresh; needs an API 33+ emulator with the samples
./gradlew bundleRelease                          # app/build/outputs/bundle/release/app-release.aab
```

Checks already done on the release build (see docs/decisions.md, M14): R8 keep rules, only an app-private
AndroidX permission in the merged manifest (no network, storage, wake lock), every native library 16 KB aligned,
licensee passing, every format opening on API 26 and 37.

## 4. Store listing (draft)

- **App name:** Folio: Open Any File
- **Short description (≤ 80):** Open any file. Offline. No ads.
- **Full description:**

  > Folio opens the files people send you, all in one calm app: PDF, Word, Excel, PowerPoint, text and code,
  > Markdown, JSON, CSV, web pages, photos, music, video and ZIP archives.
  >
  > Tap a file in WhatsApp, Gmail, Files or Downloads and choose Folio. Or open one from inside the app.
  >
  > • Read PDFs with search, zoom, dark paper and password support
  > • View Word documents, spreadsheets and slides in a clean, simple layout
  > • Edit text, code, Markdown, JSON and CSV safely, with drafts that survive a crash
  > • Look inside ZIP files and open what's in them
  > • Recents, pinned files and your own folders on one simple home screen
  >
  > Private by design: Folio has no internet access and uploads nothing. Files stay on your phone unless you
  > choose Share or Open with another app. No account, no ads, no tracking, nothing collected by Folio.

- **Category:** Productivity. **Tags:** document viewer, PDF reader, file viewer.
- **Screenshots:** Home (light), a PDF (dark paper), a spreadsheet, slides, the editor, Settings with the privacy
  card. Take them from the release build at 1080 × 2400.

## 5. Data safety form

- Does the app collect or share any of the required user data types? Folio has no network access and processes
  files locally. The user can explicitly transfer a selected document to another app with Share/Open with. Google
  Play's policy exempts reasonably expected user-initiated transfers from "sharing" in some cases; confirm the
  current form's treatment for Folio's document types and intended flows before submitting the declaration.
- Is all user data encrypted in transit? Folio itself has no network access. The system share sheet can transfer a
  user-selected file to another app; assess the relevant Play Console answer for that user-initiated flow.
- Do you provide a way for users to request that their data is deleted? Data stays on the device; Settings →
  "Clear recents and copies" removes Recents, private copies and last pages. Bookmarks and added folders can be removed
  one by one, and uninstalling removes everything.

## 6. Privacy policy

Host `docs/privacy-policy.md` (for example on GitHub Pages) and paste its URL in Play Console.

## 7. Content rating

Answer the questionnaire as a utility app with no user-generated content shared, no social features, no ads, no
purchases. Expected rating: Everyone / PEGI 3.
