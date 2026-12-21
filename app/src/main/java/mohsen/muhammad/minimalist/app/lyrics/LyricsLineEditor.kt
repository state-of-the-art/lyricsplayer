package mohsen.muhammad.minimalist.app.lyrics

import android.graphics.Typeface
import android.os.SystemClock
import android.text.Editable
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.core.content.ContextCompat
import mohsen.muhammad.minimalist.R
import mohsen.muhammad.minimalist.core.OnTextChangeListener
import mohsen.muhammad.minimalist.databinding.PageLyricsBinding

/**
 * The line editor ("in place" editing): the lyrics look the way they do when they're played, except that the text of each line can be edited,
 * and the times of the line that's being edited (and of the segment that the cursor is in) are shown in the inspector below, where they can be adjusted.
 *
 * Enter splits a line, backspace at the beginning of a line joins it with the one before it.
 * Timed segments are tinted (alternately, so that neighbours can be told apart), and they keep their times as the text around them is edited.
 *
 * The lines themselves are [LyricsDocument.Row]s: this class is only the UI on top of them.
 */
class LyricsLineEditor(private val page: PageLyricsBinding) {

	private class Line(val view: View, val time: TextView, val text: LineEditText, var row: LyricsDocument.Row)

	// what marks a timed segment in the text
	private class SegmentSpan(color: Int) : BackgroundColorSpan(color)

	private val context = page.root.context
	private val inflater = LayoutInflater.from(context)
	private val scrollView = page.lineEditorScrollView
	private val container = page.lineEditorRows

	private val playingColor = ContextCompat.getColor(context, R.color.mainForegroundLrc)
	private val idleColor = ContextCompat.getColor(context, R.color.explorerForegroundLight)
	private val segmentColors = intArrayOf(playingColor and 0x00FFFFFF or 0x30000000, playingColor and 0x00FFFFFF or 0x16000000)

	private val lines = ArrayList<Line>()
	private var meta: List<LrcEntryMeta> = emptyList()
	private var baseline = "" // what the lines amounted to when they were loaded

	private var focused: Line? = null
	private var playing: Line? = null
	private var isBinding = false // the text is being set by us (as opposed to edited by the user)
	private var lastTouch = 0L

	/** Something was edited */
	var onChanged: (() -> Unit)? = null

	/** A line was asked to be played */
	var onPlayRequested: ((time: Long) -> Unit)? = null

	var positionProvider: (() -> Long)? = null

	init {
		// the lyrics follow the playback, unless the user is looking at something else
		scrollView.setOnTouchListener { _, event ->
			if (event.actionMasked != MotionEvent.ACTION_CANCEL) lastTouch = SystemClock.uptimeMillis()
			false
		}

		page.lineTimeBack.setNudge { step -> moveLine(-LINE_STEP * step) }
		page.lineTimeForward.setNudge { step -> moveLine(LINE_STEP * step) }
		page.segmentStartBack.setNudge { step -> moveSegment(-SEGMENT_STEP * step, 0) }
		page.segmentStartForward.setNudge { step -> moveSegment(SEGMENT_STEP * step, 0) }
		page.segmentEndBack.setNudge { step -> moveSegment(0, -SEGMENT_STEP * step) }
		page.segmentEndForward.setNudge { step -> moveSegment(0, SEGMENT_STEP * step) }

		page.lineTimeNow.setOnClickListener { setLineTimeToNow() }
		page.linePlay.setOnClickListener { focused?.row?.time?.let { onPlayRequested?.invoke(it) } }
		page.lineDelete.setOnClickListener { focused?.let { delete(it) } }
	}

	// a tap is one step, a long press is 10
	private fun View.setNudge(action: (steps: Int) -> Unit) {
		setOnClickListener { action(1) }
		setOnLongClickListener { action(10); true }
	}

	// region content

	/** Displays the given content of a lyrics file */
	fun load(content: String) {
		val document = LyricsDocument.parse(content)

		clear()
		meta = document.meta

		// there's always a line to type in
		val rows = document.rows.ifEmpty { listOf(LyricsDocument.Row(null, SegmentedLine.of(""))) }
		for (row in rows) add(row, lines.size)

		baseline = serialize()
		scrollView.scrollTo(0, 0)
		updateTime(positionProvider?.invoke() ?: 0, jump = true)
		updateInspector()
	}

	fun clear() {
		container.requestFocus() // takes the focus off the line that's about to go
		container.removeAllViews()
		lines.clear()

		focused = null
		playing = null
		updateInspector()
	}

	/** The content of the lyrics file that the lines amount to */
	fun serialize(): String = LyricsDocument(meta, lines.map { it.row }).serialize()

	/** Whether anything was changed since the content was loaded */
	val isModified: Boolean
		get() = serialize() != baseline

	val isBlank: Boolean
		get() = lines.all { it.row.line.text.isBlank() }

	/** Takes the cursor out of the text (which is what the keyboard, and the inspector are up for) */
	fun clearFocus() {
		container.requestFocus()
	}

	/** The text field that's being edited, if any */
	val focusedView: View?
		get() = focused?.text

