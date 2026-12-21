# Audio Suite - Stage 1

Two things in one repository:

* `windows/` - desktop program: convert MP3/etc. to **Opus** or **AAC (M4A)**, extract audio from video,
  shrink video with **H.265**, edit tags and rename files.
* `android/` - audio player app (Android 8+), plays Opus, M4A/AAC, MP3, FLAC, MP4 audio.

GitHub builds both for you. You never install Android Studio.

## 1. Upload to GitHub (once)
1. Create a free account at github.com, then **New repository** (name: `audio-suite`, Private is fine).
2. On the empty repository page click **uploading an existing file**, drag in *everything inside this folder*
   (including the hidden `.github` folder - if your browser skips it, create the file `.github/workflows/build.yml`
   manually with *Add file > Create new file* and paste the contents), then **Commit changes**.

## 2. Build
* The build starts by itself after the upload. Open the **Actions** tab, click the newest run.
* Wait ~5-10 minutes. When green, scroll to **Artifacts** at the bottom of the run:
  * `AudioPlayer-apk` -> `app-debug.apk` (copy to phone, tap to install, allow "install unknown apps")
  * `AudioSuite-windows` -> zip, unpack, run `AudioSuite.exe`
* If a job fails (red), open it, copy the red error text and send it to me - I will patch it.

## 3. Using the Windows program
1. **Add files / Add folder** (audio or video). The list shows format, bitrate and size.
2. **Convert audio** tab: pick Opus or AAC, mode, content type, then *Convert all*.
   * *Same quality*: 128 kbps -> Opus ~88 kbps, 256 kbps -> ~128 kbps (AAC ~15% higher). Never above the source bitrate.
   * *Smallest*: speech 32 kbps (Opus) / 48 kbps (AAC), music 64 kbps / 96 kbps.
   * Output goes to a `converted` folder next to each file (your originals are never touched).
   * Tags and cover art are copied; the original bitrate/format are stored in the tags (`ORIGINALBITRATE`).
   * Video with AAC audio -> AAC: the track is copied with zero loss.
3. **Shrink video** tab: H.265, audio copied. If a file shrinks less than 10% the result is discarded.
4. **Tags & rename**: select files, tick the fields to write, *Save tags*. Rename with a pattern such as
   `%artist% - %title%`; you see a confirmation list first and existing names are never overwritten.

## 4. Using the Android app
* **+** on the Library tab -> pick your music folder(s) (the app only reads; nothing is uploaded).
* Library (folders / all / favorites / unplayed, search), playlists, bookmarks with notes, Now Playing
  (skip back 10 s / forward 30 s, speed, sleep timer, shuffle, repeat, skip silence), equalizer + bass boost
  and backup/restore in Settings. Resume position is remembered per file.
* To make it your default: open any audio file, choose this app, tap **Always**.
  Disable the built-in music app in Settings > Apps (do not uninstall).

## Notes
* The APK is signed with a fixed key stored in the repo (`android/app/debug.keystore`), so each new build
  installs over the old one and keeps your data. Keep the repository Private.
* Stage 2 (Google Drive, direct URLs, widget) comes next.
