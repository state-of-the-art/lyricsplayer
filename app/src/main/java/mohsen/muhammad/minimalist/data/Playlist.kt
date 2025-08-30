package mohsen.muhammad.minimalist.data

import android.content.SharedPreferences
import mohsen.muhammad.minimalist.core.evt.EventBus
import mohsen.muhammad.minimalist.core.ext.put
import mohsen.muhammad.minimalist.data.files.FileCache
import java.io.File
import java.util.Collections
import java.util.concurrent.ThreadLocalRandom
import android.util.Log
import mohsen.muhammad.minimalist.app.player.PlaybackManager

/**
 * Created by muhammad.mohsen on 11/3/2018.
 * Holds playlist items, information about the playlist (shuffle, repeat modes, current index...
 */

class Playlist(private val preferences: SharedPreferences) {

	private val tracks: ArrayList<String> = preferences.getString(State.Key.PLAYLIST, null)?.split(";")
		?.let { ArrayList(it) }
		?: ArrayList()

	private var index: Int = 0 // current index

	// stored attributes
	var repeat: Int
		get() = preferences.getInt(State.Key.REPEAT, RepeatMode.INACTIVE)
		set(value) = preferences.put(State.Key.REPEAT, value)

	var shuffle: Boolean
		get() = preferences.getBoolean(State.Key.SHUFFLE, false)
		set(value) = preferences.put(State.Key.SHUFFLE, value)

	fun updateItems(trackPath: String) {
		val tracks = FileCache.getMediaPathsByPath(trackPath)
		index = tracks.indexOf(trackPath)

		updateItems(tracks)
	}

	fun updateItems(items: List<String>, append: Boolean = false) {
		if (!append) tracks.clear()
		tracks.addAll(items)

		preferences.put(State.Key.PLAYLIST, items.joinToString(";"))
	}

	fun contains(track: String): Boolean {
		return tracks.contains(track)
	}

	fun getPreviousTrack(): String? {
		if (tracks.size == 0) return null

		when {
			shuffle -> index = ThreadLocalRandom.current().nextInt(0, tracks.size) // first, check the shuffle state
			index > 0 -> index-- // then, if we're not at the first track of the playlist, decrement by one!
			else -> index = tracks.size - 1 // otherwise, rotate the index to the end of the list
		}

		return tracks.getOrNull(index)
	}

	// the onComplete param indicates whether we're requesting the next track upon completion of playing the current track,
	// or by clicking the "Next" button
	fun getNextTrack(onComplete: Boolean): String? {
		if (tracks.size == 0) return null

		when {
			// first, check the shuffle state
			shuffle -> index = ThreadLocalRandom.current().nextInt(0, tracks.size) // nextInt is exclusive.

			// then the repeat stuff
			repeat == RepeatMode.REPEAT_ONE -> return tracks.getOrNull(index) // if the index was out-of-bounds, return null
			repeat == RepeatMode.ACTIVE -> {
				Log.d("RecursiveNextTrack", "Repeat active: $index")
				index = (index + 1) % tracks.size
				return tracks.getOrNull(index)
			}
			repeat == RepeatMode.INACTIVE -> {
				Log.d("RecursiveNextTrack", "Repeat inactive: $index")
				index = (index + 1) % tracks.size
				if (index == 0) {
					// It played the whole folder, so looking for the next one
					val trackFile = getNextRecursiveTrack(State.currentDirectory)
					if (trackFile != null) {
						// Updating player & playlist with the new directory
						EventBus.send(
							SystemEvent(
								EventSource.EXPLORER,
								EventType.PLAY_ITEM,
								trackFile.absolutePath
							)
						)
					} else {
						Log.e("getNextTrack", "Unable to find next track to play")
					}
					return trackFile?.absolutePath
				}
			}
		}

		return tracks.getOrNull(index)
	}

	private fun lookUpTrackInDir(dir: File): File? {
		val items = FileCache.getExplorerFilesByDirectory(dir)
		for (i in items) {
			if ( i.isDirectory ) {
				val track = lookUpTrackInDir(i)
				if (track != null) {
					return track
				}
			} else {
				return i
			}
		}
		return null
	}

	private fun getNextRecursiveTrack(dir: File): File? {
		var currentDir = dir
		// Locating the next directory
		while ( currentDir.absolutePath != "/storage/emulated/0/Music" ) {
			// TODO: Do something when the list ended and we need to start from the beginning
			val parentDir = currentDir.parentFile ?: break
			val items = parentDir.let { FileCache.getExplorerFilesByDirectory(it) }

			// Finding the current directory in items list as a starting point
			var foundCurrentDir = false
			for (i in items) {
				Log.d("RecursiveNextTrack", "Looking file: " + i.path)
				if (!foundCurrentDir) {
					if (currentDir.name == i.name) {
						// We found the current dir - now we can find next one
						foundCurrentDir = true
					}
					continue
				}

				// Looking for the next in line
				val track = lookUpTrackInDir(i)
				if (track != null) {
					return track
				}
			}
			if (!foundCurrentDir) {
				// The current dir was not found - maybe was removed?
				Log.w("RecursiveNextTrack", "Unable to find the current dir: " + currentDir.name + " in " + parentDir.absolutePath)
			}
			// No luck with current leaf - going deeper
			currentDir = parentDir
		}
		return null // No next track found
	}

	fun getTrackByIndex(index: Int): String? {
		return tracks.getOrNull(index)
	}

	// sets the index of the current track (may return -1 if the track was deleted for example)
	fun setTrack(currentTrackPath: String) {
		index = tracks.indexOf(currentTrackPath)
	}

	fun toggleShuffle() {
		shuffle = !shuffle
	}
	fun cycleRepeatMode() {
		repeat = RepeatMode.list[(repeat + 1) % RepeatMode.list.size]
	}

	fun isEmpty() = tracks.isEmpty()

	object RepeatMode {
		const val INACTIVE = 0 // inactive
		const val ACTIVE = 1 // active
		const val REPEAT_ONE = 2 // repeat-one

		val list = arrayOf(INACTIVE, ACTIVE, REPEAT_ONE)
	}
}
