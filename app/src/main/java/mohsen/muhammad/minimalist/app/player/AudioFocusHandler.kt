package mohsen.muhammad.minimalist.app.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * Created by muhammad.mohsen on 4/7/2019.
 * Handles audio focus requests, it is fucking infuriating!!
 * Thanks #google
 * https://developer.android.com/guide/topics/media-apps/audio-focus
 */

class AudioFocusHandler(audioFocusChangeListener: AudioManager.OnAudioFocusChangeListener, context: Context) {

	private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

	private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).run {
		setAudioAttributes(AudioAttributes.Builder().run {
			setUsage(AudioAttributes.USAGE_MEDIA)
			setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
			build()
		})

		setOnAudioFocusChangeListener(audioFocusChangeListener)
		setAcceptsDelayedFocusGain(false)
		build()
	}

	// request audio focus
	fun request(): Int {
		return audioManager.requestAudioFocus(focusRequest)
	}

	// abandon audio focus
	fun abandon(): Int {
		return audioManager.abandonAudioFocusRequest(focusRequest)
	}
}
