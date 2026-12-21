package mohsen.muhammad.minimalist.app.player

import android.annotation.SuppressLint
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import android.widget.Toast
import androidx.core.app.ActivityCompat.startActivityForResult
import mohsen.muhammad.minimalist.R
import mohsen.muhammad.minimalist.core.Moirai
import mohsen.muhammad.minimalist.core.evt.EventBus
import mohsen.muhammad.minimalist.core.ext.currentPositionSafe
import mohsen.muhammad.minimalist.core.ext.durationSafe
import mohsen.muhammad.minimalist.core.ext.isPlayingSafe
import mohsen.muhammad.minimalist.core.ext.playPause
import mohsen.muhammad.minimalist.core.ext.prepareSource
import mohsen.muhammad.minimalist.core.ext.unregisterReceiverSafe
import mohsen.muhammad.minimalist.data.EventSource
import mohsen.muhammad.minimalist.data.EventType
import mohsen.muhammad.minimalist.data.Playlist
import mohsen.muhammad.minimalist.data.State
import mohsen.muhammad.minimalist.data.SystemEvent
import mohsen.muhammad.minimalist.data.files.getNextChapter
import mohsen.muhammad.minimalist.data.files.getPrevChapter
import java.io.File


/**
 * Created by muhammad.mohsen on 11/3/2018.
 * A foreground service that's actually responsible for playing the music
 */

