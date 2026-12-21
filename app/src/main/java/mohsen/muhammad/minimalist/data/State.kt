package mohsen.muhammad.minimalist.data

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Environment
import android.util.Log
import mohsen.muhammad.minimalist.app.player.PlaybackManager
import mohsen.muhammad.minimalist.core.Moirai
import mohsen.muhammad.minimalist.core.evt.EventBus
import mohsen.muhammad.minimalist.core.ext.EMPTY
import mohsen.muhammad.minimalist.core.ext.formatMillis
import mohsen.muhammad.minimalist.core.ext.put
import mohsen.muhammad.minimalist.data.files.Chapter
import mohsen.muhammad.minimalist.data.files.ExplorerFile
import mohsen.muhammad.minimalist.data.files.FileCache
import mohsen.muhammad.minimalist.data.files.FileMetadata
import java.io.File
import java.lang.ref.WeakReference


/**
 * Created by muhammad.mohsen on 11/3/2018.
 * holds application-wide state (such as current directory, shuffle/repeat states, etc.)
 * it's also responsible for persisting those variables (in shared preferences)
 * State should never be registered with the EventBus...the async nature of EventBus would prevent the State from being 'trustworthy'
 */

object State {

	private lateinit var sharedPreferences: SharedPreferences
	lateinit var applicationContext: Context
	var activity: WeakReference<Activity> = WeakReference(null)

	fun initialize(context: Context) {
		if (initialized) return

		applicationContext = context.applicationContext
		sharedPreferences = context.getSharedPreferences(Const.MINIMALIST_SHARED_PREFERENCES, Context.MODE_PRIVATE)
		playlist = Playlist(
			PreferencesPlaylistStore(sharedPreferences),
			{ dir -> FileCache.getExplorerFilesByDirectory(dir) },
			{ File(musicDirectory) }
		)
		Track.restore()
	}

	private val initialized: Boolean
		get() = ::sharedPreferences.isInitialized

	var currentDirectory: File
		get() {
			val savedPath = sharedPreferences.getString(Key.DIRECTORY, null) ?: ExplorerFile.ROOT
			val savedFile = File(savedPath)
			return if (savedFile.exists()) savedFile else File(ExplorerFile.ROOT) // only return the saved file if it exists (it could've been removed, or that the SD card is unmounted!)
		}
		set(value) = sharedPreferences.put(Key.DIRECTORY, value.absolutePath)

	val isPlaying: Boolean
		get() = PlaybackManager.isPlaying

	var seekJump: Int
		get() = sharedPreferences.getInt(Key.SEEK_JUMP, 60) // 1 minute default
		set(value) = sharedPreferences.put(Key.SEEK_JUMP, value)

	var playbackSpeed: Float
		get() = sharedPreferences.getFloat(Key.PLAYBACK_SPEED, 1F)
		set(value) = sharedPreferences.put(Key.PLAYBACK_SPEED, value)

	var nightMode: Int
		get() = sharedPreferences.getInt(Key.NIGHT_MODE, -1) // default is FOLLOW_SYSTEM
		set(value) = sharedPreferences.put(Key.NIGHT_MODE, value)

	val isSelectModeActive: Boolean
		get() = selectedTracks.isNotEmpty()

	val selectedTracks = ArrayList<String>()
	fun updateSelectedTracks(track: String): Int {
		return if (selectedTracks.contains(track)) { // track already in the list, remove it
			selectedTracks.remove(track)
			if (selectedTracks.isEmpty()) EventType.SELECT_MODE_INACTIVE else EventType.SELECT_MODE_SUB // if the list is empty, deactivate the select mode

		} else {
			selectedTracks.add(track)
			EventType.SELECT_MODE_ADD
		}
	}

	var isSearchModeActive = false

	var isSleepTimerActive = false
	var sleepTimer: Int
		get() = sharedPreferences.getInt(Key.SLEEP_TIMER, 60) // 1 hour default
		set(value) = sharedPreferences.put(Key.SLEEP_TIMER, value)

	var isSettingsSheetVisible = false

	// in a wide window (where the explorer, and the lyrics are side by side): the lyrics have the whole window
	var isLyricsExpanded = false

	// while the lyrics of the current track are being synced/edited, the player stays on that track when it finishes
	// (moving on to the next one would throw the unsaved work away)
	var isEditingLyrics = false

	var musicDirectory: String
		get() = sharedPreferences.getString(Key.MUSIC_DIRECTORY, null) ?: defaultMusicDirectory
		set(value) = sharedPreferences.put(Key.MUSIC_DIRECTORY, value)

