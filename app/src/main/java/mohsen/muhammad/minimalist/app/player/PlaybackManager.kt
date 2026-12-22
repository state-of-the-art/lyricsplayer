package mohsen.muhammad.minimalist.app.player

import android.annotation.SuppressLint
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
import android.os.Bundle
import android.os.PowerManager
import android.support.v4.media.MediaBrowserCompat
import android.util.Log
import android.widget.Toast
import androidx.core.app.ActivityCompat.startActivityForResult
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media.MediaBrowserServiceCompat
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
import mohsen.muhammad.minimalist.data.files.OpenedTrack
import mohsen.muhammad.minimalist.data.files.getNextChapter
import mohsen.muhammad.minimalist.data.files.getPrevChapter
import java.io.File
import java.util.ArrayDeque


/**
 * Created by muhammad.mohsen on 11/3/2018.
 * A foreground service that's actually responsible for playing the music
 *
 * It's also what the player is to everything that controls it from the outside (a car, a headset, a watch, the system's media controls):
 * a media browser service, through which they get to the media session, and look around the library (see MediaLibrary).
 * Those may be the ones to start it: a media button does when the player isn't running (see MediaButtonReceiver in the manifest).
 */

class PlaybackManager :
	MediaBrowserServiceCompat(),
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

	private var started = false // as opposed to only being bound to (by something that's looking around the library)
	private var foregrounded = false

	// The UI's service lives for as long as the UI's task does (see onTaskRemoved). Without the UI (it was a headset, or a car that started the player),
	// nobody's there to close it...so it closes itself once nothing has been playing for a while. A media button starts it again, right where it left off.
	private val idleStop = Runnable {
		if (isIdle) stop()
	}
	private val isIdle: Boolean
		get() = started && !hasUi && !resumeOnFocusGain && !(prepared && player.isPlayingSafe)

	private val hasUi: Boolean
		get() = State.activity.get()?.isDestroyed == false

	// the requests for the track that playback would pick up from, which are waiting for its metadata to be read (see onLoadChildren)
	private val pendingRecentResults = ArrayList<Result<MutableList<MediaBrowserCompat.MediaItem>>>()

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
				scheduleIdleStop()
				true
			}
		}

		audioFocusHandler = AudioFocusHandler(this, this) // audio focus loss
		sessionManager = MediaSessionManager(applicationContext)
		sessionToken = sessionManager.token // (for the media browsers)
		notificationManager = MediaNotificationManager(applicationContext, sessionManager.token)

		restoreState()
	}

	override fun onDestroy() {
		Moirai.MAIN.removeCallbacks(idleStop)
		pendingRecentResults.clear()
		notificationManager.deactivate()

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
		started = true
		notificationManager.activate()
		startForegroundSafe()

		// it's a media button that the service was started for (a headset, a car): the session knows what to do about it
		if (intent?.action == Intent.ACTION_MEDIA_BUTTON) sessionManager.handleMediaButton(intent)

		handlePendingEvents() // what the UI asked for before the service was there to hear it
		scheduleIdleStop()

		return super.onStartCommand(intent, flags, startId)
	}

	private fun handlePendingEvents() {
		while (true) EventBus.send(pendingEvents.poll() ?: break)
	}

	// Playback needs a service that's there to stay (started, and in the foreground)...which isn't the case when something was only looking around
	// the library through it (a car that now asks for a track), or when it couldn't be put in the foreground back when it was started
	private fun ensureStarted() {
		if (!started) {
			try {
				ContextCompat.startForegroundService(this, Intent(this, PlaybackManager::class.java))
				started = true
				notificationManager.activate()

			} catch (e: Exception) { // not allowed from the background, unless it's in response to a media button, or a media controller...which it should be
				Log.e(TAG, "ensureStarted", e)
				return
			}
		}
		startForegroundSafe()
	}

	// The UI was closed (swiped away from the recents), and the player goes with it.
	// (it's done here, as opposed to "stopWithTask" in the manifest: that one leaves a service that something is still bound to playing, with nothing to close it)
	override fun onTaskRemoved(rootIntent: Intent?) {
		stopPlayback(abandonFocus = true)
		stop()
	}

	private fun scheduleIdleStop() {
		Moirai.MAIN.removeCallbacks(idleStop)
		if (isIdle) Moirai.MAIN.postDelayed(idleStop, IDLE_STOP_DELAY)
	}

	// (what's bound to the service keeps it around, just not in the foreground, and without the notification)
	private fun stop() {
		started = false
		foregrounded = false
		Moirai.MAIN.removeCallbacks(idleStop)

		ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
		notificationManager.deactivate()
		stopSelf()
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
		ensureStarted()

		applyPlaybackSpeed() // the speed is forgotten whenever a new track is loaded
		player.playPause(true)
		sendAudioEffectControl(true)
		sendSeekUpdates(true)

		EventBus.send(SystemEvent(EVENT_SOURCE, EventType.PLAY))
		scheduleIdleStop()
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
		scheduleIdleStop()
	}

	private fun playPause(play: Boolean) {
		if (play) {
			// the track of the previous session may have failed to load (e.g. the SD card wasn't mounted yet)
			if (!prepared && State.Track.exists) restoreState()

			// nothing to pick up from (nothing was ever played, or it's gone): the library is played from the top
			if (!prepared && !State.Track.exists) {
				val first = MediaLibrary.firstTrack()
				if (first != null) {
					playTrack(first)
					return
				}
			}

			startPlayback()

		} else {
			stopPlayback(abandonFocus = true)
		}
	}

	// "play <something>", as heard by an assistant: the track (or the directory) that goes by that name is played.
	// When there's no such thing (or nothing in particular was asked for: "play some music"), playback picks up from where it was
	private fun playFromSearch(query: String) {
		Moirai.BG.post {
			val track = if (query.isBlank()) null else MediaLibrary.find(query)

			Moirai.MAIN.post main@{
				if (instance !== this) return@main // the service is gone

				if (track != null) playTrack(track)
				else if (!player.isPlayingSafe) playPause(true)
			}
		}
	}

	// what was opened from another app is where the explorer goes (as if the user went there, and picked it)
	private fun showInExplorer(path: String) {
		val directory = File(path).parentFile ?: return

		if (OpenedTrack.isCopy(this, path)) return // (that one isn't anywhere the explorer goes)
		if (State.isSelectModeActive || State.isSearchModeActive) return // don't pull the rug from under the user
		if (State.currentDirectory.absolutePath == directory.absolutePath) return

		State.currentDirectory = directory
		EventBus.send(SystemEvent(EVENT_SOURCE, EventType.DIR_CHANGE))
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
				scheduleIdleStop() // (not while it's waiting to pick the playback up again)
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
		if (data !is SystemEvent) return

		if (data.type == EventType.METADATA_UPDATE) sendRecentResults()
		if (data.source == EVENT_SOURCE) return

		when (data.type) {
			EventType.APP_FOREGROUNDED -> if (started) startForegroundSafe()
			EventType.PLAY_ITEM -> {
				playTrack(data.extras)
				if (data.source == EventSource.INTENT) showInExplorer(data.extras)
			}
			EventType.PLAY_SEARCH -> playFromSearch(data.extras)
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

	// region the library, for what controls the player from the outside (see MediaLibrary)

	override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot? {
		if (!MediaLibrary.isTrusted(this, clientPackageName, clientUid)) return null // (it's not let in at all)

		// the system's media controls offer to pick the playback up when the player isn't running (e.g. after a restart)
		if (rootHints?.getBoolean(BrowserRoot.EXTRA_RECENT) == true) {
			return BrowserRoot(MediaLibrary.RECENT_ROOT, Bundle().apply { putBoolean(BrowserRoot.EXTRA_RECENT, true) })
		}

		return BrowserRoot(MediaLibrary.ROOT, null)
	}

	override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaBrowserCompat.MediaItem>>) {
		when (parentId) {
			MediaLibrary.RECENT_ROOT -> {
				// (a service that was just created is still reading the tags, and the album art of the track)
				if (State.Track.isLoaded || !State.Track.exists) {
					result.sendResult(MediaLibrary.recent())

				} else {
					result.detach()
					pendingRecentResults.add(result)
				}
			}

			else -> {
				result.detach()
				Moirai.BG.post {
					val children = MediaLibrary.children(parentId)
					Moirai.MAIN.post { result.sendResult(children) }
				}
			}
		}
	}

	private fun sendRecentResults() {
		if (pendingRecentResults.isEmpty()) return

		val recent = MediaLibrary.recent()
		pendingRecentResults.forEach { it.sendResult(ArrayList(recent)) }
		pendingRecentResults.clear()
	}

	// endregion

	companion object {
		private const val TAG = "PlaybackManager"
		private const val EVENT_SOURCE = EventSource.SERVICE
		private const val SEEK_UPDATE_PERIOD = 1000L
		private const val SEEK_PERSIST_TICKS = 10 // the seek is saved every 10 seconds during playback (and whenever playback stops)
		private const val ON_COMPLETION_THRESHOLD = 1000L
		private const val MAX_SKIPS = 5
		private const val IDLE_STOP_DELAY = 10 * 60 * 1000L // how long a player that nothing but a headset/car is using stays around with nothing playing

		private var instance: PlaybackManager? = null

		// what the UI asked for before the service was there to hear it (see start)
		private val pendingEvents = ArrayDeque<SystemEvent>()

		/**
		 * Starts the service for the UI.
		 * An event that's sent to a service that's still starting is lost. So what's asked of it right away (e.g. to play what was opened
		 * from another app) is given here, and it's handled as soon as the service is up (or right away, when it already is)
		 */
		fun start(context: Context, event: SystemEvent? = null) {
			if (event != null) pendingEvents.add(event)

			try {
				ContextCompat.startForegroundService(context, Intent(context, PlaybackManager::class.java))

			} catch (e: Exception) { // the app isn't in the foreground anymore (it took a while to get here)
				Log.e(TAG, "start", e)
				instance?.handlePendingEvents() ?: pendingEvents.clear()
			}
		}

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
