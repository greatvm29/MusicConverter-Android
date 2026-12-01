# Music Converter (Android)

Paste a YouTube playlist link -> every song is converted to MP3 and saved in **Music/MusicConverter**
with title, artist, album artist, album, genre, cover art and lyrics already embedded.
Built to read correctly in **Poweramp** (and any player that reads ID3 tags).

## Build the debug APK (GitHub Actions)
1. Upload the *contents* of this folder to a GitHub repo (the `.github` folder must come along).
2. Actions tab -> "Build debug APK" -> Run workflow (it also runs on every push).
3. Download the `MusicConverter-debug-apk` artifact, unzip it, install `app-debug.apk`.

Local alternative: open the folder in Android Studio, or `gradle wrapper && ./gradlew assembleDebug`.
Debug builds are signed automatically with the standard Android debug key.

## What happens to each playlist
1. **Extract** - yt-dlp lists the songs.
2. **Match** - each song is looked up on Deezer (then iTunes) for the real artist, title, album,
   genre and cover art. Only confident matches are used; the rest are marked "Unverified".
3. **Convert** - audio is downloaded and converted to 192 kbps MP3.
4. **Tag** - ID3v2.3 (UTF-16): title, artist, album artist, album, genre, cover (APIC), lyrics (USLT).
5. **Lyrics** - fetched from LRCLIB. If the MP3 is the same length as the lyrics' track (+-3 s) they are
   embedded **timed** (`[mm:ss.xx]` lines, which Poweramp scrolls in sync); otherwise as plain text,
   because timestamps from a different cut would show every line at the wrong moment.

Tap any song to correct title / artist / album / genre / cover. "Edit all" changes everything at once.

## Poweramp
- Add `Music/MusicConverter` to Poweramp's music folders and let it scan.
- If a song shows no lyrics right away, rescan the library in Poweramp.
- Artist and genre are written as a single value (Poweramp splits multi-value tags on `;` and `//`);
  album artist is set so an album stays together.

## Tests (no Android SDK needed)
`bash tests/run_all.sh` runs: a static analysis of the Kotlin, ~250 unit tests of the Java core,
and real-MP3 tests (ffmpeg builds files, the code tags them, ffprobe reads them back, audio is
checked bit-for-bit). Needs a JDK and ffmpeg.

## Layout
- `app/src/main/java/.../core/*.java` - pure Java: ID3 writer, MP3 length reader, LRC parser,
  match scoring, lyrics chooser, file names (this is the unit-tested part)
- `app/src/main/java/.../*.kt` - app: UI (Compose), yt-dlp engine, network lookups, MediaStore saving
