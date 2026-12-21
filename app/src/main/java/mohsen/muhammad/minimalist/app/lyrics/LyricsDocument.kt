package mohsen.muhammad.minimalist.app.lyrics

/**
 * A lyrics file as the line editor sees it: the metadata tags (which aren't edited, but are written back), and a row per line.
 * No Android dependencies in here (see LyricsDocumentTest).
 */
class LyricsDocument(val meta: List<LrcEntryMeta>, val rows: List<Row>) {

	/**
	 * @param time when the line starts (null if it's not synced)
	 * @param line the words of the line, and how they're timed
	 * @param source the line as it is in the file. It's written back as is for as long as the line isn't edited,
	 * so that opening a file in the editor, and saving it doesn't rewrite lines that are in a format that we'd write differently.
	 */
	class Row(val time: Long?, val line: SegmentedLine, private val source: LrcEntryLine? = null) {

		/** The row at another time, its words moving along with it */
		fun withTime(newTime: Long): Row {
			val target = newTime.coerceAtLeast(0)
			val delta = if (time != null) target - time else 0
			return Row(target, line.shifted(delta), source)
		}

		/** The row with its words changed (the text, or the timing) */
		fun withLine(newLine: SegmentedLine): Row = Row(time, newLine, null)

		fun toEntry(): LrcEntryLine {
			val entryTime = time ?: 0
			if (source == null) return line.toEntry(entryTime)

			return if (source.getTime() == entryTime) source else source.withTime(entryTime)
		}
	}

	/** Whether any of the lines is timed (which makes this an LRC, as opposed to plain text) */
	val isSynced: Boolean
		get() = rows.any { it.time != null }

	/** The content of the lyrics file */
	fun serialize(): String {
		if (!isSynced) {
			val builder = StringBuilder()
			for (tag in meta) builder.append('[').append(tag.getKey()).append(':').append(tag.getValue()).append("]\n")
			builder.append(rows.joinToString("\n") { it.line.text }.trim('\n'))
			return builder.toString().trimEnd() + "\n"
		}

		// empty lines only mean something in an LRC when they're timed (they clear the screen)...otherwise, they're just spacing
		val lines = rows.filter { it.time != null || it.line.text.isNotBlank() }.map { it.toEntry() }
		return LrcUtils.buildLrc(meta, lines)
	}

	companion object {

		fun parse(content: String): LyricsDocument {
			if (LrcUtils.hasTimestamps(content)) {
				val parsed = LrcUtils.parse(content)
				if (parsed != null) {
					val rows = parsed.entries.filterIsInstance<LrcEntryLine>().map { Row(it.getTime(), SegmentedLine.of(it), it) }
					return LyricsDocument(parsed.meta, rows)
				}
			}

			// plain text: a row per line, empty ones included (that's how verses are told apart)
			val meta = ArrayList<LrcEntryMeta>()
			val rows = ArrayList<Row>()

			for (line in content.lines()) {
				val trimmed = line.trim()
				val tag = if (trimmed.isEmpty()) null else LrcUtils.parseMetadata(trimmed)

				if (tag != null) meta.add(tag)
				else if (trimmed.isNotEmpty() || rows.isNotEmpty()) rows.add(Row(null, SegmentedLine.of(trimmed)))
			}
			while (rows.isNotEmpty() && rows.last().line.text.isEmpty()) rows.removeAt(rows.size - 1)

			return LyricsDocument(meta, rows)
		}
	}
}
