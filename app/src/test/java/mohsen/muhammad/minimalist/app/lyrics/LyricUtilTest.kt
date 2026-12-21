package mohsen.muhammad.minimalist.app.lyrics

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LyricUtilTest {

	private lateinit var dir: File

	@Before
	fun setUp() {
		// "mp3" is all over the path on purpose: only the track's extension should be replaced
		dir = File(Files.createTempDirectory("minimalist-mp3-lyrics").toFile(), "my mp3 collection").apply { mkdirs() }
	}

	@After
	fun tearDown() {
		dir.parentFile?.deleteRecursively()
	}

	private fun track(name: String) = File(dir, name).absolutePath

	@Test
	fun `the lyrics file sits next to the track`() {
		assertEquals(File(dir, "01 Song.lrc"), LyricUtil.getLrcFile(track("01 Song.mp3")))
		assertEquals(File(dir, "mp3 song.mp3.lrc"), LyricUtil.getLrcFile(track("mp3 song.mp3.flac")))
		assertEquals(File(dir, "No Extension.lrc"), LyricUtil.getLrcFile(track("No Extension")))
	}

	@Test
	fun `synced lyrics are preferred over plain text`() {
		val track = track("01 Song.mp3")
		assertNull(LyricUtil.getLyricsFile(track))

		File(dir, "01 Song.txt").writeText("text")
		assertEquals("01 Song.txt", LyricUtil.getLyricsFile(track)?.name)

		File(dir, "01 Song.lrc").writeText("[00:01.00]text")
		assertEquals("01 Song.lrc", LyricUtil.getLyricsFile(track)?.name)
	}

	@Test
	fun `saving writes the lrc file, and leaves nothing else behind`() {
		val track = track("01 Song.mp3")
		File(dir, "01 Song.txt").writeText("text")

		val result = LyricUtil.saveLyrics("[00:01.00]text\n", track)
		assertTrue(result.success)
		assertEquals("01 Song.lrc", result.fileName)
		assertEquals("[00:01.00]text\n", File(dir, "01 Song.lrc").readText())

		// saving again replaces it
		assertTrue(LyricUtil.saveLyrics("[00:02.00]other\n", track).success)
		assertEquals("[00:02.00]other\n", File(dir, "01 Song.lrc").readText())

		assertEquals(listOf("01 Song.lrc", "01 Song.txt"), dir.list()!!.sorted())
		assertEquals("[00:02.00]other\n", LrcUtils.readText(LyricUtil.getLyricsFile(track)))
	}

	@Test
	fun `a failed save is reported`() {
		val result = LyricUtil.saveLyrics("text", File(dir, "missing directory/01 Song.mp3").absolutePath)
		assertFalse(result.success)
	}
}
