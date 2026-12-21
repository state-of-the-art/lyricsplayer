package mohsen.muhammad.minimalist.app.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsDocumentTest {

	private val lrc = """
		[ar:Some Artist]
		[00:12.50]First line
		[00:15.000]v1:<00:15.000>Second <00:15.500><00:15.500>line<00:16.000>
		[00:18.00]<00:18.00>Old <00:18.50>format <00:19.00>
		[00:20.00]
	""".trimIndent()

	private fun replace(document: LyricsDocument, index: Int, row: LyricsDocument.Row) =
		LyricsDocument(document.meta, document.rows.toMutableList().also { it[index] = row })

	@Test
	fun `lines that aren't touched are written back as they were`() {
		val saved = LyricsDocument.parse(lrc).serialize()

		assertEquals("[tool:rLrcPlay]\n$lrc\n", saved)
		assertEquals(saved, LyricsDocument.parse(saved).serialize())
	}

	@Test
	fun `a line that's moved takes its words along`() {
		val document = LyricsDocument.parse(lrc)
		val moved = replace(document, 1, document.rows[1].withTime(16_000))

		assertTrue(moved.serialize().contains("[00:16.000]v1:<00:16.000>Second <00:16.500><00:16.500>line<00:17.000>\n"))
		assertEquals(listOf("Second@16000-16500", "line@16500-17000"), moved.rows[1].line.let { line -> line.segments.map { "${line.textOf(it)}@${it.start}-${it.end}" } })
	}

	@Test
	fun `an edited line is rewritten`() {
		val document = LyricsDocument.parse(lrc)
		val edited = replace(document, 1, document.rows[1].withLine(document.rows[1].line.withText("Second lime")))

		assertTrue(edited.serialize().contains("[00:15.000]v1:<00:15.000>Second<00:15.500><00:15.500> <00:15.500><00:15.500>lime<00:16.000>\n"))
	}

	@Test
	fun `plain text keeps its empty lines, and stays plain text`() {
		val text = "[ar:Some Artist]\nFirst verse\nstill the first\n\nSecond verse\n\n\n"
		val document = LyricsDocument.parse(text)

		assertFalse(document.isSynced)
		assertEquals(listOf("First verse", "still the first", "", "Second verse"), document.rows.map { it.line.text })
		assertEquals("[ar:Some Artist]\nFirst verse\nstill the first\n\nSecond verse\n", document.serialize())
	}

	@Test
	fun `timing a line of plain text makes it an LRC`() {
		val document = LyricsDocument.parse("First\n\nSecond\nThird\n")
		val timed = replace(replace(document, 0, document.rows[0].withTime(5000)), 3, document.rows[3].withTime(9000))

		assertTrue(timed.isSynced)
		// the line that wasn't timed is placed after the one before it, and the empty line is dropped
		assertEquals("[tool:rLrcPlay]\n[00:05.00]First\n[00:06.00]Second\n[00:09.00]Third\n", timed.serialize())
	}

	@Test
	fun `nothing at all is an empty document`() {
		val document = LyricsDocument.parse("")
		assertTrue(document.rows.isEmpty())
		assertEquals("\n", document.serialize())
	}
}
