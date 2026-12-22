package mohsen.muhammad.minimalist.app.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.session.MediaButtonReceiver
import mohsen.muhammad.minimalist.app.main.MainActivity
import mohsen.muhammad.minimalist.core.Moirai
import mohsen.muhammad.minimalist.core.evt.EventBus
import mohsen.muhammad.minimalist.data.EventSource
import mohsen.muhammad.minimalist.data.EventType
import mohsen.muhammad.minimalist.data.Playlist
import mohsen.muhammad.minimalist.data.State
import mohsen.muhammad.minimalist.data.SystemEvent

/**
 * Created by muhammad.mohsen on 5/11/2019.
 * https://developer.android.com/guide/topics/media-apps/working-with-a-media-session
 * https://developer.android.com/guide/topics/media-apps/mediabuttons
 * Thanks, Google!!
 *
 * The session is how the player is controlled from the outside: the lock screen, the notification, a headset, a car, a watch, an assistant
 */
class MediaSessionManager(context: Context): MediaSessionCompat.Callback(), EventBus.Subscriber {

	private val stateBuilder = PlaybackStateCompat.Builder().setActions(SUPPORTED_ACTIONS)
	private val metadataBuilder = MediaMetadataCompat.Builder()

	// (the session finds the receiver of the media buttons in the manifest on its own: that's what starts the player when it isn't running)
	private val mediaSession: MediaSessionCompat = MediaSessionCompat(context, TAG).apply {
		setCallback(this@MediaSessionManager)

		// what the system's media controls open (the request code keeps it apart from the notification's, which cancels its previous ones)
		setSessionActivity(PendingIntent.getActivity(context, SESSION_ACTIVITY_REQUEST, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
	}

	val token: MediaSessionCompat.Token = mediaSession.sessionToken

	init {
		// a session that doesn't say what it can do isn't given the media buttons
		// ...and that includes the very button that the player was started by (a headset, a car)
		updateState()
		updateModes()
		mediaSession.isActive = true

		EventBus.subscribe(this)
	}

	fun release() {
		mediaSession.isActive = false
		mediaSession.release()
	}

	/** Passes on the media button that the service was started with (see MediaButtonReceiver in the manifest) */
	fun handleMediaButton(intent: Intent) {
		MediaButtonReceiver.handleIntent(mediaSession, intent)
	}

	// media button callbacks
	override fun onPlay() {
		super.onPlay()
		EventBus.send(SystemEvent(EventSource.SESSION, EventType.PLAY))
	}
	override fun onPause() {
		super.onPause()
		EventBus.send(SystemEvent(EventSource.SESSION, EventType.PAUSE))
	}
	override fun onStop() {
		super.onStop()
		EventBus.send(SystemEvent(EventSource.SESSION, EventType.PAUSE))
	}
	override fun onSkipToNext() {
		super.onSkipToNext()
		EventBus.send(SystemEvent(EventSource.SESSION, EventType.PLAY_NEXT))
	}
	override fun onSkipToPrevious() {
		super.onSkipToPrevious()
		EventBus.send(SystemEvent(EventSource.SESSION, EventType.PLAY_PREVIOUS))
	}
	override fun onFastForward() {
		EventBus.send(SystemEvent(EventSource.SESSION, EventType.FF))
	}
	override fun onRewind() {
		EventBus.send(SystemEvent(EventSource.SESSION, EventType.RW))
	}

	override fun onSeekTo(pos: Long) {
		EventBus.send(SystemEvent(EventSource.SESSION, EventType.SEEK_UPDATE, pos.toString()))
		receive(SystemEvent(EventSource.SESSION, EventType.SEEK_UPDATE_USER))

	}

	// something was picked in the library (see MediaLibrary), e.g. on the screen of a car
	override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
		val track = MediaLibrary.trackOf(mediaId) ?: return
		EventBus.send(SystemEvent(EventSource.SESSION, EventType.PLAY_ITEM, track))
	}

	// "play <something>", as heard by an assistant
	override fun onPlayFromSearch(query: String?, extras: Bundle?) {
		EventBus.send(SystemEvent(EventSource.SESSION, EventType.PLAY_SEARCH, query.orEmpty()))
	}

	// repeat, and shuffle (a car may have buttons for those)
	override fun onSetRepeatMode(repeatMode: Int) {
		State.playlist.repeat = when (repeatMode) {
			PlaybackStateCompat.REPEAT_MODE_ONE -> Playlist.RepeatMode.REPEAT_ONE
			PlaybackStateCompat.REPEAT_MODE_ALL, PlaybackStateCompat.REPEAT_MODE_GROUP -> Playlist.RepeatMode.ACTIVE
			else -> Playlist.RepeatMode.INACTIVE
		}
		updateModes()
	}
	override fun onSetShuffleMode(shuffleMode: Int) {
		val shuffle = shuffleMode != PlaybackStateCompat.SHUFFLE_MODE_NONE
		if (State.playlist.shuffle != shuffle) State.playlist.shuffle = shuffle // (setting it reshuffles)
		updateModes()
	}

	override fun receive(data: EventBus.EventData) {
		if (data !is SystemEvent) return

		// (the service is told before the session is, so the modes are already changed by now)
		if (data.type == EventType.CYCLE_REPEAT || data.type == EventType.CYCLE_SHUFFLE) {
			updateModes()
			return
		}

		if (!SUPPORTED_EVENTS.contains(data.type)) return

		updateState()

		// there was a check here that prevented updating the metadata except for a couple of events
		// not updating the metadata, I think, causes an issue where the notification seekbar stops working (on Android 10, at least)
		// to repro, select a track with album art, close the app, open it again, seek from the app's UI, play, check the notification
		if (!intArrayOf(EventType.METADATA_UPDATE, EventType.PLAY, EventType.SEEK_UPDATE_USER).contains(data.type)) return

		// metadata
		Moirai.BG.post {
			metadataBuilder.apply {
				putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, State.Track.path) // what it is in the library (see MediaLibrary)
				putString(MediaMetadataCompat.METADATA_KEY_TITLE, State.Track.title)
				putString(MediaMetadataCompat.METADATA_KEY_ARTIST, State.Track.artist)
				putString(MediaMetadataCompat.METADATA_KEY_ALBUM, State.Track.album)
				putLong(MediaMetadataCompat.METADATA_KEY_DURATION, State.Track.duration)
				putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, State.Track.albumArt)
			}

			mediaSession.isActive = true
			mediaSession.setMetadata(metadataBuilder.build()) // will this blow up in my face??...it didn't
		}
	}

	// the session is told what's actually going on (as opposed to what was asked for)
	private fun updateState() {
		val isPlaying = State.isPlaying
		stateBuilder.setState(if (isPlaying) PLAYING else PAUSED, PlaybackManager.getCurrentPosition().toLong(), if (isPlaying) State.playbackSpeed else 0F)
		mediaSession.setPlaybackState(stateBuilder.build())
	}

	private fun updateModes() {
		mediaSession.setRepeatMode(when (State.playlist.repeat) {
			Playlist.RepeatMode.REPEAT_ONE -> PlaybackStateCompat.REPEAT_MODE_ONE
			Playlist.RepeatMode.ACTIVE -> PlaybackStateCompat.REPEAT_MODE_ALL
			else -> PlaybackStateCompat.REPEAT_MODE_NONE
		})
		mediaSession.setShuffleMode(if (State.playlist.shuffle) PlaybackStateCompat.SHUFFLE_MODE_ALL else PlaybackStateCompat.SHUFFLE_MODE_NONE)
	}

	companion object {
		private const val TAG = "LyricsPlayer"
		private const val SESSION_ACTIVITY_REQUEST = 1

		const val PLAYING = PlaybackStateCompat.STATE_PLAYING
		const val PAUSED = PlaybackStateCompat.STATE_PAUSED

		private const val SUPPORTED_ACTIONS = PlaybackStateCompat.ACTION_PLAY or
				PlaybackStateCompat.ACTION_PLAY_PAUSE or
				PlaybackStateCompat.ACTION_PAUSE or
				PlaybackStateCompat.ACTION_STOP or
				PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
				PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
				PlaybackStateCompat.ACTION_FAST_FORWARD or
				PlaybackStateCompat.ACTION_REWIND or
				PlaybackStateCompat.ACTION_SEEK_TO or
				PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID or
				PlaybackStateCompat.ACTION_PLAY_FROM_SEARCH or
				PlaybackStateCompat.ACTION_SET_REPEAT_MODE or
				PlaybackStateCompat.ACTION_SET_SHUFFLE_MODE

		private val SUPPORTED_EVENTS = intArrayOf(
				EventType.METADATA_UPDATE,
				EventType.TRACK_CHANGE,
				EventType.PLAY,
				EventType.PAUSE,
				EventType.PLAYBACK_SPEED,
				EventType.SEEK_UPDATE_USER)
	}
}
