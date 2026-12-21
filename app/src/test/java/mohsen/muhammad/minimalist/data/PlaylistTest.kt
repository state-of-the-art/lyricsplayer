package mohsen.muhammad.minimalist.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlaylistTest {

	private lateinit var library: TestLibrary
	private lateinit var store: MemoryStore

	@Before
	fun setUp() {
		library = TestLibrary()
		store = MemoryStore()
	}

	@After
	fun tearDown() = library.delete()

	private fun playlist() = Playlist(store, library.lister) { library.root }

	// what the player does when the user picks a track in the explorer
	private fun Playlist.play(track: String): Playlist {
		updateItems(track)
		setTrack(track)
		return this
	}

	@Test
	fun `picking a track queues its directory`() {
		val playlist = playlist().play(library.a12)

		assertEquals(2, playlist.size)
		assertEquals(library.a12, playlist.currentTrack)
		assertTrue(playlist.contains(library.a11))
		assertFalse(playlist.contains(library.a21))
		assertEquals(listOf(library.a11, library.a12), store.tracks) // and it's saved
	}

	@Test
	fun `the playlist survives a restart`() {
		playlist().play(library.a12)

		val restored = playlist()
		restored.setTrack(library.a12)
		assertEquals(library.a12, restored.currentTrack)
		assertEquals(library.a21, restored.next(true)?.path)
	}

	@Test
	fun `next moves within the directory without changing it`() {
		val step = playlist().play(library.a11).next(true)!!

		assertEquals(library.a12, step.path)
		assertFalse(step.directoryChanged)
		assertFalse(step.wrapped)
	}

	@Test
	fun `playback continues through the whole library, and then stops`() {
		val playlist = playlist().play(library.a11)
		val played = arrayListOf(library.a11)

		var step = playlist.next(true)!!
		while (!step.wrapped && played.size < 100) {
			played.add(step.path)
			step = playlist.next(true)!!
		}

		assertEquals(library.allTracks, played)
		assertEquals(library.loose, step.path) // what's left queued up (but not played) is the start of the last directory
	}

	@Test
	fun `moving to another directory is reported, and the playlist follows`() {
		val playlist = playlist().play(library.a12)
		val step = playlist.next(true)!!

		assertEquals(library.a21, step.path)
		assertTrue(step.directoryChanged)
		assertEquals(listOf(library.a21), store.tracks)
		assertEquals(library.bonus, playlist.next(true)?.path) // and it keeps going from there (it used to get stuck here)
	}

	@Test
	fun `previous goes back to the end of the previous directory`() {
		val playlist = playlist().play(library.a21)
		val step = playlist.previous()!!

		assertEquals(library.a12, step.path)
		assertTrue(step.directoryChanged)
		assertEquals(library.a11, playlist.previous()?.path)

		// the very beginning of the library
		val first = playlist.previous()!!
		assertTrue(first.wrapped)
	}

	@Test
	fun `repeat all stays in the playlist`() {
		store.repeat = Playlist.RepeatMode.ACTIVE
		val playlist = playlist().play(library.a12)

		val step = playlist.next(true)!!
		assertEquals(library.a11, step.path)
		assertFalse(step.directoryChanged)
		assertFalse(step.wrapped) // i.e. keep playing

		assertEquals(library.a12, playlist.previous()?.path)
	}

	@Test
	fun `repeat one restarts a finished track, but next still moves on`() {
		store.repeat = Playlist.RepeatMode.REPEAT_ONE
		val playlist = playlist().play(library.a11)

		assertEquals(library.a11, playlist.next(onComplete = true)?.path)
		assertEquals(library.a11, playlist.next(onComplete = true)?.path)
		assertEquals(library.a12, playlist.next(onComplete = false)?.path)
	}

	@Test
	fun `skipping directories`() {
		val playlist = playlist().play(library.a12)

		val next = playlist.nextDirectory(wrap = true)!!
		assertEquals(library.a21, next.path)
		assertTrue(next.directoryChanged)

		// going back starts the directory from its first track
		val previous = playlist.previousDirectory(wrap = true)!!
		assertEquals(library.a11, previous.path)
		assertTrue(previous.directoryChanged)
	}

	@Test
	fun `skipping directories wraps around the library`() {
		val playlist = playlist().play(library.loose)
		assertEquals(library.a11, playlist.nextDirectory(wrap = true)?.path)
		assertEquals(library.loose, playlist.previousDirectory(wrap = true)?.path)

		assertNull(playlist().play(library.loose).nextDirectory(wrap = false))
	}

	@Test
	fun `the playing directory decides what's next, not whatever the explorer is showing`() {
		// (the explorer isn't even involved: the playlist only knows about the track that's playing)
		val playlist = playlist().play(library.b1)
		assertEquals(library.loose, playlist.next(true)?.path)
	}

	@Test
	fun `shuffle plays every track once before moving on`() {
		val tracks = (1..20).map { library.file("Big/%02d.mp3".format(it)) }
		store.shuffle = true

		repeat(20) { // it's random, so give it a few goes
			val playlist = playlist().play(tracks[3])
			val played = arrayListOf(tracks[3])

			repeat(tracks.size - 1) {
				val step = playlist.next(true)!!
				assertFalse(step.directoryChanged)
				played.add(step.path)
			}

			assertEquals(tracks.toSet(), played.toSet())
			assertTrue(playlist.next(true)!!.directoryChanged) // only then does it leave the directory
		}
	}

	@Test
	fun `shuffle can go back the way it came`() {
		val tracks = (1..10).map { library.file("Big/%02d.mp3".format(it)) }
		store.shuffle = true

		val playlist = playlist().play(tracks[0])
		val second = playlist.next(false)!!.path
		val third = playlist.next(false)!!.path

		assertNotEquals(second, third)
		assertEquals(second, playlist.previous()?.path)
		assertEquals(tracks[0], playlist.previous()?.path)
	}

	@Test
	fun `selected tracks are appended once, and all of them are saved`() {
		val playlist = playlist()
		playlist.updateItems(listOf(library.a11, library.b1))
		playlist.updateItems(listOf(library.b1, library.loose), append = true)

		assertEquals(listOf(library.a11, library.b1, library.loose), store.tracks)
		assertEquals(3, playlist.size)
		assertEquals(library.a11, playlist.getTrackByIndex(0))
	}

	@Test
	fun `a selection that spans directories continues from where its last track is`() {
		val playlist = playlist()
		playlist.updateItems(listOf(library.b1, library.a11))
		playlist.setTrack(library.b1)

		assertEquals(library.a11, playlist.next(true)?.path)

		val step = playlist.next(true)!! // Album 1 is where we are now
		assertEquals(library.a21, step.path)
		assertTrue(step.directoryChanged)
	}

	@Test
	fun `an empty playlist has nothing to offer`() {
		val playlist = playlist()
		assertNull(playlist.next(true))
		assertNull(playlist.previous())
		assertNull(playlist.nextDirectory(wrap = true))
	}

	@Test
	fun `a single directory library just stops`() {
		val playlist = Playlist(store, library.lister) { library.album1 }.play(library.a12)

		val step = playlist.next(true)!!
		assertEquals(library.a11, step.path)
		assertTrue(step.wrapped)
		assertNull(playlist.nextDirectory(wrap = true))
	}

	@Test
	fun `repeat modes cycle`() {
		val playlist = playlist()
		playlist.cycleRepeatMode()
		assertEquals(Playlist.RepeatMode.ACTIVE, store.repeat)
		playlist.cycleRepeatMode()
		assertEquals(Playlist.RepeatMode.REPEAT_ONE, store.repeat)
		playlist.cycleRepeatMode()
		assertEquals(Playlist.RepeatMode.INACTIVE, store.repeat)
	}
}
