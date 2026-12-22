# LyricsPlayer

A light weight, folder-based clean music player made in WPF (although there's no MVVM involved). It's by no means a fleshed-out player; There's no playlist management, no equalizer, etc.

Based on minimalist player: https://github.com/Muhammad-Mohsen/minimalist-music-kotlin

## Features
- Supports pretty much all audio file formats (has nothing to do with me, that's just the native Android MediaPlayer)
- Built-in explorer
- Dynamic queues (long-press a music file)
- Audiobook chapters
- Lock screen + Bluetooth controls
- Headsets, and cars: a media button starts the player when it isn't running (right where it left off), the library can be browsed from the car's screen (the directories of the music directory, where the car supports it), and the system's media controls can pick the playback up after the player was closed
- Opens audio files from other apps ("Open with" in a file manager, a download, an attachment), and can be made the default app for them
- Light/Dark Modes
- Remembers playback state between runs
- Lyrics (`.lrc`/`.txt` next to the track): line, and word-by-word highlighting in several styles (fill, underline, karaoke, fire, water, neon, rainbow)
- Lyrics sync: tap the lines as they're sung, move everything (or everything after a line) in time, or time the lyrics word by word by following the singing along the line with a finger
- Lyrics editor: in place (text, and times of the lines/segments), or as the text of the file
- Lyrics search (LRCLIB), right from the editor
- Adapts to the window: one page at a time on a phone; the explorer, and the lyrics side by side on a big screen (an unfolded phone, a tablet), where the lyrics can also be given the whole window

## Run & Build
Simply install Android Studio, and click the play button!

Or from the command line (JDK 17+, and the Android SDK are needed; point `sdk.dir` in `local.properties` to the SDK, or set `ANDROID_HOME`):

```sh
./gradlew assembleDebug      # builds app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug       # ...and installs it on the connected device
./gradlew testDebugUnitTest  # runs the unit tests (no device needed)
```

The release is built by `./build.sh` (`./build.sh bundle` for the `.aab`, `./build.sh all` for both). It asks for the password of the release keystore
(`~/Documents/state-of-the-art_release.keystore`, or whatever `LYRICSPLAYER_KEYSTORE` points to), and signs the release with it.
Without a password (just press Enter), the release is built unsigned. The password isn't stored anywhere.

The application ID is `io.stateoftheart.lyricsplayer` (`io.stateoftheart.lyricsplayer.debug` for debug builds).

## Tests
The parts that are easy to get wrong, and annoying to check by hand are kept free of Android dependencies, and covered by plain JVM unit tests (`app/src/test`):
- `LibraryNavigator`, `Playlist`: what plays next/previous: within a directory, across directories (the "recursive" playback through the library), repeat/shuffle modes, skipping whole directories
- `LrcUtils`, `LyricUtil`: parsing lyrics (LRC, word timings, vocal parties, plain text), and saving them back without losing anything
- `SegmentedLine`, `LyricsDocument`: what the word sync, and the line editor do to a line (timed segments, editing the text around them, splitting/joining lines), and what ends up in the file
- `WordTrace`: turning the path of a finger along a line into the times of its words (and of the parts of long words)
- `LyricsSearch`: reading the search results

What the system makes of the player (as the app to open audio files with, and as something a headset/car can control) can be checked on a device with `adb`:

```sh
# the apps that are offered for an audio file ("Open with")
adb shell cmd package query-activities --brief -a android.intent.action.VIEW -c android.intent.category.DEFAULT -d content://media/external/audio/media/1 -t audio/mpeg

# the media session: the playback state, the metadata, and the receiver of the media buttons (which is what starts the player when it isn't running)
adb shell dumpsys media_session

# the media buttons of a headset/car: play (126), pause (127), next (87), previous (88)
adb shell input keyevent 126
```