	// endregion

	// region lines

	private fun add(row: LyricsDocument.Row, index: Int): Line {
		val view = inflater.inflate(R.layout.item_lyrics_line, container, false)
		val line = Line(view, view.findViewById(R.id.lineTime), view.findViewById(R.id.lineText), row)

		setText(line, row.line.text)
		line.time.text = formatTime(row.time)

		line.time.setOnClickListener { line.row.time?.let { time -> onPlayRequested?.invoke(time) } }

		line.text.addTextChangedListener(object : OnTextChangeListener {
			override fun afterTextChanged(s: Editable?) {
				if (!isBinding) onTextChanged(line, s.toString())
			}
		})
		line.text.onBackspaceAtStart = { joinWithPrevious(line) }
		line.text.onCursorMoved = { if (focused === line && !isBinding) updateInspector() }
		line.text.setOnFocusChangeListener { _, hasFocus ->
			if (hasFocus) focused = line
			else if (focused === line) focused = null
			updateInspector()
		}

		lines.add(index, line)
		container.addView(view, index)
		return line
	}

	private fun remove(line: Line) {
		if (playing === line) playing = null
		if (focused === line) focused = null

		lines.remove(line)
		container.removeView(line.view)
	}

	// sets the text of a line without it counting as an edit
	private fun setText(line: Line, text: String) {
		isBinding = true
		line.text.setText(text)
		isBinding = false

		tintSegments(line)
	}

	private fun focus(line: Line, cursor: Int) {
		line.text.requestFocus()
		line.text.setSelection(cursor.coerceIn(0, line.text.length()))
	}

	// the row of a line changed: its time, or the timing of its words (the text is what the user is typing, so it's up to date)
	private fun update(line: Line, row: LyricsDocument.Row) {
		line.row = row
		line.time.text = formatTime(row.time)

		tintSegments(line)
		updateInspector()
		onChanged?.invoke()
	}

	private fun onTextChanged(line: Line, text: String) {
		if (text.contains('\n')) {
			split(line, text)
			return
		}

		// whitespace around the text is ignored...and ignoring it properly means that it doesn't count as a change either
		if (text.trim() != line.row.line.text) line.row = line.row.withLine(line.row.line.withText(text))

		tintSegments(line)
		updateInspector()
		onChanged?.invoke()
	}

	// a new line in the text (enter, or something that was pasted) is a new line of the lyrics
	private fun split(line: Line, text: String) {
		val index = lines.indexOf(line)
		val parts = text.split('\n')
		val old = line.row.line

		val rows = ArrayList<LyricsDocument.Row>()

		if (parts.size == 2 && text.replace("\n", "").trim() == old.text) {
			// enter was pressed: both halves keep the times of their words
			val offset = parts[0].length - (text.length - text.trimStart().length)
			val (first, second) = old.splitAt(offset)

			rows.add(line.row.withLine(first))
			rows.add(LyricsDocument.Row(second.segments.firstOrNull()?.takeIf { it.first == 0 }?.start, second))

		} else {
			rows.add(line.row.withLine(old.withText(parts[0])))
			for (i in 1 until parts.size) rows.add(LyricsDocument.Row(null, SegmentedLine.of(parts[i])))
		}

		line.row = rows[0]
		setText(line, rows[0].line.text)

		var last = line
		for (i in 1 until rows.size) last = add(rows[i], index + i)

		focus(last, 0)
		updateInspector()
		onChanged?.invoke()
	}

	// backspace at the beginning of a line
	private fun joinWithPrevious(line: Line): Boolean {
		val index = lines.indexOf(line)
		if (index <= 0) return false

		val previous = lines[index - 1]
		val previousText = previous.row.line.text
		val text = line.row.line.text

		when {
			// an empty line is simply removed
			text.isEmpty() -> {
				remove(line)
				focus(previous, previous.text.length())
			}

			// ...and so is an empty line that's backspaced into (the line keeps its time that way)
			previousText.isEmpty() && previous.row.time == null -> {
				remove(previous)
				focus(line, 0)
			}

			else -> {
				previous.row = previous.row.withLine(previous.row.line.joined(line.row.line))
				setText(previous, previous.row.line.text)

				remove(line)
				focus(previous, if (previousText.isEmpty()) 0 else previousText.length + 1)
			}
		}

		updateInspector()
		onChanged?.invoke()
		return true
	}

	private fun delete(line: Line) {
		val index = lines.indexOf(line)

		// the last one standing is emptied instead
		if (lines.size == 1) {
			line.row = LyricsDocument.Row(null, SegmentedLine.of(""))
			line.time.text = formatTime(null)
			setText(line, "")

		} else {
			remove(line)
			focus(lines[index.coerceAtMost(lines.size - 1)], 0)
		}

		updateInspector()
		onChanged?.invoke()
	}

