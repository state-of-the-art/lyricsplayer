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

	/**
	 * The track to play when something is asked for by name ("play <query>": a voice search), or null when nothing goes by that name.
	 *
	 * It's the names of the files, and of the directories that are searched (the tags would have to be read from every file): the answer is
	 * the track that has the most of the query's words in its name, or the first track of the directory that does. The words that are
	 * in the names of the directories above it count for less, and they tell the like-named apart ("<title> <artist>").
	 * Of the equally good matches, it's the one with the shorter name, and then the one that comes first in explorer order.
	 */
	fun find(root: File, query: String): File? {
		val words = wordsOf(query)
		if (words.isEmpty()) return null

		var best: File? = null
		var bestScore = 0
		var bestLength = 0
		var budget = MAX_SEARCHED_DIRECTORIES

		fun visit(dir: File, above: Set<String>, depth: Int) {
			if (depth > MAX_DEPTH || budget-- <= 0) return

			for (item in list(dir)) {
				val name = wordsOf(if (item.isDirectory) item.name else item.nameWithoutExtension)

				val inName = words.count { it in name }
				val score = inName * 2 + words.count { it !in name && it in above }
				val isBetter = inName > 0 && (score > bestScore || score == bestScore && name.size < bestLength)

				// (a directory that has nothing to play is no answer)
				val track = if (!isBetter) null else if (item.isDirectory) firstTrack(item, depth + 1) else item
				if (track != null) {
					best = track
					bestScore = score
					bestLength = name.size
				}

				if (item.isDirectory) visit(item, above + name, depth + 1)
			}
		}
		visit(root, emptySet(), 0)

		return best
	}

	companion object {
		private const val MAX_DEPTH = 32 // guards against symlink loops
		private const val MAX_SEARCHED_DIRECTORIES = 10000 // ...and against a search that never ends

		private val NOT_A_WORD = Regex("[^\\p{L}\\p{N}]+")

		// the words of a name/query: letters, and digits (in any language), without the case
		fun wordsOf(text: String): Set<String> = text.lowercase().split(NOT_A_WORD).filterTo(LinkedHashSet()) { it.isNotEmpty() }

		fun samePath(a: File, b: File) = a.absolutePath == b.absolutePath

		fun isInside(dir: File, root: File): Boolean {
			val rootPath = root.absolutePath.trimEnd('/')
			val path = dir.absolutePath.trimEnd('/')
			return path == rootPath || path.startsWith("$rootPath/")
		}
	}
}
