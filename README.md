# X Downloader (Android 16 / API 36)

Port of XDownloader.py (PyQt6) to Kotlin + Jetpack Compose.

## Build
Push to GitHub: the included workflow (.github/workflows/build-apk.yml) builds a debug APK
(Actions tab > run > Artifacts > XDownloader-debug-apk). Or open in Android Studio.

## Use
1. In Firefox, export your X cookies with a "cookies.txt" extension (Netscape format; x.com only is best).
2. Copy the file to your phone, tap **Import** and pick it.
3. Paste (or share) an X post URL, choose format, tap **Download**.
4. Files land in Downloads/XDownloader together with the single xdownloader_history.log.
   Duplicate names get _1, _2, ... suffixes.
   The history log can also be an existing file of yours: tap **Pick existing history file** and choose it
   (Android only lets the app edit files it created, so this is how it gets access to any other .log).
   The app then reads and updates that exact file; **Use the app's own history file instead** goes back.

## Desktop -> Android mapping
- yt-dlp subprocess      -> youtubedl-android (bundled yt-dlp + Python + ffmpeg)
- ffmpeg GIF/MP3 steps   -> yt-dlp --recode-video gif (same filter chain) / -x --audio-format mp3
- gallery-dl (images)    -> OkHttp: FxTwitter API, then VxTwitter, then X syndication (no login needed)
- --cookies-from-browser -> --cookies <imported cookies.txt>
- xdownloader_history.log -> same "url|format" file, stored in Downloads/XDownloader
- Clipboard monitor      -> checks clipboard on app focus + Android Share target
