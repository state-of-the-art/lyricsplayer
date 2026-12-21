package mohsen.muhammad.minimalist.app.lyrics

/**
 * The gesture of the word sync: the finger goes down on a word of a line, and follows the singing along the line.
 * Each word is sung from when the finger gets to it, until the finger leaves it. A word that the finger lingers on (a long note)
 * is timed in parts, the way the finger moved along it.
 *
 * This is the record of where the finger was, and when (positions along the line, and playback times).
 * The finger only counts as it moves forward: singing doesn't go back, and fingers aren't that steady.
 * No Android dependencies in here (see WordTraceTest).
 */
class WordTrace(start: Float, startTime: Long) {

	/**
	 * A word of the line that's traced
	 * @param start where it starts in the text of the line
	 * @param edges where its characters start along the line, and where the last one ends (so, one more than it has characters)
	 */
	class Word(val start: Int, val edges: FloatArray) {
		val end: Int get() = start + edges.size - 1
		val left: Float get() = edges.first()
		val right: Float get() = edges.last()
	}

	// the path of the finger: a position is in there twice when the finger rested at it (when it got there, and when it moved on)
	private val positions = ArrayList<Float>()
	private val times = ArrayList<Long>()
	private var lastTime = startTime

	/** How far along the line the finger got */
	var frontier = start
		private set

	val start: Float get() = positions[0]

	init {
		positions.add(start)
		times.add(startTime)
	}

	fun moveTo(position: Float, time: Long) {
		if (position > frontier) {
			// it's been here until the last time we heard of it
			if (lastTime > times.last()) {
				positions.add(frontier)
				times.add(lastTime)
			}

			positions.add(position)
			times.add(maxOf(time, times.last()))
			frontier = position
		}
		lastTime = maxOf(time, lastTime)
	}

	/** When the finger got to the given position */
	fun timeAt(position: Float): Long {
		val index = positions.indexOfFirst { it >= position }
		if (index <= 0) return times[0]

		val from = positions[index - 1]
		val to = positions[index]
		if (to <= from) return times[index]

		return times[index - 1] + ((position - from) / (to - from) * (times[index] - times[index - 1])).toLong()
	}

	/**
	 * The finger was lifted: what was sung when, in terms of the text of the line
	 * @param time the playback position at that moment
	 * @param words the words of the line, in order
	 */
	fun finish(time: Long, words: List<Word>): List<SegmentedLine.TimedRange> {
		val endTime = maxOf(time, lastTime)
		if (endTime - times[0] < MIN_DURATION) return emptyList() // time stood still (the track isn't playing)

		// when the finger got to a position...or didn't
		fun reached(position: Float): Long = if (frontier >= position) timeAt(position) else endTime

		val result = ArrayList<SegmentedLine.TimedRange>()
		for (word in words) {
			if (word.edges.size < 2 || word.right <= start) continue // behind where the finger went down
			if (word.left >= frontier && word.left > start) break // the finger didn't get this far

			val enter = timeAt(word.left)
			val exit = reached(word.right)

			// lifting a finger isn't a clean move: barely making it into the next word on the way out doesn't count
			val isBarelyEntered = word.left > start && frontier < word.left + (word.right - word.left) * OVERSHOOT_FRACTION
			if (isBarelyEntered && exit - enter < OVERSHOOT_DURATION) break
			// most words are one part. A long one that the finger went all the way through is timed the way the finger moved through it
			val last = word.edges.size - 1
			if (exit - enter < LETTERS_DURATION || frontier < word.right || last < 2) {
				result.add(SegmentedLine.TimedRange(word.start, word.end, enter, exit))
				continue
			}

			// when the finger got to each of the characters
			val edgeTimes = LongArray(word.edges.size)
			edgeTimes[0] = enter
			for (i in 1..last) edgeTimes[i] = (if (i == last) exit else timeAt(word.edges[i])).coerceIn(edgeTimes[i - 1], exit)

			// the word is cut where the finger didn't keep its pace (going through a word steadily is one part, however long it takes)
			val cuts = java.util.TreeSet<Int>()
			cuts.add(0)
			cuts.add(last)

			fun cut(from: Int, to: Int) {
				var worst = -1
				var worstDeviation = PACE_TOLERANCE

				for (i in from + 1 until to) {
					val steady = edgeTimes[from] + ((word.edges[i] - word.edges[from]) / (word.edges[to] - word.edges[from]) * (edgeTimes[to] - edgeTimes[from])).toLong()
					val deviation = kotlin.math.abs(edgeTimes[i] - steady)
					if (deviation > worstDeviation) {
						worst = i
						worstDeviation = deviation
					}
				}
				if (worst == -1) return

				cuts.add(worst)
				cut(from, worst)
				cut(worst, to)
			}
			cut(0, last)

			// ...but a part has to be long enough to matter: a finger that rests on a word gets to that spot, and leaves it in no time,
			// which doesn't make those characters parts of their own
			val parts = ArrayList(cuts)
			var i = 0
			while (parts.size > 2 && i < parts.size - 1) {
				if (edgeTimes[parts[i + 1]] - edgeTimes[parts[i]] >= PART_DURATION) {
					i++
					continue
				}

				parts.removeAt(if (i == 0) 1 else i) // joined with the part before it (or after it, if it's the first)
				i = 0
			}

			for (j in 0 until parts.size - 1) {
				result.add(SegmentedLine.TimedRange(word.start + parts[j], word.start + parts[j + 1], edgeTimes[parts[j]], edgeTimes[parts[j + 1]]))
			}
		}
		return result
	}

	companion object {
		private const val MIN_DURATION = 20L
		private const val LETTERS_DURATION = 700L // a word that takes this long may be timed in parts
		private const val PACE_TOLERANCE = 150L // ...if the finger was this far off from going through it at a steady pace
		private const val PART_DURATION = 150L // ...and the parts are at least this long
		private const val OVERSHOOT_FRACTION = 0.25f
		private const val OVERSHOOT_DURATION = 60L
	}
}
