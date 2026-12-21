package mohsen.muhammad.minimalist.data

import mohsen.muhammad.minimalist.data.files.ExplorerFile
import java.io.File
import java.nio.file.Files

/**
 * A small music library on disk (in a temp directory), listed the way the explorer lists things.
 *
 *     root/
 *       Artist A/
 *         Album 1/   01.mp3  02.mp3  (+ a cover, and lyrics)
 *         Album 2/   01.mp3
 *         bonus.mp3
 *       Artist B/
 *         Empty/
 *         Single/    a.mp3
 *       loose.mp3
 *
 * In explorer order (directories first, then the directory's own tracks), that plays as:
 * A/Album 1/01, A/Album 1/02, A/Album 2/01, A/bonus, B/Single/a, loose
 */
class TestLibrary {

	val root: File = Files.createTempDirectory("minimalist-library").toFile()

	val album1 = dir("Artist A/Album 1")
	val album2 = dir("Artist A/Album 2")
	val artistA = File(root, "Artist A")
	val artistB = File(root, "Artist B")
	val empty = dir("Artist B/Empty")
	val single = dir("Artist B/Single")

	val a11 = file("Artist A/Album 1/01.mp3")
	val a12 = file("Artist A/Album 1/02.mp3")
	val a21 = file("Artist A/Album 2/01.mp3")
	val bonus = file("Artist A/bonus.mp3")
	val b1 = file("Artist B/Single/a.mp3")
	val loose = file("loose.mp3")

	/** every track, in the order they're supposed to play */
	val allTracks = listOf(a11, a12, a21, bonus, b1, loose)

	init {
		// things that aren't tracks
		file("Artist A/Album 1/cover.jpg")
		file("Artist A/Album 1/01.lrc")
		file("notes.txt")
	}

	/** the explorer listing (the same code that the app uses) */
	val lister: (File) -> List<File> = { ExplorerFile.listExplorerFiles(it.absolutePath) }

	fun dir(path: String) = File(root, path).apply { mkdirs() }
	fun file(path: String): String = File(root, path).apply { parentFile?.mkdirs(); writeText("") }.absolutePath

	fun delete() {
		root.deleteRecursively()
	}
}

/** keeps the playlist in memory (the app keeps it in the shared preferences) */
class MemoryStore(
	override var tracks: List<String> = emptyList(),
	override var repeat: Int = Playlist.RepeatMode.INACTIVE,
	override var shuffle: Boolean = false
) : Playlist.Store
