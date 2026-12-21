package mohsen.muhammad.minimalist.data

import java.io.File

/**
 * Walks the music library in "explorer order" to find what should play when a directory runs out of tracks.
 *
 * The order is the one the explorer shows: inside a directory the sub-directories come first (sorted), then the
 * directory's own tracks. So for
 *
 *     Music/Artist/Album A/{1,2}   Music/Artist/Album B/{1,2}   Music/Artist/{bonus}
 *
 * the tracks play as A/1, A/2, B/1, B/2, Artist/bonus.
 *
 * It only lists the directories along the way (never the whole library), and it's pure Kotlin so it can be unit tested:
 * [list] returns the explorer listing of a directory (directories first, then tracks; anything that isn't a directory
 * is treated as a track).
 */
class LibraryNavigator(private val list: (File) -> List<File>) {

	/** the first track of the directory's subtree, in explorer order */
	fun firstTrack(dir: File, depth: Int = 0): File? {
		if (depth > MAX_DEPTH) return null

		val items = list(dir)
		for (item in items) {
			if (!item.isDirectory) continue
			firstTrack(item, depth + 1)?.let { return it }
		}
		return items.firstOrNull { !it.isDirectory }
	}

	/** the last track of the directory's subtree, in explorer order */
	fun lastTrack(dir: File, depth: Int = 0): File? {
		if (depth > MAX_DEPTH) return null

		val items = list(dir)
		items.lastOrNull { !it.isDirectory }?.let { return it }

		for (item in items.asReversed()) {
			if (!item.isDirectory) continue
			lastTrack(item, depth + 1)?.let { return it }
		}
		return null
	}

	/** the directory's own tracks (no recursion) */
	fun tracksOf(dir: File): List<File> = list(dir).filter { !it.isDirectory }

	/**
	 * The track that follows the last track of [dir], or null when [dir] is the end of the library
	 * (or isn't inside [root] at all).
	 */
	fun nextAfter(dir: File, root: File): File? {
		if (!isInside(dir, root)) return null

		var current = dir
		while (!samePath(current, root)) {
			val parent = current.parentFile ?: return null
			val siblings = list(parent)
			val index = siblings.indexOfFirst { samePath(it, current) }

			// the directories that follow this one...
			for (i in index + 1 until siblings.size) {
				val sibling = siblings[i]
				if (sibling.isDirectory) firstTrack(sibling)?.let { return it }
			}
			// ...then the parent's own tracks
			siblings.firstOrNull { !it.isDirectory }?.let { return it }

			current = parent
		}
		return null
	}

	/**
	 * The track that precedes the first track of [dir], or null when [dir] is the beginning of the library
	 * (or isn't inside [root] at all).
	 */
	fun previousBefore(dir: File, root: File): File? {
		if (!isInside(dir, root)) return null

		// the directory's own sub-directories play before its tracks
		for (item in list(dir).asReversed()) {
			if (item.isDirectory) lastTrack(item)?.let { return it }
		}

		var current = dir
		while (!samePath(current, root)) {
			val parent = current.parentFile ?: return null
			val siblings = list(parent)
			var index = siblings.indexOfFirst { samePath(it, current) }
			if (index == -1) index = siblings.size

			// the parent's own tracks come after this directory, so only the preceding directories are candidates
			for (i in index - 1 downTo 0) {
				val sibling = siblings[i]
				if (sibling.isDirectory) lastTrack(sibling)?.let { return it }
			}

			current = parent
		}
		return null
	}

	companion object {
		private const val MAX_DEPTH = 32 // guards against symlink loops

		fun samePath(a: File, b: File) = a.absolutePath == b.absolutePath

		fun isInside(dir: File, root: File): Boolean {
			val rootPath = root.absolutePath.trimEnd('/')
			val path = dir.absolutePath.trimEnd('/')
			return path == rootPath || path.startsWith("$rootPath/")
		}
	}
}
