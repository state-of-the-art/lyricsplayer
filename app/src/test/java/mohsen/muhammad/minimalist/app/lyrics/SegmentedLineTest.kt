package mohsen.muhammad.minimalist.app.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentedLineTest {

	private fun parseLine(lrc: String): LrcEntryLine = LrcUtils.parse(lrc)!!.entries.filterIsInstance<LrcEntryLine>().first()

	private val songSync = "[00:17.597]v1:<00:17.597>See <00:17.877><00:17.877>the <00:18.094><00:18.094>wolf <00:18.381><00:18.381>in sheep's <00:19.100>"

	private fun segments(line: SegmentedLine) = line.segments.map { "${line.textOf(it)}@${it.start}-${it.end}" }

	@Test
	fun `a plain line is words without segments`() {
		val line = SegmentedLine.of(parseLine("[00:10.00] One two  three"))

		assertEquals(listOf("One ", "two  ", "three"), line.tokens)
		assertTrue(line.segments.isEmpty())
		assertEquals(" One two  three", line.toRaw()) // written back the way it was
	}

	@Test
	fun `word timing of a file is read as segments`() {
		val line = SegmentedLine.of(parseLine(songSync))

		assertEquals("v1", line.party)
		assertEquals("See the wolf in sheep's", line.text)
		assertEquals(listOf("See@17597-17877", "the@17877-18094", "wolf@18094-18381", "in sheep's@18381-19100"), segments(line))
	}

	@Test
	fun `segments are written the way SongSync does, and read back the same`() {
		val line = SegmentedLine.of("See the wolf in sheep's skin")
			.withSegment(0, 0, 17_597, 17_877)
			.withSegment(1, 2, 17_900, 18_381)

		val raw = line.toRaw()
		assertEquals("<00:17.597>See<00:17.877><00:17.877> <00:17.900><00:17.900>the wolf<00:18.381> in sheep's skin", raw)

		val reread = SegmentedLine.of(parseLine("[00:17.597]$raw"))
		assertEquals(line.text, reread.text)
		assertEquals(segments(line), segments(reread))
	}

	@Test
	fun `a segment can be dragged backwards`() {
		val line = SegmentedLine.of("one two three").withSegment(2, 1, 1000, 2000)
		assertEquals(listOf("two three@1000-2000"), segments(line))
	}

	@Test
	fun `a new segment takes over the words of the ones in its way`() {
		val line = SegmentedLine.of("a b c d e f")
			.withSegment(0, 2, 1000, 2000) // a b c
			.withSegment(3, 5, 2000, 3000) // d e f
			.withSegment(2, 3, 1800, 2200) // c d

		assertEquals(listOf("a b@1000-1800", "c d@1800-2200", "e f@2200-3000"), segments(line))
	}

	@Test
	fun `a segment that's entirely covered is gone`() {
		val line = SegmentedLine.of("a b c").withSegment(1, 1, 1000, 1100).withSegment(0, 2, 900, 2000)
		assertEquals(listOf("a b c@900-2000"), segments(line))
	}

	@Test
	fun `a segment can't end before it starts`() {
		val line = SegmentedLine.of("word").withSegment(0, 0, 5000, 4000)
		assertTrue(line.segments.single().end > line.segments.single().start)
	}

	@Test
	fun `the entry of a line with segments has word timing`() {
		val entry = SegmentedLine.of("See the wolf").withSegment(0, 1, 1000, 2000).toEntry(1000)

		assertTrue(entry is LrcEntryLineExt)
		assertEquals(1000L, entry.getTime())
		assertEquals("See the wolf", entry.getText())

		val spans = (entry as LrcEntryLineExt).getSpans()
		assertEquals(listOf(HighlightSpan(0, 7, 1000, 2000)), spans)
	}

	@Test
	fun `shifting moves all the segments`() {
		val line = SegmentedLine.of("a b").withSegment(0, 0, 1000, 2000).withSegment(1, 1, 2000, 3000).shifted(-500)
		assertEquals(listOf("a@500-1500", "b@1500-2500"), segments(line))
	}

	// region parts of words

	@Test
	fun `a word that's timed in parts is read as such, and written back the same`() {
		val raw = "v1:<00:10.000>Dro<00:11.200><00:11.200>wn<00:11.500><00:11.500> <00:11.600><00:11.600>in<00:11.900>"
		val line = SegmentedLine.of(parseLine("[00:10.000]$raw"))

		assertEquals("Drown in", line.text)
		assertEquals(listOf("Dro", "wn ", "in"), line.tokens)
		assertEquals(listOf("Dro@10000-11200", "wn@11200-11500", "in@11600-11900"), segments(line))
		assertEquals(raw, line.toRaw())
	}

	@Test
	fun `punctuation that's timed on its own stays that way`() {
		// that's how SongSync writes it
		val raw = "v1:<00:00.200>Forgive<00:00.477><00:00.477>,<00:00.514><00:00.514> <00:00.551><00:00.551>Never<00:00.735>"
		val line = SegmentedLine.of(parseLine("[00:00.200]$raw"))

		assertEquals(listOf("Forgive@200-477", ",@477-514", "Never@551-735"), segments(line))
		assertEquals(raw, line.toRaw())
	}

	@Test
	fun `ranges of the text are timed, splitting words as needed`() {
		val line = SegmentedLine.of("I'll watch you drown").withTimedRanges(listOf(
			SegmentedLine.TimedRange(5, 10, 1000, 1400), // watch
			SegmentedLine.TimedRange(15, 17, 2000, 2900), // dr
			SegmentedLine.TimedRange(17, 20, 2900, 3300) // own
		))

		assertEquals(listOf("I'll ", "watch ", "you ", "dr", "own"), line.tokens)
		assertEquals(listOf("watch@1000-1400", "dr@2000-2900", "own@2900-3300"), segments(line))
		assertEquals("I'll <00:01.000>watch<00:01.400> you <00:02.000>dr<00:02.900><00:02.900>own<00:03.300>", line.toRaw())
	}

	@Test
	fun `timing a word again replaces its parts`() {
		val line = SegmentedLine.of("you drown")
			.withTimedRanges(listOf(SegmentedLine.TimedRange(4, 6, 2000, 2900), SegmentedLine.TimedRange(6, 9, 2900, 3300)))
			.withTimedRanges(listOf(SegmentedLine.TimedRange(4, 9, 5000, 6000)))

		assertEquals(listOf("drown@5000-6000"), segments(line))
		assertEquals("you <00:05.000>drown<00:06.000>", line.toRaw())
	}

	@Test
	fun `a segment that's partially timed again keeps the rest of its words`() {
		val line = SegmentedLine.of("the dark undertow")
			.withSegment(0, 2, 1000, 3000)
			.withTimedRanges(listOf(SegmentedLine.TimedRange(4, 8, 1500, 2000)))

		assertEquals(listOf("the@1000-1500", "dark@1500-2000", "undertow@2000-3000"), segments(line))
	}

	private val parted = SegmentedLine.of("See you drown now").withTimedRanges(listOf(
		SegmentedLine.TimedRange(0, 3, 500, 900), // See
		SegmentedLine.TimedRange(8, 10, 2000, 2900), // dr
		SegmentedLine.TimedRange(10, 13, 2900, 3300), // own
		SegmentedLine.TimedRange(14, 17, 3400, 3800) // now
	))

	@Test
	fun `editing another word leaves the parts of a word alone`() {
		assertEquals(listOf("Sea@500-900", "dr@2000-2900", "own@2900-3300", "now@3400-3800"), segments(parted.withText("Sea you drown now")))
		assertEquals(listOf("See@500-900", "dr@2000-2900", "own@2900-3300", "now@3400-3800"), segments(parted.withText("See you all drown now")))
		assertEquals(listOf("See@500-900", "dr@2000-2900", "own@2900-3300"), segments(parted.withText("See you drown")))
	}

	@Test
	fun `editing a word that's timed in parts drops its timing`() {
		assertEquals(listOf("See@500-900", "now@3400-3800"), segments(parted.withText("See you drowned now")))
		assertEquals(listOf("See@500-900", "now@3400-3800"), segments(parted.withText("See you brown now")))
	}

	@Test
	fun `typing at the end of a timed word`() {
		val line = SegmentedLine.of("See the").withSegment(1, 1, 1000, 2000)

		assertEquals(listOf("them@1000-2000"), segments(line.withText("See them"))) // the same word, fixed
		assertEquals(listOf("the@1000-2000"), segments(line.withText("See the wolf"))) // another word
	}

	@Test
	fun `splitting, and joining lines keeps the parts of words`() {
		val (first, second) = parted.splitAt("See you ".length)
		assertEquals(listOf("See@500-900"), segments(first))
		assertEquals(listOf("dr@2000-2900", "own@2900-3300", "now@3400-3800"), segments(second))

		val joined = first.joined(second)
		assertEquals(parted.tokens, joined.tokens)
		assertEquals(segments(parted), segments(joined))

		// right through the word
		val (head, tail) = parted.splitAt("See you dr".length)
		assertEquals(listOf("See@500-900", "dr@2000-2900"), segments(head))
		assertEquals(listOf("own@2900-3300", "now@3400-3800"), segments(tail))
	}

	@Test
	fun `the space between segments that aren't in order is just a space`() {
		val line = SegmentedLine.of("a b").withSegment(0, 0, 2000, 2500).withSegment(1, 1, 1000, 1500)
		assertEquals("<00:02.000>a<00:02.500> <00:01.000>b<00:01.500>", line.toRaw())
	}

	// endregion

	// region editing the text

	private val timed = SegmentedLine.of("See the wolf in sheep's skin")
		.withSegment(0, 0, 1000, 2000) // See
		.withSegment(1, 2, 2000, 3000) // the wolf
		.withSegment(4, 5, 4000, 5000) // sheep's skin

	@Test
	fun `fixing a typo keeps the timing`() {
		val line = timed.withText("See the wolf in sheeps skin")
		assertEquals(listOf("See@1000-2000", "the wolf@2000-3000", "sheeps skin@4000-5000"), segments(line))
	}

	@Test
	fun `adding a word keeps the timing of what's around it`() {
		val line = timed.withText("See the wolf hiding in sheep's skin")
		assertEquals(listOf("See@1000-2000", "the wolf@2000-3000", "sheep's skin@4000-5000"), segments(line))
	}

	@Test
	fun `removing a word of a segment drops that segment only`() {
		val line = timed.withText("See wolf in sheep's skin")
		assertEquals(listOf("See@1000-2000", "sheep's skin@4000-5000"), segments(line))
	}

	@Test
	fun `whitespace around the text doesn't matter`() {
		val line = timed.withText("  See the wolf in sheep's skin ")
		assertEquals(timed.text, line.text)
		assertEquals(segments(timed), segments(line))
	}

	@Test
	fun `splitting a line leaves each half with its segments`() {
		val (first, second) = timed.splitAt("See the wolf ".length)

		assertEquals("See the wolf", first.text)
		assertEquals(listOf("See@1000-2000", "the wolf@2000-3000"), segments(first))
		assertEquals("in sheep's skin", second.text)
		assertEquals(listOf("sheep's skin@4000-5000"), segments(second))
	}

	@Test
	fun `a segment that's split is dropped`() {
		val (first, second) = timed.splitAt("See the ".length)

		assertEquals(listOf("See@1000-2000"), segments(first))
		assertEquals("wolf in sheep's skin", second.text)
		assertEquals(listOf("sheep's skin@4000-5000"), segments(second))
	}

	@Test
	fun `splitting in the middle of a word`() {
		val (first, second) = timed.splitAt("See the wo".length)

		assertEquals("See the wo", first.text)
		assertEquals(listOf("See@1000-2000"), segments(first))
		assertEquals("lf in sheep's skin", second.text)
		assertEquals(listOf("sheep's skin@4000-5000"), segments(second))
	}

	@Test
	fun `joining lines keeps the segments of both`() {
		val (first, second) = timed.splitAt("See the wolf ".length)
		val joined = first.joined(second)

		assertEquals(timed.text, joined.text)
		assertEquals(segments(timed), segments(joined))
	}

	@Test
	fun `words are found by where they are in the text`() {
		assertEquals(0, timed.tokenAt(0))
		assertEquals(1, timed.tokenAt(5))
		assertEquals(5, timed.tokenAt(100))
		assertEquals("the wolf", timed.segmentAt(2)?.let { timed.textOf(it) })
		assertNull(timed.segmentAt(3))
		assertEquals(-1, SegmentedLine.of("").tokenAt(0))
	}

	// endregion
}