	private val defaultMusicDirectory: String by lazy {
		Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC).absolutePath
	}

	// current track state props
	// because getting the metadata is expensive, they're obtained once (on a background thread) and stored here
	object Track {

		val exists
			get() = path.isNotEmpty() && File(path).exists()

		var path = String.EMPTY
			private set

		var title = String.EMPTY
			private set
		var album = String.EMPTY
			private set
		var artist = String.EMPTY
			private set
		var duration = 0L
		var albumArt: Bitmap? = null // decoded once, and scaled down to something sensible
			private set

		var chapters: ArrayList<Chapter> = ArrayList()
			private set
		val hasChapters: Boolean
			get() = chapters.size > 1

		// whether the metadata of the current track is in
		var isLoaded = false
			private set

		// the seek is updated every second during playback, so it's only written to the preferences every now and then (see persistSeek)
		var seek = 0

		val readableSeek: String
			get() = formatMillis(seek.toLong())

		val readableDuration: String
			get() = formatMillis(duration)

		fun persistSeek() = sharedPreferences.put(Key.SEEK, seek)

		// reads the track from the previous session
		internal fun restore() {
			path = sharedPreferences.getString(Key.PATH, String.EMPTY) ?: String.EMPTY
			seek = sharedPreferences.getInt(Key.SEEK, 0)
			title = File(path).nameWithoutExtension

			if (exists) load(path, 0L)
		}

		/**
		 * Sets the current track. The title is available right away; everything else is read on a background thread,
		 * and a METADATA_UPDATE event is dispatched when it's in.
		 * @param knownDuration the duration as reported by the player (preferred over the one in the metadata), if known
		 */
		fun update(filePath: String, knownDuration: Long = 0L) {
			if (filePath != path) {
				path = filePath
				sharedPreferences.put(Key.PATH, filePath)
			}
			title = File(filePath).nameWithoutExtension
			seek = 0

			EventBus.send(SystemEvent(EventSource.SERVICE, EventType.TRACK_CHANGE))
			load(filePath, knownDuration)
		}

		/**
		 * Called when the player has the track of the previous session ready.
		 * Reading the metadata may have failed back when the app was started (no storage permission yet, on the first run)
		 */
		fun onPrepared(knownDuration: Long) {
			if (knownDuration > 0) duration = knownDuration

			if (loadFailed) load(path, knownDuration)
			else if (isLoaded) EventBus.send(SystemEvent(EventSource.SERVICE, EventType.METADATA_UPDATE))
		}

		private var loadToken = 0
		private var loadFailed = false

		private fun load(filePath: String, knownDuration: Long) {
			val token = ++loadToken
			isLoaded = false
			if (knownDuration > 0) duration = knownDuration

			Moirai.BG.post {
				val metadata = read(File(filePath))

				Moirai.MAIN.post main@{
					if (token != loadToken) return@main // another track was selected in the meantime

					album = metadata?.album ?: File(filePath).parentFile?.name ?: String.EMPTY
					artist = metadata?.artist ?: String.EMPTY
					chapters = metadata?.chapters ?: ArrayList()
					albumArt = metadata?.albumArt
					duration = if (knownDuration > 0) knownDuration else metadata?.duration ?: duration
					isLoaded = true
					loadFailed = metadata == null

					EventBus.send(SystemEvent(EventSource.SERVICE, EventType.METADATA_UPDATE))
				}
			}
		}

		private class Metadata(val album: String, val artist: String, val duration: Long, val chapters: ArrayList<Chapter>, val albumArt: Bitmap?)

		private fun read(f: File): Metadata? {
			if (!ExplorerFile.isTrack(f)) return null

			// Play Store keeps saying that the ffmpeg.setDataSource throws an illegalArgumentException...to me the above check should fix that, but it didn't
			// so I just try/catch the fucker
			return try {
				val metadata = FileMetadata(f)
				Metadata(metadata.album, metadata.artist, metadata.duration, metadata.chapters, decodeAlbumArt(metadata.albumArt))

			} catch (ex: Exception) {
				Log.e("State", "State.Track.read", ex)
				null
			}
		}

		// embedded pictures can be huge (think 3000x3000), and they're only ever displayed at around the screen width
		private fun decodeAlbumArt(encoded: ByteArray?): Bitmap? {
			if (encoded == null) return null

			return try {
				val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
				BitmapFactory.decodeByteArray(encoded, 0, encoded.size, options)

				var sampleSize = 1
				while (maxOf(options.outWidth, options.outHeight) / (sampleSize * 2) >= ALBUM_ART_SIZE) sampleSize *= 2

				BitmapFactory.decodeByteArray(encoded, 0, encoded.size, BitmapFactory.Options().apply { inSampleSize = sampleSize })

			} catch (ex: Throwable) { // including OutOfMemoryError
				Log.e("State", "State.Track.decodeAlbumArt", ex)
				null
			}
		}

		private const val ALBUM_ART_SIZE = 1024
	}

	lateinit var playlist: Playlist

	private class PreferencesPlaylistStore(private val preferences: SharedPreferences) : Playlist.Store {

		override var tracks: List<String>
			get() {
				val saved = preferences.getString(Key.PLAYLIST_LINES, null)?.split("\n")
					?: preferences.getString(Key.PLAYLIST, null)?.split(";") // how the playlist used to be saved (which broke on paths with semicolons)
					?: emptyList()

				return saved.filter { it.isNotEmpty() }
			}
			set(value) = preferences.put(Key.PLAYLIST_LINES, value.joinToString("\n"))

		override var repeat: Int
			get() = preferences.getInt(Key.REPEAT, Playlist.RepeatMode.INACTIVE)
			set(value) = preferences.put(Key.REPEAT, value)

		override var shuffle: Boolean
			get() = preferences.getBoolean(Key.SHUFFLE, false)
			set(value) = preferences.put(Key.SHUFFLE, value)
	}

	// the shared preferences keys
	internal object Key {
		const val DIRECTORY = "CurrentDirectory"
		const val PLAYLIST = "Playlist"
		const val PLAYLIST_LINES = "PlaylistLines"
		const val PATH = "CurrentTrack"
		const val SEEK = "Seek"
		const val SEEK_JUMP = "SeekJump"
		const val PLAYBACK_SPEED = "PlaybackSpeed"
		const val SLEEP_TIMER = "SleepTimer"
		const val NIGHT_MODE = "NightMode"
		const val MUSIC_DIRECTORY = "MusicDirectory"

		const val REPEAT = "Repeat"
		const val SHUFFLE = "Shuffle"
	}
}
