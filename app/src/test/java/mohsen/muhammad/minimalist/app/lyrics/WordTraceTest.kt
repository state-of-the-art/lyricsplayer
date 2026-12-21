package mohsen.muhammad.minimalist.app.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WordTraceTest {

	// "See the wolf": each character is 10 wide, and so are the spaces
	private val text = "See the wolf"
	private val words = Regex("""\S+""").findAll(text).map { match ->
		WordTrace.Word(match.range.first, FloatArray(match.value.length + 1) { (match.range.first + it) * 10f })
	}.toList()

	private fun describe(ranges: List<SegmentedLine.TimedRange>) = ranges.map { "${text.substring(it.start, it.end)}@${it.startTime}-${it.endTime}" }

	@Test
	fun `each word is sung from when the finger gets to it, until it leaves it`() {
		val trace = WordTrace(5f, 1000) // down on "See"
		trace.moveTo(25f, 1200)
		trace.moveTo(45f, 1400) // "See" ends at 30, and "the" starts at 40: a quarter, and three quarters of the way there
		trace.moveTo(65f, 1800)
		trace.moveTo(95f, 2100) // "wolf" is at 80..120

		// (where the finger was lifted doesn't matter, only when)
		assertEquals(listOf("See@1000-1250", "the@1350-1850", "wolf@1950-2500"), describe(trace.finish(2500, words)))
	}

	@Test
	fun `the finger resting somewhere is time that goes to the word it's on`() {
		val trace = WordTrace(5f, 1000)
		trace.moveTo(50f, 1200) // in "the"
		trace.moveTo(50f, 1500) // ...still there
		trace.moveTo(48f, 1600) // (a wobble backwards is no move at all)
		trace.moveTo(90f, 1700) // off to "wolf" (40 in 100ms: at 70, the end of "the", by 1650, and at 80 by 1675)

		val ranges = describe(trace.finish(1800, words))
		assertEquals(listOf("See@1000-1111", "the@1155-1650", "wolf@1675-1800"), ranges)
	}

	@Test
	fun `a tap times the word that was tapped`() {
		val trace = WordTrace(50f, 1000)
		assertEquals(listOf("the@1000-1150"), describe(trace.finish(1150, words)))
	}

	@Test
	fun `tracing starts at the word that the finger went down on`() {
		val trace = WordTrace(85f, 1000)
		trace.moveTo(200f, 1300) // way past the end of the line
		assertEquals(listOf("wolf@1000-1091"), describe(trace.finish(1400, words)))
	}

	@Test
	fun `barely making it into the next word on the way out doesn't count`() {
		val trace = WordTrace(5f, 1000)
		trace.moveTo(30f, 1300)
		trace.moveTo(42f, 1320) // "the" starts at 40

		assertEquals(listOf("See@1000-1300"), describe(trace.finish(1330, words)))
	}

	@Test
	fun `a long word is timed in parts, the way the finger moved through it`() {
		val trace = WordTrace(80f, 1000) // down on "wolf" (80..120)
		trace.moveTo(90f, 1300) // "w" took a while...
		trace.moveTo(100f, 2100) // ..."o" took much longer...
		trace.moveTo(110f, 2300) // ...and the rest went by at a steady pace
		trace.moveTo(120f, 2500)

		assertEquals(listOf("w@1000-1300", "o@1300-2100", "lf@2100-2500"), describe(trace.finish(2600, words)))
	}

	@Test
	fun `going through a long word at a steady pace is one part`() {
		val trace = WordTrace(80f, 1000)
		trace.moveTo(100f, 2000)
		trace.moveTo(125f, 3250)

		assertEquals(listOf("wolf@1000-3000"), describe(trace.finish(3300, words)))
	}

	@Test
	fun `a finger that rests on a long word, and leaves it in a hurry doesn't cut it up`() {
		val trace = WordTrace(82f, 1000)
		trace.moveTo(95f, 1100) // into the "o"
		trace.moveTo(95f, 2500) // ...where it stays
		trace.moveTo(130f, 2600) // the rest of the word goes by in no time: not worth a part of its own

		assertEquals(listOf("wolf@1000-2571"), describe(trace.finish(2700, words)))
	}

	@Test
	fun `a word that the finger is lifted from isn't cut up either`() {
		val trace = WordTrace(82f, 1000)
		trace.moveTo(95f, 1100)

		assertEquals(listOf("wolf@1000-2500"), describe(trace.finish(2500, words)))
	}

	@Test
	fun `nothing is timed while the track isn't playing`() {
		val trace = WordTrace(5f, 1000)
		trace.moveTo(100f, 1000)
		assertTrue(trace.finish(1000, words).isEmpty())
	}
}
