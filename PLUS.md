# Bobbee+: notes for developers

`README.md` is Bobbee+'s front page. This file is for working on the fork.

Bobbee+ is [Bobbee](https://github.com/SumoS86/bobbee) with the YouTube page and downloads added. It installs as its
own app (`app.bobbee.music.plus`, "Bobbee+", the bee with a plus badge) with its own data. Backups move between
Bobbee and Bobbee+ both ways (Settings › Backup).

- **What's the fork's:**
  - `app/plus.gradle`: the id, name, version and extra libraries.
  - `app/src/plus/`: the code, resources and manifest of the "plus" flavour.
  - The `online/` package and the YouTube screens (`YouTubeScreen`, `YouTubePlaylists`, `YouTubeSettings`,
    `OnlineOptions`). Bobbee has none of these.
  - The download database (`downloads.db`, kept apart from `bobbee.db`, whose schema stays exactly Bobbee's).
  - The YouTube hooks in Bobbee's shared files: the stream source, network waits and retries in
    `playback/PlayerHub.kt`, `PlaybackService.kt` and `Crossfader.kt`, the YouTube tab and routes, and History's
    YouTube tags.
  - A few one-line hooks marked `Bobbee+` (listed below).
- **Build:** `./gradlew :app:assembleRelease` gives `app/build/outputs/apk/plus/release/app-plus-release.apk`.
  Signing works as in Bobbee (`bobbeeSigning` in `~/.gradle/gradle.properties`).

## Taking in a Bobbee release

This repo starts from Bobbee's first commit, so Bobbee's history merges straight in.

```sh
git remote add upstream https://github.com/SumoS86/bobbee.git   # once
git fetch upstream
git merge upstream/main
# Conflicts are in the shared files Bobbee+ hooks into (below) and the YouTube code Bobbee doesn't have; keep both
# sides. Then in app/plus.gradle: plusVersionCode + 1, and plusVersionName = the Bobbee version
# (a Bobbee+-only fix release adds "-plus.<n>").
./gradlew :app:testPlusDebugUnitTest :app:assembleRelease
git push origin main
git tag v<version name> && git push origin v<version name>
gh release create v<version name> bobbee-plus.apk --repo SumoS86/bobbee-plus
```

Never push to `upstream`, and never copy the YouTube or download code into Bobbee: Bobbee has no YouTube at all.

## Downloads (the fork's feature)

The code is in `app/src/plus/java/app/bobbee/music/download/`. Files land in a
`Music/<Album artist>/<Album>/` tree (Saver, Meta, Cover, Lyrics, OggOpusTags, Mp4Clean).

- **Formats:** M4A and Opus are YouTube's streams, put in a plain file. MP3 (320/256/192/128 kbps) goes through
  jump3r's LAME core, wired up directly in `Transcode.kt` because its `LameEncoder` needs javax.sound. FLAC goes
  through Android's MediaCodec encoder. Tags, cover and lyrics go into every format.
- **Running:** two songs at a time from `downloads.db`. Android 14+: `DownloadJob`, a user-initiated data transfer job
  (plus.5). Android 10–13: `DownloadService` (foreground, dataSync). `Downloads` is the queue. `Plus` is the one object
  Bobbee's files call.
- **Settings › Downloads** keeps its settings in its own DataStore ("downloads"), not in Bobbee's settings or
  backups.
- **Where songs go (plus.4):** the download dialog (`DownloadChoices`) has the format, then "By artist and album"
  (`Music/<Album artist>/<Album>/`) or "One folder for this playlist" (`Music/<name>/`, files `01 - Artist - Title.ext`
  numbered by their place in the playlist; Bobbee's folder view and Play folder sort by file name with numeric
  collation, so they follow it), then "Add to a playlist" (none, a new one, or one of the user's own). Songs queued
  together are a group (`job_groups`), with each song's `place`. The dialog remembers its choices per kind (song,
  album, other sets) in the "downloads" DataStore. Folder names go through `Meta.folderName` (no slashes, nothing a
  card can't store, at most 100 characters and 180 bytes) and are always straight under `Music/`.
- **Already there:** Bobbee+'s own file of that video (`saved`, any format, keyed by path, so one song can have
  several files), or a library file with the same title once cleaned, first artist and length within 2 s (`Match`).
  By artist and album: skipped, with "Download anyway" (or "Download again" for Bobbee+'s own copy). One folder:
  skipped when it's already in that folder (`Found.OwnFolder` for Bobbee+'s copy, which "Download again" replaces;
  `Found.Folder` for the user's file, "Download anyway" saves beside it; the set's ⋮ says "again" if any skipped song
  is Bobbee+'s), else copied in from the file there is (only read). A file Bobbee+ didn't make is never changed,
  moved or deleted.
- **A record counts only while it's true** (`Owned`): `saved` names each file by MediaStore id and path, and after a
  media index rebuild an id can belong to another file (downloads.db itself stays on the phone: it's left out of cloud
  backups and of moves to a new phone). So a record is used (skip as Bobbee+'s, copy from, replace) only while MediaStore's `DATA` for
  its id equals its path, ignoring case; otherwise it's forgotten. The delete in `publish` checks again right before
  each delete.
- **Add to a playlist** (`PlaylistAdd`) writes Bobbee's `playlist_items` directly, one song per transaction, as each
  finishes: just after the last of the group's songs placed before it (`ListPlace`), never twice (the same file, a
  copy the library counts as the same song, or another of Bobbee+'s files of that video).
- **Files are never lost:** a file that only shares the name (another upload, another app's, the user's) is left alone, and
  the new one is saved beside it ("Song (Live).m4a", "Song (2).m4a"). "Download again" writes the new copy as pending,
  publishes it under that name and records it, only then deletes Bobbee+'s old copy, then takes its name: a stop
  leaves both copies at worst, never neither. When the stopped song runs again it replaces both (Bobbee+'s copies in
  that format and folder under one of the song's own names), and the new file keeps the plain name. A cancel or
  pause lands within one network read, not at the end of a 2 MB range.
- **Waiting for Wi-Fi (plus.5):** download connections go over the Wi-Fi network itself (`Net.network`), so when Wi-Fi
  goes a song can't slip onto mobile data: its read fails, and with no Wi-Fi it goes back to waiting (`Retry`,
  `Paused`) instead of trying again; so do the YouTube lookup and the cover and lyrics steps.
  - Android 14+: `DownloadJob` needs an unmetered network with "Only on Wi-Fi" (else any). It's scheduled from the
    app in front (a download tapped, the app opened), as Android requires; `DownloadJob.ensure` hands new songs to
    the running job, keeps a scheduled one that suits the setting, or schedules a new one (`JobPlan`; turning the
    setting on or off replaces the job). Android stops it when Wi-Fi goes (songs wait, "Waiting for Wi-Fi") and
    starts it again by itself when Wi-Fi is back, with the app closed or frozen. Stopped by the user in the system's
    task manager: "Tap to carry on". Not persisted: after a reboot, opening the app carries on. The data-sync daily
    limit doesn't apply. A cancel that leaves nothing to download drops a job scheduled for Wi-Fi and the note.
  - Android 10–13: the service stops (no wake lock) and a default-network callback starts it again when the network
    is unmetered (Android may refuse that from the background; then "Tap to carry on"). Once Android has frozen the
    app the callback waits until the app runs again.
- **Testing stops (emulator only):** `TestStops.at(context, step)` waits 20 s at a step named in the app's
  `files/test-stop` (needs adb root; does nothing unless `Build.HARDWARE` is the emulator's), to kill the app between
  publishing a new copy (`published`) and deleting the old one, or between that and the rename (`deleted`).
- **When Android says no:** a start from the background (Android 12+; on 14+ the job can't be scheduled from the
  background either) or after the day's six hours of data sync (Android 15, the service only) leaves the songs waiting
  with a "Tap to carry on" notification; opening the app carries on.

### Hooks in Bobbee's files

Each one is marked `Bobbee+`. On a merge conflict, keep both sides.

| File | Hook |
| --- | --- |
| `build.gradle.kts` (app) | applies `plus.gradle` |
| `BobbeeApp.kt` | `Plus.start(this, graph)` |
| `MainActivity.kt` | `Plus.accepts/handle` in onCreate and onNewIntent (shared links, the notification) |
| `ui/BobbeeRoot.kt` | the Downloads route, and `Plus.Host()` (link and download dialogs) |
| `ui/screens/TrackSheet.kt` | `SheetTiles` in the YouTube song sheet |
| `ui/screens/YouTubeScreen.kt` | `DownloadsButton()` by History, and `ListMenu` (Download all) by Saved |
| `ui/screens/YouTubePlaylists.kt` | "Download from a link" in New ▾, "Download all" in a playlist's ⋮, and in "Import from a link" the "Download the songs too" switch (`Plus.ImportSwitch()`) and `Plus.imported(…)` when it's done |
| `ui/components/Lists.kt` | `Plus.DownloadedMark` in TrackRow |
| `playback/PlayerHub.kt` | `Plus.preferLocal` in playTracks and insertAt (a downloaded song plays its file) |
| `data/HistoryRepository.kt` | `playlistPage(items, library)`: a playlist's page and its count use the same rule |
| `data/SettingsRepository.kt` | settings kept in a `MutableStateFlow`, with `loaded()` |
| `online/OnlineDownloader.kt` | the network `ThreadLocal` that keeps lookups on Wi-Fi |
| `data/SettingsRegistry.kt` | `SettingsPage.Downloads`, its place in `categories`, and `Plus.settingEntries` |
| `ui/screens/settings/SettingsParts.kt` | the page's icon, tile and screen |
| `ui/screens/settings/SettingsOverview.kt` | its status line |
| `ui/screens/settings/LicencesScreen.kt`, `assets/licenses/THIRD_PARTY_NOTICES.txt` | jump3r |
| `src/test/.../LicencesTest.kt` | also reads `plusImplementation` lines from plus.gradle |
