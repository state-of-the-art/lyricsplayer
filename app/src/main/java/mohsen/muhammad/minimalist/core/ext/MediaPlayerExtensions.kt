package mohsen.muhammad.minimalist.core.ext

import android.media.MediaPlayer
import java.util.*
import java.util.concurrent.TimeUnit

/**
 * Created by muhammad.mohsen on 2/17/2019.
 * Contains functions that encapsulate MediaPlayer's crappy API
 */

fun MediaPlayer.playPause(play: Boolean) {
	try {
		if (play) start()
		else pause()

	} catch (e: Exception) {
		e.printStackTrace()
	}
}

// returns whether the source is ready to be played
fun MediaPlayer.prepareSource(path: String): Boolean {
	return try {
		reset()
		setDataSource(path)
		prepare()
		true

	} catch (e: Exception) {
		e.printStackTrace()
		false
	}
}

val MediaPlayer?.isPlayingSafe: Boolean
	get() {
		if (this == null) return false

		return try {
			isPlaying

		} catch (e: Exception) {
			false
		}
	}

val MediaPlayer.currentPositionSafe: Int
	get() {
		return try {
			currentPosition
		} catch (e: Exception) {
			0
		}
	}

val MediaPlayer.durationSafe: Int
	get() {
		return try {
			duration.coerceAtLeast(0)
		} catch (e: Exception) {
			0
		}
	}

fun formatMillis(durationMillis: Long): String {
	val hours = TimeUnit.MILLISECONDS.toHours(durationMillis)
	val minutes = TimeUnit.MILLISECONDS.toMinutes(durationMillis) % 60
	val seconds = TimeUnit.MILLISECONDS.toSeconds(durationMillis) % 60

	return if (hours > 0) String.format(Locale("US"), "%02d:%02d:%02d", hours, minutes, seconds)
	else String.format(Locale("US"), "%02d:%02d", minutes, seconds)
}