class PlaybackManager :
	Service(),
	EventBus.Subscriber,
	MediaPlayer.OnCompletionListener,
	AudioManager.OnAudioFocusChangeListener // audio focus loss
{
	private val player = MediaPlayer()
	private var prepared = false // whether the player has something that it can play

	private lateinit var audioFocusHandler: AudioFocusHandler
	private lateinit var notificationManager: MediaNotificationManager
	private lateinit var sessionManager: MediaSessionManager

	private var resumeOnFocusGain = false // set when playback is interrupted by something short (e.g. a notification sound, a call)

	// headphone removal receiver
	private val noisyReceiver = object : BroadcastReceiver() {
		override fun onReceive(context: Context?, intent: Intent?) {
			if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) playPause(false)
		}
	}
	private val noisyIntentFilter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
	private var noisyReceiverRegistered = false

	// dispatches the seek every second during playback
	private var seekTicks = 0
	private val seekTicker = object : Runnable {
		override fun run() {
			sendSingleSeekUpdate()
			if (++seekTicks % SEEK_PERSIST_TICKS == 0) State.Track.persistSeek()

			Moirai.MAIN.postDelayed(this, SEEK_UPDATE_PERIOD)
		}
	}

	private var foregrounded = false

	override fun onCreate() {
		super.onCreate()

		registerSelf(this)
		EventBus.subscribe(this)
		State.initialize(applicationContext) // the initialization call in MainActivity.onCreate is not enough...Store shows exceptions

		player.apply {// initialize the media player
			setAudioAttributes(
				AudioAttributes.Builder()
					.setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
					.setUsage(AudioAttributes.USAGE_MEDIA)
					.build()
			)

			setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK) // acquire a wake lock so that the system won't shut us down
			setOnCompletionListener(this@PlaybackManager) // set up MediaPlayer event listeners

			// without an error listener, errors are reported as "completions" (and the next track starts playing)
			setOnErrorListener { _, what, extra ->
				Log.e(TAG, "player error: $what, $extra")
				prepared = false
				sendSeekUpdates(false)
				EventBus.send(SystemEvent(EVENT_SOURCE, EventType.PAUSE))
				true
			}
		}

		audioFocusHandler = AudioFocusHandler(this, this) // audio focus loss
		sessionManager = MediaSessionManager(applicationContext)
		notificationManager = MediaNotificationManager(applicationContext, sessionManager.token)

		restoreState()
	}

	override fun onDestroy() {
		sendSeekUpdates(false)
		if (prepared) State.Track.seek = player.currentPositionSafe
		State.Track.persistSeek()

		prepared = false
		player.release() // destroy the Player instance
		sessionManager.release() // and the media session
		audioFocusHandler.abandon() // ...and the audio focus

		unregisterNoisyReceiver()
		EventBus.unsubscribe(this)
		EventBus.unsubscribe(sessionManager)
		EventBus.unsubscribe(notificationManager)
		unregisterSelf(this)

		super.onDestroy()
	}

	override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
		startForegroundSafe()
		return super.onStartCommand(intent, flags, startId)
	}

	// will be called from the fragment onStart to ensure that it's always started
	private fun startForegroundSafe() {
		if (foregrounded) return

		// try/catch because the store reports a ForegroundServiceStartNotAllowedException!
		try {
			foregrounded = true
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(MediaNotificationManager.NOTIFICATION_ID, notificationManager.createNotification(), FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
			else startForeground(MediaNotificationManager.NOTIFICATION_ID, notificationManager.createNotification())

		} catch (_: Exception) {
			foregrounded = false
		}
	}

	// restores the track (from the State object) of the previous session
	// this only ever happens when the service is created...the UI coming and going never touches the player
	private fun restoreState() {
		if (!State.Track.exists) return

		val seek = State.Track.seek
		if (setTrack(State.Track.path, false)) {
			State.Track.onPrepared(player.durationSafe.toLong())
			updateSeek(seek)
		}
	}

	// playback
	private fun setTrack(path: String, updatePlaylist: Boolean = true): Boolean {
		// update playlist
		if (updatePlaylist || State.playlist.isEmpty()) State.playlist.updateItems(path)
		State.playlist.setTrack(path)

		prepared = player.prepareSource(path)
		return prepared
	}

	/**
	 * Loads the track, and plays it
	 * @param updatePlaylist replaces the playlist with the tracks of the track's directory
	 * @param start false to load the track without playing it
	 * @return whether the track could be loaded
	 */
	private fun playTrack(path: String?, updatePlaylist: Boolean = true, start: Boolean = true): Boolean {
		if (path == null) return false

		if (prepared && player.isPlayingSafe) sendAudioEffectControl(false)
		sendSeekUpdates(false)

		val loaded = setTrack(path, updatePlaylist)

		// let everyone know about the new track (the metadata is loaded in the background, a METADATA_UPDATE follows when it's in)
		State.Track.seek = 0
		State.Track.persistSeek()
		State.Track.update(path, player.durationSafe.toLong().takeIf { loaded } ?: 0L)
		EventBus.send(SystemEvent(EVENT_SOURCE, EventType.SEEK_UPDATE))

		if (!loaded) {
			Toast.makeText(this, getString(R.string.cantPlay, File(path).name), Toast.LENGTH_SHORT).show()
			stopPlayback(abandonFocus = true)
			return false
		}

		if (start) startPlayback()
		else stopPlayback(abandonFocus = true)

		return true
	}

	// plays whatever the playlist came up with
	private fun playStep(step: Playlist.Step?, start: Boolean = true, attempt: Int = 0) {
		if (step == null) return

		val previousDirectory = File(State.Track.path).parentFile
		val loaded = playTrack(step.path, false, start)

		if (step.directoryChanged) followDirectory(previousDirectory, File(step.path).parentFile)

		// skip what can't be played (but don't go through the entire library if nothing can)
		if (!loaded && start && attempt < MAX_SKIPS) playStep(State.playlist.next(false), true, attempt + 1)
	}

	// when playback moves on to another directory, and the explorer was showing the one that just finished, the explorer tags along
	private fun followDirectory(previous: File?, current: File?) {
		if (previous == null || current == null || previous.absolutePath == current.absolutePath) return
		if (State.isSelectModeActive || State.isSearchModeActive) return // don't pull the rug from under the user
		if (State.currentDirectory.absolutePath != previous.absolutePath) return // the user is browsing somewhere else

		State.currentDirectory = current
		EventBus.send(SystemEvent(EVENT_SOURCE, EventType.DIR_CHANGE))
	}

	private fun startPlayback() {
		if (!prepared) {
			EventBus.send(SystemEvent(EVENT_SOURCE, EventType.PAUSE))
			return
		}

		val focusResult = audioFocusHandler.request()
		if (focusResult != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
			EventBus.send(SystemEvent(EVENT_SOURCE, EventType.PAUSE)) // so that the UI doesn't think we're playing
			return
		}

		resumeOnFocusGain = false
		registerNoisyReceiver() // headphone removal

		applyPlaybackSpeed() // the speed is forgotten whenever a new track is loaded
		player.playPause(true)
		sendAudioEffectControl(true)
		sendSeekUpdates(true)

		EventBus.send(SystemEvent(EVENT_SOURCE, EventType.PLAY))
	}

	private fun stopPlayback(abandonFocus: Boolean) {
		if (abandonFocus) {
			resumeOnFocusGain = false
			audioFocusHandler.abandon()
		}
		unregisterNoisyReceiver()

		if (prepared) {
			if (player.isPlayingSafe) player.playPause(false) // pausing a player that isn't playing is an error (literally, it ends up in the error state)
			State.Track.seek = player.currentPositionSafe
		}
		sendAudioEffectControl(false)
		sendSeekUpdates(false)
		State.Track.persistSeek()

		EventBus.send(SystemEvent(EVENT_SOURCE, EventType.SEEK_UPDATE))
		EventBus.send(SystemEvent(EVENT_SOURCE, EventType.PAUSE))
	}

	private fun playPause(play: Boolean) {
		if (play) {
			// the track of the previous session may have failed to load (e.g. the SD card wasn't mounted yet)
			if (!prepared && State.Track.exists) restoreState()
			startPlayback()

		} else {
			stopPlayback(abandonFocus = true)
		}
	}

	private fun registerNoisyReceiver() {
		if (noisyReceiverRegistered) return

		registerReceiver(noisyReceiver, noisyIntentFilter)
		noisyReceiverRegistered = true
	}
	private fun unregisterNoisyReceiver() {
		if (!noisyReceiverRegistered) return

		unregisterReceiverSafe(noisyReceiver)
		noisyReceiverRegistered = false
	}

	private fun applyPlaybackSpeed() {
		val speed = State.playbackSpeed
		try {
			if (player.playbackParams.speed != speed) player.playbackParams = player.playbackParams.setSpeed(speed)

		} catch (e: Exception) {
			Log.d(TAG, "applyPlaybackSpeed: ${e.message}")
		}
	}

	private fun updatePlaybackSpeed(speed: Float = 1F) {
		if (!prepared) return

		// the store reports an IllegalStateException crashes over here, so try/catch that sumbitch!
		try {
			val wasPaused = !player.isPlaying
			player.playbackParams = player.playbackParams.setSpeed(speed)

			// apparently, setting the playback speed while paused, resumes playback, so force it here.
			// no need to send any further notifications/events, so directly call the player's pause function
			if (wasPaused && player.isPlayingSafe) player.playPause(false)
		}
		catch (e: Exception) {
			Log.d(TAG, "updatePlaybackSpeed: ${e.message}")
		}
	}

	private fun playNext() {
		if (State.Track.hasChapters) {
			val nextChapter = State.Track.chapters.getNextChapter(player.currentPositionSafe.toLong())
			if (nextChapter != null) {
				updateSeek(nextChapter.startTime.toInt())
				if (!player.isPlayingSafe) playPause(true)
				return
			}
		}

		playStep(State.playlist.next(false))
	}
	private fun playPrev() {
		if (State.Track.hasChapters) {
			val prevChapter = State.Track.chapters.getPrevChapter(player.currentPositionSafe.toLong())
			if (prevChapter != null) {
				updateSeek(prevChapter.startTime.toInt())
				if (!player.isPlayingSafe) playPause(true)
				return
			}
		}

		playStep(State.playlist.previous())
	}

	private fun playDirectoryNext() {
		playStep(State.playlist.nextDirectory(wrap = true))
	}
	private fun playDirectoryPrev() {
		playStep(State.playlist.previousDirectory(wrap = true))
	}

	// seek
	private fun updateSeek(mils: Int) {
		if (!prepared) return

		try {
			player.seekTo(mils.coerceIn(0, player.durationSafe))
		} catch (e: Exception) {
			Log.d(TAG, "updateSeek: ${e.message}")
		}
		sendSingleSeekUpdate()
		EventBus.send(SystemEvent(EVENT_SOURCE, EventType.SEEK_UPDATE_USER)) // the session needs to know about jumps
	}
	private fun sendSeekUpdates(toggleDispatch: Boolean = true) {
		Moirai.MAIN.removeCallbacks(seekTicker)
		if (toggleDispatch) Moirai.MAIN.post(seekTicker)
	}

	private fun fastForward() {
		updateSeek(player.currentPositionSafe + State.seekJump * 1000)
	}
	private fun rewind() {
		updateSeek(player.currentPositionSafe - State.seekJump * 1000)
	}

	// used to update the seek (used for when the playback is stopped but the user changes seek)
	private fun sendSingleSeekUpdate() {
		if (!prepared) return

		State.Track.seek = player.currentPositionSafe
		EventBus.send(SystemEvent(EVENT_SOURCE, EventType.SEEK_UPDATE))
	}

	@SuppressLint("QueryPermissionsNeeded")
	private fun eq() {
		val activity = State.activity.get() ?: return
		val intent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
		intent.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, player.audioSessionId)
		intent.putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)

		if (intent.resolveActivity(packageManager) != null) startActivityForResult(activity, intent, 0, null)
		else Toast.makeText(this,resources.getString(R.string.noEqualizer),Toast.LENGTH_SHORT).show()
	}

	private fun sendAudioEffectControl(play: Boolean = false) {
		val action = if (play) AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION else AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION

		val intent = Intent(action)
		intent.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, player.audioSessionId)
		intent.putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
		sendBroadcast(intent)
	}

	// pause playback on audio focus loss, and pick it up again when a short interruption is over
	override fun onAudioFocusChange(focusChange: Int) {
		when (focusChange) {
			AudioManager.AUDIOFOCUS_GAIN -> {
				if (resumeOnFocusGain) startPlayback()
			}
			AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
				val wasPlaying = player.isPlayingSafe
				stopPlayback(abandonFocus = false) // keep the request, otherwise we won't be told when the focus is back
				resumeOnFocusGain = wasPlaying
			}
			else -> stopPlayback(abandonFocus = true)
		}
	}

	// on playback completion
	override fun onCompletion(mp: MediaPlayer) {
		// sometimes onComplete is called when it's not actually on complete!!
		// I imagine that this happens due to some race condition where the next track is already loaded, then this hits!!
		if (!prepared || mp.currentPositionSafe <= ON_COMPLETION_THRESHOLD) return

		// the lyrics of this track are being worked on...stay put
		if (State.isEditingLyrics) {
			updateSeek(0)
			stopPlayback(abandonFocus = true)
			return
		}

		val step = State.playlist.next(true) ?: return

		// when there's nothing left to play, the first track is loaded...and that's it
		playStep(step, start = !step.wrapped)
	}

	// event bus handler
	override fun receive(data: EventBus.EventData) {
		if (data !is SystemEvent || data.source == EVENT_SOURCE) return

		when (data.type) {
			EventType.APP_FOREGROUNDED -> startForegroundSafe()
			EventType.PLAY_ITEM -> playTrack(data.extras)
			EventType.PLAY -> playPause(true)
			EventType.PAUSE -> playPause(false)
			EventType.SEEK_UPDATE -> data.extras.toIntOrNull()?.let { updateSeek(it) }
			EventType.FF -> fastForward()
			EventType.RW -> rewind()
			EventType.PLAYBACK_SPEED -> updatePlaybackSpeed(State.playbackSpeed)
			EventType.EQ -> eq()
			EventType.SLEEP_TIMER_FINISH -> if (player.isPlayingSafe) playPause(false)

			// playlist stuff
			EventType.CYCLE_REPEAT -> { State.playlist.cycleRepeatMode() }
			EventType.CYCLE_SHUFFLE -> { State.playlist.toggleShuffle() }
			EventType.PLAY_PREVIOUS -> playPrev()
			EventType.PLAY_NEXT -> playNext()
			EventType.PLAY_SELECTED -> playTrack(State.playlist.getTrackByIndex(0), false)
			EventType.PLAY_NEXT_DIRECTORY -> playDirectoryNext()
			EventType.PLAY_PREVIOUS_DIRECTORY -> playDirectoryPrev()
		}
	}

	override fun onBind(intent: Intent?): IBinder? { return null }

	companion object {
		private const val TAG = "PlaybackManager"
		private const val EVENT_SOURCE = EventSource.SERVICE
		private const val SEEK_UPDATE_PERIOD = 1000L
		private const val SEEK_PERSIST_TICKS = 10 // the seek is saved every 10 seconds during playback (and whenever playback stops)
		private const val ON_COMPLETION_THRESHOLD = 1000L
		private const val MAX_SKIPS = 5

		private var instance: PlaybackManager? = null

		val isPlaying: Boolean
			get() = instance?.let { it.prepared && it.player.isPlayingSafe } ?: false

		// the up-to-the-millisecond position (the seek in the State is only updated every second)
		fun getCurrentPosition(): Int {
			return instance?.takeIf { it.prepared }?.player?.currentPositionSafe ?: State.Track.seek
		}

		private fun registerSelf(i: PlaybackManager) {
			instance = i
		}
		private fun unregisterSelf(i: PlaybackManager) {
			if (instance === i) instance = null
		}
	}
}
