package mohsen.muhammad.minimalist.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.File

class LibraryNavigatorTest {

	private lateinit var library: TestLibrary
	private lateinit var navigator: LibraryNavigator

	@Before
	fun setUp() {
		library = TestLibrary()
		navigator = LibraryNavigator(library.lister)
	}

	@After
	fun tearDown() = library.delete()

	@Test
	fun `first and last tracks follow the explorer order`() {
		assertEquals(library.a11, navigator.firstTrack(library.root)?.absolutePath)
		assertEquals(library.loose, navigator.lastTrack(library.root)?.absolutePath)

		// a directory's sub-directories play before its own tracks
		assertEquals(library.a11, navigator.firstTrack(library.artistA)?.absolutePath)
		assertEquals(library.bonus, navigator.lastTrack(library.artistA)?.absolutePath)

		assertNull(navigator.firstTrack(library.empty))
		assertNull(navigator.lastTrack(library.empty))
	}

	@Test
	fun `only media files are tracks`() {
		assertEquals(listOf(library.a11, library.a12), navigator.tracksOf(library.album1).map { it.absolutePath })
	}

	@Test
	fun `next goes to the sibling directory, then to the parent's tracks, then up`() {
		assertEquals(library.a21, navigator.nextAfter(library.album1, library.root)?.absolutePath)
		assertEquals(library.bonus, navigator.nextAfter(library.album2, library.root)?.absolutePath)
		assertEquals(library.b1, navigator.nextAfter(library.artistA, library.root)?.absolutePath) // skips the empty directory
		assertEquals(library.loose, navigator.nextAfter(library.single, library.root)?.absolutePath)
	}

	@Test
	fun `next stops at the end of the library`() {
		assertNull(navigator.nextAfter(library.root, library.root))
	}

	@Test
	fun `previous mirrors next`() {
		assertEquals(library.a12, navigator.previousBefore(library.album2, library.root)?.absolutePath)
		assertEquals(library.a21, navigator.previousBefore(library.artistA, library.root)?.absolutePath) // bonus.mp3 is preceded by the albums
		assertEquals(library.bonus, navigator.previousBefore(library.single, library.root)?.absolutePath)
		assertEquals(library.b1, navigator.previousBefore(library.root, library.root)?.absolutePath) // loose.mp3 is preceded by everything else
		assertNull(navigator.previousBefore(library.album1, library.root))
	}

	@Test
	fun `nothing outside of the music directory is played`() {
		val outside = library.root.parentFile!!
		assertNull(navigator.nextAfter(outside, library.root))
		assertNull(navigator.previousBefore(outside, library.root))

		// a directory that merely starts with the same name isn't inside
		assertNull(navigator.nextAfter(File(library.root.absolutePath + "-other"), library.root))

		// and the library ends where its root does, even if there's more next to it
		assertNull(navigator.nextAfter(library.artistB, library.artistB))
		assertEquals(library.b1, navigator.nextAfter(library.empty, library.artistB)?.absolutePath)
	}

	@Test
	fun `walking forward visits every track once, in order`() {
		val visited = ArrayList<String>()
		var track: File? = navigator.firstTrack(library.root)

		while (track != null && visited.size < 100) {
			val dir = track.parentFile!!
			visited.addAll(navigator.tracksOf(dir).map { it.absolutePath })
			track = navigator.nextAfter(dir, library.root)
		}

		assertEquals(library.allTracks, visited)
	}

	@Test
	fun `walking backward visits every directory once, in reverse`() {
		val visited = ArrayList<String>()
		var track: File? = navigator.lastTrack(library.root)

		while (track != null && visited.size < 100) {
			val dir = track.parentFile!!
			visited.addAll(0, navigator.tracksOf(dir).map { it.absolutePath })
			track = navigator.previousBefore(dir, library.root)
		}

		assertEquals(library.allTracks, visited)
	}

	// region find (a voice search: "play <something>")

	private fun find(query: String) = navigator.find(library.root, query)?.absolutePath

	@Test
	fun `a track is found by its name`() {
		assertEquals(library.bonus, find("bonus"))
		assertEquals(library.loose, find("Loose!")) // the case, and the punctuation don't matter
	}

	@Test
	fun `a directory is found by its name, and it's played from its first track`() {
		assertEquals(library.a21, find("album 2"))
		assertEquals(library.a11, find("artist a")) // the first track of its subtree
		assertEquals(library.b1, find("artist b")) // skips the empty directory
	}

	@Test
	fun `the directories above tell the like-named apart`() {
		assertEquals(library.a12, find("02")) // there's only one of those
		assertEquals(library.a21, find("01 album 2"))
		assertEquals(library.a11, find("album 1 01"))
	}

	@Test
	fun `of the equally good matches, the first one in explorer order wins`() {
		assertEquals(library.a11, find("01"))
		assertEquals(library.a11, find("album")) // "Album 1"
	}

	@Test
	fun `nothing is found when nothing goes by that name`() {
		assertNull(find("no such thing"))
		assertNull(find(""))
		assertNull(find(" ?! "))
		assertNull(find("empty")) // a directory that has nothing to play
		assertNull(find("notes")) // not a track
	}

	@Test
	fun `words are letters and digits, in any language`() {
		assertEquals(setOf("01", "bohemian", "rhapsody"), LibraryNavigator.wordsOf("01 - Bohemian_Rhapsody"))
		assertEquals(setOf("кино", "группа", "крови"), LibraryNavigator.wordsOf("Кино — Группа крови"))
		assertEquals(emptySet<String>(), LibraryNavigator.wordsOf(" - "))

		val track = library.file("Кино/Группа крови/03 - Группа крови.mp3")
		assertEquals(track, find("группа крови кино"))
	}

	// endregion
}