	// timed segments are tinted
	private fun tintSegments(line: Line) {
		val editable = line.text.text ?: return
		for (span in editable.getSpans(0, editable.length, SegmentSpan::class.java)) editable.removeSpan(span)

		val segmented = line.row.line
		val shift = editable.length - editable.toString().trimStart().length // the text of the line doesn't have the whitespace that the field may start with

		segmented.segments.forEachIndexed { i, segment ->
			val start = (segmented.tokenStart(segment.first) + shift).coerceIn(0, editable.length)
			val end = (segmented.tokenEnd(segment.last) + shift).coerceIn(start, editable.length)
			if (start < end) editable.setSpan(SegmentSpan(segmentColors[i % 2]), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
		}
	}

	// endregion

	// region inspector

	// the segment that the cursor of the focused line is in
	private fun getFocusedSegment(): SegmentedLine.Segment? {
		val line = focused ?: return null
		val segmented = line.row.line
		if (segmented.tokens.isEmpty()) return null

		val text = line.text.text?.toString() ?: return null
		val cursor = line.text.selectionStart.coerceAtLeast(0) - (text.length - text.trimStart().length)

		// (right after a word is still that word: that's where the cursor is when the word was just typed, or tapped at its end)
		return segmented.segmentAt(segmented.tokenAt(cursor.coerceAtLeast(0)))
	}

	private fun updateInspector() {
		val line = focused
		page.inspector.visibility = if (line != null) View.VISIBLE else View.GONE
		if (line == null) return

		val time = line.row.time
		page.lineTimeValue.text = formatTime(time)
		page.lineTimeBack.isEnabled = time != null
		page.lineTimeForward.isEnabled = time != null
		page.lineTimeBack.alpha = if (time != null) 1f else DISABLED_ALPHA
		page.lineTimeForward.alpha = if (time != null) 1f else DISABLED_ALPHA
		page.linePlay.alpha = if (time != null) 1f else DISABLED_ALPHA

		val segment = getFocusedSegment()
		if (segment != null) {
			page.segmentText.text = line.row.line.textOf(segment)
			page.segmentText.setTypeface(null, Typeface.BOLD)
			page.segmentTimes.visibility = View.VISIBLE
			page.segmentStartValue.text = LrcUtils.formatTime(segment.start, forceMillis = true)
			page.segmentEndValue.text = LrcUtils.formatTime(segment.end, forceMillis = true)

		} else {
			page.segmentText.setText(if (line.row.line.tokens.isEmpty()) R.string.lyrics_segment_empty else R.string.lyrics_segment_none)
			page.segmentText.setTypeface(null, Typeface.NORMAL)
			page.segmentTimes.visibility = View.GONE
		}
	}

	private fun moveLine(delta: Long) {
		val line = focused ?: return
		val time = line.row.time ?: return
		update(line, line.row.withTime(time + delta))
	}

	private fun setLineTimeToNow() {
		val line = focused ?: return
		val position = positionProvider?.invoke() ?: return
		update(line, line.row.withTime(position / TIME_PRECISION * TIME_PRECISION))
	}

	private fun moveSegment(startDelta: Long, endDelta: Long) {
		val line = focused ?: return
		val segment = getFocusedSegment() ?: return

		val start = (segment.start + startDelta).coerceAtLeast(0)
		val end = (segment.end + endDelta).coerceAtLeast(0)
		if (end <= start) return // a segment doesn't end before it starts

		val segmented = line.row.line.withTimes(segment, start, end)

		// a line starts when its first word does
		val time = if (segment.first == 0 && line.row.time != null) start else line.row.time
		update(line, LyricsDocument.Row(time, segmented))
	}

	// endregion

	// region playback

	/**
	 * Marks the line that's playing, and keeps it in sight (unless the user is busy elsewhere)
	 * @param jump true to get to the line right away, wherever it is
	 */
	fun updateTime(position: Long, jump: Boolean = false) {
		var current: Line? = null
		var currentTime = -1L

		// the times aren't necessarily in order while they're being worked on, so it's the latest one that's not in the future
		for (line in lines) {
			val time = line.row.time ?: continue
			if (time in currentTime..position) {
				current = line
				currentTime = time
			}
		}
		if (current === playing && !jump) return

		playing?.let {
			it.text.setTextColor(idleColor)
			it.time.setTextColor(idleColor)
		}
		current?.let {
			it.text.setTextColor(playingColor)
			it.time.setTextColor(playingColor)
		}
		playing = current

		if (current == null || focused != null) return
		if (!jump && SystemClock.uptimeMillis() - lastTouch < FOLLOW_DELAY) return

		val target = current.view
		scrollView.post {
			val y = (target.top - (scrollView.height - target.height) / 3).coerceAtLeast(0)
			if (jump) scrollView.scrollTo(0, y) else scrollView.smoothScrollTo(0, y)
		}
	}

	// endregion

	private fun formatTime(time: Long?): String = if (time != null) LrcUtils.formatTime(time) else context.getString(R.string.lyrics_not_synced)

	companion object {
		private const val LINE_STEP = 100L
		private const val SEGMENT_STEP = 50L
		private const val TIME_PRECISION = 10L
		private const val FOLLOW_DELAY = 3000L // how long the lyrics stay put after the user scrolled them
		private const val DISABLED_ALPHA = 0.3f
	}
}
