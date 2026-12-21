package mohsen.muhammad.minimalist.data

import java.io.File

/**
 * Created by muhammad.mohsen on 11/3/2018.
 * Holds playlist items, information about the playlist (shuffle, repeat modes, current index...)
 *
 * It also decides what plays next. The rules:
 * - repeat one: a finished track restarts; pressing next/previous still moves on
 * - repeat (all): the playlist wraps around
 * - repeat off: when the playlist runs out, playback continues with the next directory of the music library
 *   (see [LibraryNavigator]), and stops once the whole library was played
 *
 * The class has no Android dependencies so that the above can be unit tested.
 */
class Playlist(
	private val store: Store,
	lister: (File) -> List<File>,
	private val musicRoot: () -> File
) {

	/** persistence for the playlist (shared preferences in the app, a plain object in tests) */
	interface Store {
		var tracks: List<String>
		var repeat: Int
		var shuffle: Boolean
	}

	/**
	 * The result of moving through the playlist
	 * @param path the track to play
	 * @param directoryChanged the playlist was replaced with the tracks of another directory
	 * @param wrapped there was nowhere to continue to, so we're back at the start (or the end, when going backwards)
	 */
	data class Step(val path: String, val directoryChanged: Boolean = false, val wrapped: Boolean = false)

	private val navigator = LibraryNavigator(lister)

	private val tracks = ArrayList(store.tracks)
	private val trackSet = HashSet(tracks) // for the explorer, which asks "is this in the playlist?" for every row

	private var index = -1 // current index

	// shuffle plays every track once (in a random order) before repeating anything
	private var order = ArrayList<Int>()
	private var orderPosition = 0

	var repeat: Int
		get() = store.repeat
		set(value) { store.repeat = value }

	var shuffle: Boolean
		get() = store.shuffle
		set(value) {
			store.shuffle = value
			if (value) reshuffle()
		}

	val size: Int
		get() = tracks.size

	val currentTrack: String?
		get() = tracks.getOrNull(index)

	init {
		if (shuffle) reshuffle()
	}

	// replaces the playlist with the tracks of the directory that contains the given track
	fun updateItems(trackPath: String) {
		val dir = File(trackPath).parentFile
		val siblings = if (dir != null) navigator.tracksOf(dir).map { it.absolutePath } else emptyList()

		// the track may not be in the listing (e.g. an unsupported extension opened from outside)
		setItems(if (siblings.contains(trackPath)) siblings else listOf(trackPath), trackPath)
	}

	fun updateItems(items: List<String>, append: Boolean = false) {
		if (append) {
			val added = items.filter { trackSet.add(it) } // skips what's already there
			val firstNewIndex = tracks.size
			tracks.addAll(added)
			store.tracks = tracks

			if (shuffle) { // the new tracks join the part that wasn't played yet
				val remaining = ArrayList(order.drop(orderPosition + 1))
				remaining.addAll(firstNewIndex until tracks.size)
				remaining.shuffle()

				order = ArrayList(order.take(orderPosition + 1))
				order.addAll(remaining)
			}

		} else {
			setItems(items, null)
		}
	}

	private fun setItems(items: List<String>, current: String?) {
		tracks.clear()
		tracks.addAll(items)
		trackSet.clear()
		trackSet.addAll(items)
		store.tracks = tracks

		index = if (current != null) tracks.indexOf(current) else -1
		if (shuffle) reshuffle()
	}

	fun contains(track: String): Boolean {
		return trackSet.contains(track)
	}

	fun isEmpty() = tracks.isEmpty()

	fun getTrackByIndex(index: Int): String? {
		return tracks.getOrNull(index)
	}

	// sets the index of the current track (may end up at -1 if the track isn't in the playlist)
	fun setTrack(currentTrackPath: String) {
		index = tracks.indexOf(currentTrackPath)

		// when the track wasn't reached through next/previous, it becomes the start of the shuffled order
		if (shuffle && order.getOrNull(orderPosition) != index) reshuffle()
	}

	fun toggleShuffle() {
		shuffle = !shuffle
	}
	fun cycleRepeatMode() {
		repeat = RepeatMode.list[(repeat + 1) % RepeatMode.list.size]
	}

	/**
	 * The next track to play.
	 * @param onComplete whether we're asking because the current track finished, or because the user pressed "Next"
	 */
	fun next(onComplete: Boolean): Step? {
		if (tracks.isEmpty()) return null

		if (onComplete && repeat == RepeatMode.REPEAT_ONE) {
			return (currentTrack ?: tracks.first()).let { Step(it) }
		}

		if (shuffle) {
			if (orderPosition < order.size - 1) {
				orderPosition++
				index = order[orderPosition]
				return Step(tracks[index])
			}
		} else if (index < tracks.size - 1) {
			index++
			return Step(tracks[index])
		}

		// that was the last track of the playlist...
		if (repeat != RepeatMode.ACTIVE) {
			nextDirectory()?.let { return it }
		}

		// ...and there's nowhere else to go
		return wrapToStart(wrapped = repeat != RepeatMode.ACTIVE)
	}

	/** The previous track */
	fun previous(): Step? {
		if (tracks.isEmpty()) return null

		if (shuffle) {
			if (orderPosition > 0) {
				orderPosition--
				index = order[orderPosition]
				return Step(tracks[index])
			}
		} else if (index > 0) {
			index--
			return Step(tracks[index])
		}

		if (repeat != RepeatMode.ACTIVE) {
			val dir = currentDirectory()
			val track = if (dir != null) navigator.previousBefore(dir, musicRoot()) else null
			if (track != null) return switchDirectory(track.absolutePath)
		}

		return wrapToEnd(wrapped = repeat != RepeatMode.ACTIVE)
	}

	/** The first track of the next directory of the library (wraps around to the beginning of the library) */
	fun nextDirectory(wrap: Boolean = false): Step? {
		val root = musicRoot()
		val dir = currentDirectory() ?: return null

		var track = navigator.nextAfter(dir, root)
		var wrapped = false
		if (track == null && wrap) {
			track = navigator.firstTrack(root)
			wrapped = true
		}

		// wrapping around a library that only has this one directory isn't a directory change
		if (track == null || track.parentFile?.let { LibraryNavigator.samePath(it, dir) } == true) return null

		return switchDirectory(track.absolutePath).copy(wrapped = wrapped)
	}

	/** The first track of the previous directory of the library (wraps around to the end of the library) */
	fun previousDirectory(wrap: Boolean = false): Step? {
		val root = musicRoot()
		val dir = currentDirectory() ?: return null

		var last = navigator.previousBefore(dir, root)
		var wrapped = false
		if (last == null && wrap) {
			last = navigator.lastTrack(root)
			wrapped = true
		}

		val previousDir = last?.parentFile ?: return null
		if (LibraryNavigator.samePath(previousDir, dir)) return null

		// skipping back a directory starts that directory from its first track
		val first = navigator.tracksOf(previousDir).firstOrNull() ?: return null
		return switchDirectory(first.absolutePath).copy(wrapped = wrapped)
	}

	// the directory that's playing...which isn't necessarily the one the explorer is showing!
	private fun currentDirectory(): File? {
		val track = currentTrack ?: tracks.lastOrNull() ?: return null
		return File(track).parentFile
	}

	private fun switchDirectory(trackPath: String): Step {
		updateItems(trackPath)

		// a shuffled playlist doesn't have to start with the directory's first track
		if (shuffle && tracks.size > 1) {
			order.shuffle()
			orderPosition = 0
			index = order[0]
		}

		return Step(tracks.getOrNull(index) ?: trackPath, directoryChanged = true)
	}

	private fun wrapToStart(wrapped: Boolean): Step {
		if (shuffle) {
			reshuffle(keepCurrentFirst = false)
			index = order[0]
		} else {
			index = 0
		}
		return Step(tracks[index], wrapped = wrapped)
	}
	private fun wrapToEnd(wrapped: Boolean): Step {
		if (shuffle) {
			reshuffle(keepCurrentFirst = false)
			orderPosition = order.size - 1
			index = order[orderPosition]
		} else {
			index = tracks.size - 1
		}
		return Step(tracks[index], wrapped = wrapped)
	}

	private fun reshuffle(keepCurrentFirst: Boolean = true) {
		val previous = index
		order = ArrayList(tracks.indices.toList())
		order.shuffle()
		orderPosition = 0

		if (order.size < 2) return

		if (keepCurrentFirst && previous in order.indices) {
			// what's playing is the start of the shuffled order
			order.remove(previous)
			order.add(0, previous)

		} else if (!keepCurrentFirst && order[0] == previous) {
			// don't start a new round with the track that just finished
			order.add(order.removeAt(0))
		}
	}

	object RepeatMode {
		const val INACTIVE = 0 // inactive
		const val ACTIVE = 1 // active
		const val REPEAT_ONE = 2 // repeat-one

		val list = arrayOf(INACTIVE, ACTIVE, REPEAT_ONE)
	}
}
