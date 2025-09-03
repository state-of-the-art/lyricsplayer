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
			else -> {
				// At the beginning of the playlist
				when (repeat) {
					RepeatMode.REPEAT_ONE -> return tracks.getOrNull(index) // if the index was out-of-bounds, return null
					RepeatMode.ACTIVE -> {
						Log.d("RecursivePrevTrack", "Repeat active: $index")
						index = tracks.size - 1
						return tracks.getOrNull(index)
					}
					RepeatMode.INACTIVE -> {
						Log.d("RecursivePrevTrack", "Repeat inactive: $index")
						// It reached the beginning of the folder, so looking for the previous one
						val trackFile = getPreviousRecursiveTrack(State.currentDirectory)
						if (trackFile != null) {
							// Updating player & playlist with the new directory
							EventBus.send(
								SystemEvent(
									EventSource.EXPLORER,
									EventType.PLAY_ITEM,
									trackFile.absolutePath
								)
							)
							return trackFile.absolutePath
						} else {
							Log.e("getPreviousTrack", "Unable to find previous track to play")
							// If no previous track found, wrap to the end of current playlist
							index = tracks.size - 1
							return tracks.getOrNull(index)
						}
					}
				}
			}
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

	private fun lookUpFirstTrackInDir(dir: File): File? {
		val items = FileCache.getExplorerFilesByDirectory(dir)
		for (i in items) {
			if (i.isDirectory) {
				val track = lookUpFirstTrackInDir(i)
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
		Log.d("RecursiveNextTrack", "Looking for next track from directory: ${dir.absolutePath}")
		
		// Get all directories in depth-first order starting from music root
		val allDirs = getAllDirectoriesInOrder(File(State.musicDirectory))
		
		// Find current directory index
		val currentIndex = allDirs.indexOfFirst { it.absolutePath == dir.absolutePath }
		if (currentIndex == -1) {
			Log.w("RecursiveNextTrack", "Current directory not found in music directory tree")
			// Fallback: start from beginning
			return lookUpFirstTrackInDir(File(State.musicDirectory))
		}
		
		// Look for next directory with tracks
		for (i in (currentIndex + 1) until allDirs.size) {
			val nextDir = allDirs[i]
			val track = lookUpFirstTrackInDir(nextDir)
			if (track != null) {
				Log.d("RecursiveNextTrack", "Found next track: ${track.absolutePath}")
				return track
			}
		}
		
		// If we've reached the end, wrap around to the beginning
		Log.d("RecursiveNextTrack", "Reached end, wrapping to beginning")
		return lookUpFirstTrackInDir(File(State.musicDirectory))
	}
	
	private fun getAllDirectoriesInOrder(rootDir: File): List<File> {
		val result = mutableListOf<File>()
		collectDirectoriesDepthFirst(rootDir, result)
		return result
	}
	
	private fun collectDirectoriesDepthFirst(dir: File, result: MutableList<File>) {
		if (!dir.exists() || !dir.isDirectory) return
		
		val items = FileCache.getExplorerFilesByDirectory(dir)
		val directories = items.filter { it.isDirectory }
		val hasFiles = items.any { !it.isDirectory }
		
		// First, recursively collect all subdirectories
		for (subDir in directories) {
			collectDirectoriesDepthFirst(subDir, result)
		}
		
		// Then add current directory if it has files
		if (hasFiles) {
			result.add(dir)
		}
	}

	private fun getPreviousRecursiveTrack(dir: File): File? {
		Log.d("RecursivePrevTrack", "Looking for previous track from directory: ${dir.absolutePath}")
		
		// Get all directories in depth-first order starting from music root
		val allDirs = getAllDirectoriesInOrder(File(State.musicDirectory))
		
		// Find current directory index
		val currentIndex = allDirs.indexOfFirst { it.absolutePath == dir.absolutePath }
		if (currentIndex == -1) {
			Log.w("RecursivePrevTrack", "Current directory not found in music directory tree")
			// Fallback: start from end
			return lookUpLastTrackInDir(File(State.musicDirectory))
		}
		
		// Look for previous directory with tracks (going backwards)
		for (i in (currentIndex - 1) downTo 0) {
			val prevDir = allDirs[i]
			val track = lookUpLastTrackInDir(prevDir)
			if (track != null) {
				Log.d("RecursivePrevTrack", "Found previous track: ${track.absolutePath}")
				return track
			}
		}
		
		// If we've reached the beginning, wrap around to the end
		Log.d("RecursivePrevTrack", "Reached beginning, wrapping to end")
		return lookUpLastTrackInDir(File(State.musicDirectory))
	}

	private fun lookUpLastTrackInDir(dir: File): File? {
		val items = FileCache.getExplorerFilesByDirectory(dir)
		// Process in reverse order to find the last track
		for (i in items.reversed()) {
			if (i.isDirectory) {
				val track = lookUpLastTrackInDir(i)
				if (track != null) {
					return track
				}
			} else {
				return i
			}
		}
		return null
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

	// Helper functions for directory navigation
	fun getNextDirectoryTrack(): String? {
		val trackFile = getNextRecursiveTrack(State.currentDirectory)
		return trackFile?.absolutePath
	}

	fun getPreviousDirectoryTrack(): String? {
		val trackFile = getPreviousRecursiveTrack(State.currentDirectory)
		return trackFile?.absolutePath
	}

	object RepeatMode {
		const val INACTIVE = 0 // inactive
		const val ACTIVE = 1 // active
		const val REPEAT_ONE = 2 // repeat-one

		val list = arrayOf(INACTIVE, ACTIVE, REPEAT_ONE)
	}
}
