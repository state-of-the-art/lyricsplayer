# LyricPlayer

A light weight, folder-based clean music player made in WPF (although there's no MVVM involved). It's by no means a fleshed-out player; There's no playlist management, no equalizer, etc.

## Features
- Supports pretty much all audio file formats (has nothing to do with me, that's just the native Android MediaPlayer)
- Built-in explorer
- Dynamic queues (long-press a music file)
- Audiobook chapters
- Lock screen + Bluetooth controls
- Light/Dark Modes
- Remembers playback state between runs
- Lyrics (`.lrc`/`.txt` next to the track): line, and word-by-word highlighting in several styles (fill, underline, karaoke, fire, water, neon, rainbow)
- Lyrics sync: tap the lines as they're sung, move everything (or everything after a line) in time, or time the lyrics word by word by following the singing along the line with a finger
- Lyrics editor: in place (text, and times of the lines/segments), or as the text of the file
- Lyrics search (LRCLIB), right from the editor

## Run & Build
Simply install Android Studio, and click the play button!

Or from the command line (JDK 17+, and the Android SDK are needed; point `sdk.dir` in `local.properties` to the SDK, or set `ANDROID_HOME`):

```sh
./gradlew assembleDebug      # builds app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug       # ...and installs it on the connected device
./gradlew testDebugUnitTest  # runs the unit tests (no device needed)
```

## Tests
The parts that are easy to get wrong, and annoying to check by hand are kept free of Android dependencies, and covered by plain JVM unit tests (`app/src/test`):
- `LibraryNavigator`, `Playlist`: what plays next/previous: within a directory, across directories (the "recursive" playback through the library), repeat/shuffle modes, skipping whole directories
- `LrcUtils`, `LyricUtil`: parsing lyrics (LRC, word timings, vocal parties, plain text), and saving them back without losing anything
- `SegmentedLine`, `LyricsDocument`: what the word sync, and the line editor do to a line (timed segments, editing the text around them, splitting/joining lines), and what ends up in the file
- `WordTrace`: turning the path of a finger along a line into the times of its words (and of the parts of long words)
- `LyricsSearch`: reading the search results

### RoadMap
- use Media3 stuff!! MediaSessionService + MediaSession.Callback
	- https://developer.android.com/media/implement/playback-app#playing_media_in_the_background
	- https://developer.android.com/media/implement/surfaces/mobile
	- exo chapter metadata??
	- https://www.b4x.com/android/forum/threads/exoplayer-id3-metadata-how-to-get-data.112608/

	- existing players
		https://github.com/timusus/Shuttle
		https://github.com/MuntashirAkon/Metro
		https://github.com/ologe/canaree-music-player
		https://github.com/enricocid/Music-Player-GO

- Compose instead of XML
- (dynamic colors)[https://developer.android.com/develop/ui/views/theming/dynamic-colors]
- equalizer
  - issue with getting to the session ID from the controls
  - issue with getting to the activity from the service!!
  - so, put a reference to the activity in the state!
    - replace the context with the activity
    - can't because I'm sometimes initializing it from the service
  - fuck this
  - appears not to make any difference :D :D
- DONE - playback rate
  - a lot more straightforward
  - need to update the state
  - need to update the media session
- DONE - icons
  - DONE - eq icon 4 bars with increased spacing
  - DONE - playback speed smaller play icon
  - DONE - notification icon smaller

- DONE - settings sheet gesture handling
- DONE settings popup
	- DONE - dark mode selection
	- DONE - update mode on startup
	- DONE - gesture detection
		- move the sheet around
		- determine the delta threshold to hide/slide up the thing
	- DONE - interpolator
	- DONE - theme select
    - DONE - seek jump amount
    - DONE - shuffle/repeat
    - DONE - privacy policy link
        - Intent browserIntent = new Intent(Intent.ACTION_VIEW, Uri.parse("http://www.google.com"));
          startActivity(browserIntent);
  - DONE - compare perf of service start up: in onStart vs as before + with/without the theme change possible overhead
  - DONE - colors of borders similar to inactive text

- DONE - search mode
  - DONE - update icon
  - add exit animation sequence (flip of the original)
  - when it activates
    - breadcrumb bar mode changes
    - track count, add, and play selected buttons should be hidden
    - edit text should take focus
    - controls should hide (explorer should extend all the way down)
  - when it deactivates
    - edit text should blur
  - actual search function
    - add hidden to file model
    - if hidden, should animateItemRemoved
  - if active and the multiselect mode is activated, the track count, add, and play selected buttons will be displayed and track count text should change from "x track(s) selected" to "(x)"
  - if multiselect mode is active, the edit text will be displayed and track count text should change...