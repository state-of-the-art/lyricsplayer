package mohsen.muhammad.minimalist.app.lyrics

/**
 * A lyrics line as a sequence of words, some of which are grouped into timed segments:
 *
 *     [00:17.597]v1:<00:17.597>See <00:17.877><00:17.877>the wolf <00:18.381>in sheep's skin
 *
 * is the words "See ", "the ", "wolf ", "in ", "sheep's ", "skin" with two segments: (0..0), and (1..2). The rest isn't timed (yet).
 *
 * A word that's timed in parts (a long note that's traced letter by letter, say) is in several tokens: "dro", "wn " for <..>dro<..><..>wn<..>
 *
 * This is what the word-level sync mode, and the line editor work with. It's immutable, and it has no Android dependencies
 * (see SegmentedLineTest).
 */
class SegmentedLine private constructor(
	val party: String?,
	private val lead: String, // the whitespace that the line starts with in the file (kept, so that saving doesn't reformat the file)
	val tokens: List<String>, // words (or parts of words), each with the whitespace that follows it
	val segments: List<Segment> // sorted, and they don't overlap
) {

	/** Tokens [first]..[last] are sung from [start] to [end] */
	data class Segment(val first: Int, val last: Int, val start: Long, val end: Long)

	/** The characters [start] until [end] of the text are sung from [startTime] to [endTime] */
	data class TimedRange(val start: Int, val end: Int, val startTime: Long, val endTime: Long)

	val text: String = tokens.joinToString("")

	private val tokenStarts = IntArray(tokens.size).also {
		var offset = 0
		for (i in tokens.indices) {
			it[i] = offset
			offset += tokens[i].length
		}
	}

	/** Where the token starts in [text] */
	fun tokenStart(token: Int): Int = tokenStarts[token]

	/** Where the token's word ends in [text] (i.e. without the whitespace that follows it) */
	fun tokenEnd(token: Int): Int = tokenStarts[token] + tokens[token].trimEnd().length

	/** The token at the given offset of [text] (-1 if there aren't any) */
	fun tokenAt(offset: Int): Int {
		if (tokens.isEmpty()) return -1

		for (i in tokens.indices.reversed()) {
			if (offset >= tokenStarts[i]) return i
		}
		return 0
	}

	/** The segment that the token belongs to, if any */
	fun segmentAt(token: Int): Segment? = segments.firstOrNull { token in it.first..it.last }

	/** The text of a segment */
	fun textOf(segment: Segment): String = text.substring(tokenStart(segment.first), tokenEnd(segment.last))

	/**
	 * Times the tokens [first]..[last] as a segment. Segments that are (partially) covered by it give way.
	 */
	fun withSegment(first: Int, last: Int, start: Long, end: Long): SegmentedLine {
		if (tokens.isEmpty()) return this

		val from = minOf(first, last).coerceIn(0, tokens.size - 1)
		val to = maxOf(first, last).coerceIn(0, tokens.size - 1)
		val segment = Segment(from, to, start.coerceAtLeast(0), maxOf(end, start + MIN_DURATION))

		val result = ArrayList<Segment>()
		for (existing in segments) {
			if (existing.last < from || existing.first > to) {
				result.add(existing) // not in the way
				continue
			}

			// what's left of it before the new one...
			if (existing.first < from) result.add(existing.copy(last = from - 1, end = minOf(existing.end, segment.start)))

			// ...and after
			if (existing.last > to) {
				val tailStart = maxOf(existing.start, segment.end)
				result.add(existing.copy(first = to + 1, start = tailStart, end = maxOf(existing.end, tailStart + MIN_DURATION)))
			}
		}
		result.add(segment)
		result.sortBy { it.first }

		return SegmentedLine(party, lead, tokens, result)
	}

	/** Replaces a segment with another that covers the same tokens */
	fun withTimes(segment: Segment, start: Long, end: Long): SegmentedLine {
		val newStart = start.coerceAtLeast(0)
		val updated = segments.map { if (it == segment) it.copy(start = newStart, end = maxOf(end, newStart + MIN_DURATION)) else it }
		return SegmentedLine(party, lead, tokens, updated)
	}

	/** Moves all the segments in time */
	fun shifted(delta: Long): SegmentedLine {
		if (delta == 0L || segments.isEmpty()) return this
		return SegmentedLine(party, lead, tokens, segments.map { it.copy(start = (it.start + delta).coerceAtLeast(0), end = (it.end + delta).coerceAtLeast(0)) })
	}

	// the segments as ranges of the text (which is what stays meaningful when the tokens change)
	private fun ranges(): List<TimedRange> = segments.map { TimedRange(tokenStart(it.first), tokenEnd(it.last), it.start, it.end) }

	/**
	 * Times ranges of the text. Unlike [withSegment], these don't have to be whole words: words are split as needed.
	 * Segments that are (partially) covered by the ranges give way.
	 */
	fun withTimedRanges(timed: List<TimedRange>): SegmentedLine {
		val valid = timed.filter { it.start >= 0 && it.end <= text.length && it.start < it.end }
		if (valid.isEmpty()) return this

		// the words are split first (the segments that are there stay where they are), then it's a matter of timing whole tokens
		var line = build(party, lead, text, tokenStarts.toList() + valid.flatMap { listOf(it.start, it.end) }, ranges())
		for (range in valid) {
			line = line.withSegment(line.tokenAt(range.start), line.tokenAt(range.end - 1), range.startTime, range.endTime)
		}
		return line
	}

	/**
	 * The line with its text changed. Segments keep their times as long as their words are still there:
	 * what's before, and after the change is untouched, and words that were replaced one for one stay in their segments.
	 */
	fun withText(newText: String): SegmentedLine {
		val target = newText.trim()
		if (target == text) return this
		if (segments.isEmpty()) return build(party, lead, target, emptyList(), emptyList())

		// what the old, and the new texts have in common at both ends, up to a word boundary
		// (a word that's changed is a changed word, even if it still starts the same)
		val limit = minOf(text.length, target.length)

		var prefix = 0
		while (prefix < limit && text[prefix] == target[prefix]) prefix++

		fun isPrefixAtBoundary(): Boolean {
			if (prefix == 0 || text[prefix - 1].isWhitespace()) return true // a word starts here
			return (prefix == text.length || text[prefix].isWhitespace()) && (prefix == target.length || target[prefix].isWhitespace()) // ...or ends
		}
		while (!isPrefixAtBoundary()) prefix--

		var suffix = 0
		while (suffix < limit - prefix && text[text.length - 1 - suffix] == target[target.length - 1 - suffix]) suffix++

		fun isSuffixAtBoundary(): Boolean {
			if (suffix == 0) return true
			val old = text.length - suffix
			val new = target.length - suffix
			if (text[old].isWhitespace()) return true
			return (old == 0 || text[old - 1].isWhitespace()) && (new == 0 || target[new - 1].isWhitespace())
		}
		while (!isSuffixAtBoundary()) suffix--

		val suffixStart = text.length - suffix
		val delta = target.length - text.length

		// the words in between: if there are as many as there were, they're the same words, fixed
		val oldMiddle = tokens.indices.filter { tokenStart(it) in prefix until suffixStart }
		val newMiddle = TOKEN.findAll(target).filter { it.range.first >= prefix && it.range.first < target.length - suffix }.toList()
		val isOneForOne = oldMiddle.size == newMiddle.size && oldMiddle.all { tokenStart(it) == 0 || text[tokenStart(it) - 1].isWhitespace() }

		// where the beginning of a token ended up (-1 if it's gone)
		fun mapStart(token: Int): Int {
			val start = tokenStart(token)
			return when {
				start < prefix -> start
				start >= suffixStart -> start + delta
				isOneForOne -> newMiddle[oldMiddle.indexOf(token)].range.first
				else -> -1
			}
		}

		// ...and its end
		fun mapEnd(token: Int): Int {
			val start = tokenStart(token)
			return when {
				start < prefix -> tokenEnd(token)
				start >= suffixStart -> tokenEnd(token) + delta
				isOneForOne -> newMiddle[oldMiddle.indexOf(token)].let { it.range.first + it.value.trimEnd().length }
				else -> -1
			}
		}

		val starts = tokens.indices.map { mapStart(it) }.filter { it != -1 }
		val kept = segments.mapNotNull {
			val start = mapStart(it.first)
			val end = mapEnd(it.last)
			if (start == -1 || end == -1 || start >= end) null else TimedRange(start, end, it.start, it.end)
		}

		return build(party, lead, target, starts, kept)
	}

	/**
	 * Splits the line in two at the given offset of its text. Segments stay with their words (a segment that's cut in two is dropped).
	 */
	fun splitAt(offset: Int): Pair<SegmentedLine, SegmentedLine> {
		val at = offset.coerceIn(0, text.length)

		val firstText = text.substring(0, at).trimEnd()
		val secondStart = at + text.substring(at).let { it.length - it.trimStart().length }
		val secondText = text.substring(secondStart)

		val all = ranges()
		val first = build(party, lead, firstText, tokenStarts.filter { it < firstText.length }, all.filter { it.end <= firstText.length })
		val second = build(
			party, "", secondText,
			tokenStarts.filter { it >= secondStart }.map { it - secondStart },
			all.filter { it.start >= secondStart }.map { it.copy(start = it.start - secondStart, end = it.end - secondStart) }
		)
		return Pair(first, second)
	}

	/** The line with another one appended to it */
	fun joined(other: SegmentedLine): SegmentedLine {
		if (tokens.isEmpty()) return SegmentedLine(party ?: other.party, lead, other.tokens, other.segments)
		if (other.tokens.isEmpty()) return this

		val shift = text.length + 1
		return build(
			party, lead, text + " " + other.text,
			tokenStarts.toList() + other.tokenStarts.map { it + shift },
			ranges() + other.ranges().map { it.copy(start = it.start + shift, end = it.end + shift) }
		)
	}

	/** The line without its timed segments */
	fun withoutSegments(): SegmentedLine = SegmentedLine(party, lead, tokens, emptyList())

	/**
	 * What goes in the file after the line's timestamp. Segments are written the way SongSync does it:
	 *
	 *     <00:17.597>See<00:17.877><00:17.877> <00:17.900><00:17.900>the wolf<00:18.381> in sheep's skin
	 *
	 * i.e. each segment is between its start, and its end, and so is the space between two segments that follow one another.
	 * (in time as well: a space doesn't go back in time when the segments around it aren't in order)
	 */
	fun toRaw(): String {
		if (segments.isEmpty()) return (if (party != null) "$party:" else lead) + text

		fun tag(time: Long) = "<" + LrcUtils.formatTime(time, forceMillis = true) + ">"

		val builder = StringBuilder()
		if (party != null) builder.append(party).append(':')

		var token = 0
		segments.forEachIndexed { i, segment ->
			while (token < segment.first) builder.append(tokens[token++]) // not timed

			builder.append(tag(segment.start))
			while (token < segment.last) builder.append(tokens[token++])

			// the whitespace that follows the last word of the segment isn't part of it
			val word = tokens[token++]
			val space = word.substring(word.trimEnd().length)
			builder.append(word, 0, word.length - space.length).append(tag(segment.end))

			val next = segments.getOrNull(i + 1)
			if (space.isNotEmpty() && next != null && next.first == token && next.start >= segment.end) builder.append(tag(segment.end)).append(space).append(tag(next.start))
			else builder.append(space)
		}
		while (token < tokens.size) builder.append(tokens[token++])

		return builder.toString()
	}

	/** The line as a lyrics entry at the given time */
	fun toEntry(time: Long): LrcEntryLine {
		if (segments.isEmpty() && party == null) return LrcEntryLine(time, text, toRaw())

		val words = segments.map { LrcEntryLineExt.WordSegment(textOf(it), it.start, it.end) }
		return LrcEntryLineExt(time, text, toRaw(), party, words.ifEmpty { null })
	}

	companion object {
		private const val MIN_DURATION = 10L // a segment can't end before it starts
		private val TOKEN = Regex("""\S+\s*""")

		/**
		 * Puts a line together from its text, and what's known about it in terms of that text
		 * @param starts where tokens start. The words of the text always do, so this is about the ones that start inside words
		 * @param ranges what's timed. Words are split where ranges start/end inside of them
		 */
		private fun build(party: String?, lead: String, text: String, starts: Collection<Int>, ranges: List<TimedRange>): SegmentedLine {
			val tokenStarts = java.util.TreeSet<Int>()

			fun add(offset: Int) {
				if (offset in text.indices && !text[offset].isWhitespace()) tokenStarts.add(offset)
			}
			TOKEN.findAll(text).forEach { tokenStarts.add(it.range.first) }
			starts.forEach { add(it) }
			ranges.forEach { add(it.start); add(it.end) }

			val sorted = tokenStarts.toList()
			val tokens = sorted.mapIndexed { i, start -> text.substring(start, sorted.getOrElse(i + 1) { text.length }) }

			fun tokenAt(offset: Int): Int = sorted.indexOfLast { it <= offset }.coerceAtLeast(0)

			val segments = ArrayList<Segment>()
			for (range in ranges.sortedBy { it.start }) {
				if (range.start < 0 || range.end > text.length || range.start >= range.end) continue

				val first = tokenAt(range.start)
				val last = tokenAt(range.end - 1)
				if (segments.isNotEmpty() && segments.last().last >= first) continue // a token belongs to one segment

				segments.add(Segment(first, last, range.startTime, range.endTime))
			}

			return SegmentedLine(party, lead, tokens, segments)
		}

		fun of(line: LrcEntryLine): SegmentedLine {
			val text = line.getText().trim()
			val extended = line as? LrcEntryLineExt
			val lead = if (extended == null) line.getRaw().takeWhile { it == ' ' || it == '\t' } else ""

			// the words of the file are looked up in the text (in order) to figure out what they cover
			val ranges = ArrayList<TimedRange>()
			var searchStart = 0
			for (word in extended?.getWords() ?: emptyList()) {
				val wordText = word.text.trim()
				if (wordText.isEmpty() || word.endTime <= word.startTime) continue // separators, and text that isn't actually timed

				val start = text.indexOf(wordText, searchStart)
				if (start == -1) continue
				searchStart = start + wordText.length

				ranges.add(TimedRange(start, searchStart, word.startTime, word.endTime))
			}

			return build(extended?.getPartyId(), lead, text, emptyList(), ranges)
		}

		/** A new (not timed) line */
		fun of(text: String): SegmentedLine = build(null, "", text.trim(), emptyList(), emptyList())
	}
}
