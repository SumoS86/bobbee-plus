<p align="center">
  <img src="docs/images/plus-icon.png" width="112" alt="Bobbee+'s icon: the Bobbee bee in headphones, with a plus at its side">
</p>

<h1 align="center">Bobbee+</h1>

<p align="center">Bobbee, with a YouTube page and downloads.</p>

<p align="center"><a href="#download"><b>Download</b></a> · Android 10 or newer · free and open source</p>

Bobbee+ is [Bobbee](https://github.com/SumoS86/bobbee), my player for the songs on your phone, with one more tab. You can look up a song on YouTube, play it in the same player as everything else, and save it as an ordinary file in your own music folder. The YouTube page is off when you install it, and before it turns on it tells you what it sends and asks if you're sure.

> Bobbee+ is unofficial and isn't affiliated with or endorsed by YouTube or Google. It can stop working whenever YouTube changes something. Use it at your own discretion, and only download what you have the right to keep.

<p align="center">
  <img src="docs/images/plus-home.jpg" width="200" alt="Home in deep red, with a fifth tab for the YouTube page">
  <img src="docs/images/plus-player.jpg" width="200" alt="The player, coloured red from the cover of the song that's playing">
  <img src="docs/images/plus-youtube-off.jpg" width="200" alt="The question asked before the YouTube page turns on, saying what is sent to YouTube and Google">
  <img src="docs/images/plus-downloads.jpg" width="200" alt="Downloads settings: M4A, Opus, MP3 or FLAC, lyrics from LRCLIB, and Only on Wi-Fi">
</p>

<p align="center"><sub>The pictures use a sample library: public-domain music, covers drawn for the occasion, and nobody's real listening.</sub></p>

## Which one do you want?

I wanted to keep YouTube separate, so nobody finds it in their music player without choosing it. That's why there are two apps.

- **[Bobbee](https://github.com/SumoS86/bobbee)** plays the music on your phone and has no YouTube in it at all. Start here if you aren't sure.
- **Bobbee+** is everything in Bobbee, plus what's on this page.

They're separate apps with their own data, so you can have both. To move from one to the other, make a backup in Settings → Backup and restore it in the other app. Your history, playlists and settings come across.

## What the YouTube page is like

Turn it on in Settings → YouTube and a fifth tab appears. Search for a song, tap it, and it plays in Bobbee+'s own player. Your queue, equalizer, crossfade and lyrics work on it as they do on your own files.

- **Save** songs to a list on the page, or put them in playlists that live on your phone. Hold and drag to reorder, swipe to remove.
- **Import** a copy of a public or unlisted YouTube playlist from its link, up to 500 songs. It's a copy, so later changes on YouTube don't reach it.
- **Nothing is signed in.** Bobbee+ doesn't use your YouTube account, and it never writes to one.
- The page keeps **a history of its own**, which you can turn off or clear.

Streams are found with [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor) as each song loads, and they're never stored.

## Saving songs

Tap Download on a song and it's saved in your usual format, or tap Download as… to choose the format and folder for that one. You can also share a YouTube link to Bobbee+ from another app.

- **M4A** and **Opus** are YouTube's own audio, unchanged. **MP3** (320 to 128 kbps) and **FLAC** are converted from it, so a FLAC is a bigger file that sounds no better.
- Each file gets its tags and cover, and its lyrics when LRCLIB has them.
- Files go into `Music/<Album artist>/<Album>/`, or into one folder per playlist, numbered in playlist order. They can be added to a playlist as they finish.
- Songs you already have are found and skipped, and you can download them anyway if you want. A download never changes, moves or deletes a file Bobbee+ didn't make.
- Downloads can be set to wait for Wi-Fi.

## Download

**[⬇ Download the latest APK](https://github.com/SumoS86/bobbee-plus/releases/latest/download/bobbee-plus.apk)** (Android 10 or newer)

1. Open the link on your phone.
2. Open the downloaded `bobbee-plus.apk`. If Android asks, allow your browser to install unknown apps.
3. To update later, download from the same link and install over the old version. Your history, favourites, vibes, playlists and downloads stay.

All versions are on the [Releases](https://github.com/SumoS86/bobbee-plus/releases) page.

Bobbee+ is signed with the same key as Bobbee. The certificate's SHA-256 fingerprint is:

```
51:03:A5:6D:78:FF:53:74:20:D4:C6:08:7C:34:BB:F5:C2:85:BB:86:9F:34:D6:D3:C6:08:91:15:E0:C0:19:F7
```

## This is 0.1

It's the first release, and the [things to know about Bobbee](https://github.com/SumoS86/bobbee#this-is-01) go for Bobbee+ too. A few more:

- When YouTube changes something, searching, playing or downloading can stop until there's an update. Your own music keeps playing as before.
- It plays what you pick. It doesn't recommend songs or carry on with similar ones.
- Opus downloads get their tags when they're saved, but you can't edit them in Bobbee+ afterwards yet.
- Some screens the two apps share still say "Bobbee".

If something goes wrong, please [open an issue](https://github.com/SumoS86/bobbee-plus/issues).

## Privacy

Listening history stays on the device. While the YouTube page is on, what you search for there, and the songs and thumbnails you play or download from it, are fetched from YouTube and Google. They see your phone's internet address, as when you visit the site. Nothing is sent about the rest of your library. While the page is off and nothing is downloading, none of it runs.

Lyrics on the lyrics screen work as in Bobbee: only with Fetch lyrics online turned on, and only the song's title, artist, album and length go to [LRCLIB](https://lrclib.net). Downloads also ask LRCLIB for each song's lyrics while it downloads, unless Settings › Downloads › Add lyrics from LRCLIB is off.

Bobbee+ also keeps itself out of Android's Google backup, so your history isn't copied to your Google account. That means it's worth saving a backup file now and then (Settings → Backup), in case you lose your phone.

## For developers

`./gradlew :app:assembleRelease` gives `app/build/outputs/apk/plus/release/app-plus-release.apk`. The rest works as it does for Bobbee, in [Bobbee's docs/CODE.md](https://github.com/SumoS86/bobbee/blob/main/docs/CODE.md).

The code that Bobbee+ adds is in `app/src/plus/` and the `online/` package. The fork's notes are in [PLUS.md](PLUS.md).

## Licences

Bobbee+ is free software under the GNU General Public License, version 3 or any later version (see `LICENSE` and `NOTICE`).

Third-party software and its licences are listed in `app/src/main/assets/licenses/THIRD_PARTY_NOTICES.txt`, with the full texts beside it. Bobbee+ adds NewPipe Extractor (GPL 3.0) and jump3r (LGPL).
