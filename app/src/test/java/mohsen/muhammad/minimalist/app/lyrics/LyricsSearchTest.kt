package mohsen.muhammad.minimalist.app.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsSearchTest {

	// the shape of what https://lrclib.net/api/search returns
	private val response = """
		[
			{"id": 1, "name": "Song", "trackName": "Song", "artistName": "Band", "albumName": "Album", "duration": 215.0, "instrumental": false,
			 "plainLyrics": "First\nSecond", "syncedLyrics": "[00:10.00] First\n[00:12.00] Second"},
			{"id": 2, "name": "Song (Live)", "trackName": "Song (Live)", "artistName": "Band", "albumName": "Live", "duration": 301.4, "instrumental": false,
			 "plainLyrics": "First\nSecond", "syncedLyrics": null},
			{"id": 3, "name": "Song (Instrumental)", "trackName": "Song (Instrumental)", "artistName": "Band", "albumName": "Album", "duration": 215.0,
			 "instrumental": true, "plainLyrics": null, "syncedLyrics": null},
			{"id": 4, "trackName": "Song", "artistName": "Band", "albumName": null, "duration": 244, "plainLyrics": "", "syncedLyrics": "[00:20.00] First"}
		]
	""".trimIndent()

	@Test
	fun `results are read, and the ones without lyrics are left out`() {
		val results = LyricsSearch.parseResults(response)

		assertEquals(listOf("Song", "Song (Live)", "Song"), results.map { it.title })
		assertEquals(listOf(215, 301, 244), results.map { it.duration })

		assertTrue(results[0].isSynced)
		assertEquals("[00:10.00] First\n[00:12.00] Second", results[0].lyrics)

		assertFalse(results[1].isSynced)
		assertEquals("First\nSecond", results[1].lyrics)

		assertEquals("", results[2].album)
		assertNull(results[2].plainLyrics)
	}

	@Test
	fun `the results that match the track's duration come first, then the synced ones`() {
		val results = LyricsSearch.parseResults(response)

		assertEquals(listOf(215, 244, 301), LyricsSearch.sort(results, 214).map { it.duration })
		assertEquals(listOf(301, 244, 215), LyricsSearch.sort(results, 300).map { it.duration })
		assertEquals(listOf(215, 244, 301), LyricsSearch.sort(results, 0).map { it.duration }) // synced first, otherwise as they came
	}

	@Test
	fun `track numbers of file names aren't searched for`() {
		assertEquals("Some Song", LyricsSearch.cleanTitle("02 Some Song"))
		assertEquals("Some Song", LyricsSearch.cleanTitle("02 - Some Song"))
		assertEquals("Some Song", LyricsSearch.cleanTitle(" 2. Some Song "))
		assertEquals("Some Song", LyricsSearch.cleanTitle("Some Song"))
		assertEquals("1979", LyricsSearch.cleanTitle("1979"))
		assertEquals("7", LyricsSearch.cleanTitle("7"))
	}

	@Test
	fun `the query is encoded`() {
		assertEquals("https://lrclib.net/api/search?track_name=Rock+%26+Roll&artist_name=AC%2FDC", LyricsSearch.buildUrl(" Rock & Roll ", "AC/DC"))
		assertEquals("https://lrclib.net/api/search?track_name=Song", LyricsSearch.buildUrl("Song", " "))
	}
}
