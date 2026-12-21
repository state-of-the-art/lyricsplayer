package mohsen.muhammad.minimalist.app.lyrics

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale

/**
 * Lyrics parsing/formatting utilities
 * Adapted from RetroMusicPlayer
 *
 * Nothing in here depends on Android, so it's all unit tested (see LrcUtilsTest)
 */
object LrcUtils {

    private const val TIME = """(\d{1,3}):(\d\d)(?:[.:](\d{1,3}))?"""

    private val PATTERN_METADATA = Regex("""\[[a-zA-Z]+:.*]""")
    private val PATTERN_LINE = Regex("""^((?:\[$TIME])+)(.*)$""")
    private val PATTERN_TIME = Regex("""\[$TIME]""")
    private val PATTERN_PARTY = Regex("""^(v[1-9]|[cfmg]|\w{1,2}):(.+)$""")
    private val PATTERN_WORD_BEFORE = Regex("""<($TIME)>\s*([^<\s]+)""")
    private val PATTERN_WORD_PAIRED = Regex("""<($TIME)>([^<]+)<($TIME)>""")
    private val PATTERN_INLINE_TIME = Regex("""<$TIME>""")
    private val PATTERN_INLINE_TAG = Regex("<[^>]+>")
    private val PATTERN_INLINE_MILLIS = Regex("""<\d{1,3}:\d\d[.:]\d{3}>""")

    private const val SECOND = 1000L
    private const val MINUTE = 60 * SECOND

    private const val MAX_FILE_SIZE = 1024 * 1024L // lyrics files are a few KBs...anything this big is something else

    const val TOOL_NAME = "rLrcPlay"

    /**
     * The result of parsing a lyrics file
     * @param entries what's displayed (lines, and the generated wait indicators), sorted by time
     * @param meta the metadata tags of the file ([ar:], [ti:], etc.) in the order that they were found
     * @param isText whether these are plain (not timestamped) lyrics
     */
    class ParsedLyrics(val entries: List<LrcEntry>, val meta: List<LrcEntryMeta>, val isText: Boolean) {

        /** The lines as they should be listed for syncing: no wait indicators, and plain text lines become (unsynced) lines */
        fun toSyncLines(): List<LrcEntryLine> = entries.mapNotNull {
            when (it) {
                is LrcEntryLine -> it
                is LrcEntryTxt -> LrcEntryLine(0L, it.getText(), " " + it.getText())
                else -> null
            }
        }
    }

    /**
     * Parse lyrics from file
     */
    fun parseLrc(lrcFile: File?): ParsedLyrics? {
        val content = readText(lrcFile) ?: return null
        return parse(content)
    }

    /**
     * Reads a lyrics file. Most are UTF-8, but there's the occasional file in some legacy encoding.
     */
    fun readText(file: File?): String? {
        if (file == null || !file.isFile || file.length() > MAX_FILE_SIZE) return null

        return try {
            decode(file.readBytes())
        } catch (e: Exception) {
            null
        }
    }

    fun decode(bytes: ByteArray): String {
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()

        } catch (e: CharacterCodingException) {
            // not UTF-8...a text that's mostly made up of "high" bytes is probably cyrillic, otherwise it's western with the odd accent/quote
            val highBytes = bytes.count { it < 0 }
            val charset = if (highBytes > bytes.size / 4) "windows-1251" else "windows-1252"
            String(bytes, Charset.forName(charset))
        }

        return text.removePrefix("\uFEFF") // BOM
    }

    /**
     * Parse the content of a lyrics file (returns null if there's nothing in there)
     */
    fun parse(content: String): ParsedLyrics? {
        val lines = content.lines()

        return if (lines.any { hasTimestamp(it) }) parseSyncedLyrics(lines)
        else parseTextLyrics(lines)
    }

    /**
     * Whether the content has timestamped lines
     */
    fun hasTimestamps(content: String): Boolean = content.lineSequence().any { hasTimestamp(it) }

    private fun hasTimestamp(line: String): Boolean = PATTERN_LINE.containsMatchIn(line.trim())

    private fun parseSyncedLyrics(lines: List<String>): ParsedLyrics? {
        val meta = mutableListOf<LrcEntryMeta>()
        val entries = mutableListOf<LrcEntryLine>()

        for (line in lines) {
            val trimmedLine = line.trim()
            if (trimmedLine.isEmpty()) continue

            val metaEntry = parseMetadata(trimmedLine)
            if (metaEntry != null) meta.add(metaEntry)
            else entries.addAll(parseLine(trimmedLine))
        }

        if (entries.isEmpty()) return null

        entries.sortBy { it.getTime() } // stable, so lines that share a timestamp stay in the order they were written
        return ParsedLyrics(addWaitEntries(entries), meta, false)
    }

    /**
     * Parse text-based lyrics (TXT files or non-timestamped LRC files)
     */
    private fun parseTextLyrics(lines: List<String>): ParsedLyrics? {
        val meta = mutableListOf<LrcEntryMeta>()
        val entries = mutableListOf<LrcEntry>()

        for (line in lines) {
            val trimmedLine = line.trim()
            if (trimmedLine.isEmpty()) continue

            // Keep metadata in special entry
            val metaEntry = parseMetadata(trimmedLine)
            if (metaEntry != null) meta.add(metaEntry)
            else entries.add(LrcEntryTxt(trimmedLine, entries.size))
        }

        return if (entries.isNotEmpty()) ParsedLyrics(entries, meta, true) else null
    }

    /**
     * Parse a metadata line (like [ar:Artist], [ti:Title], etc.)
     */
    internal fun parseMetadata(line: String): LrcEntryMeta? {
        if (!PATTERN_METADATA.matches(line)) return null

        val key = line.substringBefore(":").removePrefix("[")
        val value = line.substringAfter(":").removeSuffix("]")
        return LrcEntryMeta(key, value)
    }

    /**
     * Parse a single line of lyrics. A line can have several timestamps (for repeated lines), so it results in an entry for each.
     */
    private fun parseLine(line: String): List<LrcEntryLine> {
        val lineMatch = PATTERN_LINE.find(line) ?: return emptyList()

        val times = PATTERN_TIME.findAll(lineMatch.groupValues[1]).map { toMillis(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }.toList()
        val raw = lineMatch.groupValues.last() // what follows the timestamps, as is

        // multi-part line (with party identifier)?
        val partyMatch = PATTERN_PARTY.find(raw)
        val partyId = partyMatch?.groupValues?.get(1)
        val textWithTiming = partyMatch?.groupValues?.get(2) ?: raw

        // word-level timing?
        val words = parseWordTiming(textWithTiming)

        if (partyId == null && words == null) {
            val text = raw.trim()
            return times.map { LrcEntryLine(it, text, raw) }
        }

        val text = getCleanText(textWithTiming)
        return times.map { LrcEntryLineExt(it, text, raw, partyId, words) }
    }

    /**
     * Parse word-level timing from text
     */
    private fun parseWordTiming(text: String): List<LrcEntryLineExt.WordSegment>? {
        val words = mutableListOf<LrcEntryLineExt.WordSegment>()
        var offset = 0 // where we are in the text without the tags
        var lastEnd = 0

        // Try paired timestamp format first: <start>word<end>
        val paired = PATTERN_WORD_PAIRED.findAll(text).toList()
        if (paired.isNotEmpty()) {
            for (match in paired) {
                val wordText = match.groupValues[5]
                val startTime = toMillis(match.groupValues[2], match.groupValues[3], match.groupValues[4])
                val endTime = toMillis(match.groupValues[7], match.groupValues[8], match.groupValues[9])

                words.add(LrcEntryLineExt.WordSegment(wordText, startTime, endTime, offset, offset + wordText.length))
                offset += wordText.length
                lastEnd = match.range.last + 1
            }

        } else {
            // Try before-word format: <time> word
            val before = PATTERN_WORD_BEFORE.findAll(text).toList()
            if (before.isEmpty()) return null

            for (match in before) {
                val wordText = match.groupValues[5]
                val time = toMillis(match.groupValues[2], match.groupValues[3], match.groupValues[4])

                words.add(LrcEntryLineExt.WordSegment(wordText, time, time, offset, offset + wordText.length)) // the end time is updated below
                offset += wordText.length
                lastEnd = match.range.last + 1
            }

            // a word ends when the next one starts
            for (i in 0 until words.size - 1) {
                words[i] = words[i].copy(endTime = words[i + 1].startTime)
            }
        }

        // Add remaining text without timing
        if (lastEnd < text.length) {
            val remainingText = getCleanText(text.substring(lastEnd))
            if (remainingText.isNotEmpty()) {
                val time = words.lastOrNull()?.endTime ?: 0
                words.add(LrcEntryLineExt.WordSegment(remainingText, time, time, offset, offset + remainingText.length))
            }
        }

        return words.ifEmpty { null }
    }

    private fun toMillis(minutes: String, seconds: String, fraction: String): Long {
        val millis = when (fraction.length) {
            0 -> 0L
            1 -> fraction.toLong() * 100
            2 -> fraction.toLong() * 10
            else -> fraction.toLong()
        }
        return minutes.toLong() * MINUTE + seconds.toLong() * SECOND + millis
    }

    /**
     * Remove timing markup from text
     */
    private fun getCleanText(text: String): String {
        return text.replace(PATTERN_INLINE_TAG, "").trim()
    }

    /**
     * Moves the word timings (<mm:ss.xx>) of a line by the given amount
     */
    fun shiftInlineTimes(raw: String, deltaMillis: Long): String {
        if (deltaMillis == 0L) return raw

        return PATTERN_INLINE_TIME.replace(raw) { match ->
            val time = toMillis(match.groupValues[1], match.groupValues[2], match.groupValues[3]) + deltaMillis
            "<${formatTime(time.coerceAtLeast(0), forceMillis = match.groupValues[3].length == 3)}>"
        }
    }

    /**
     * Add wait entries for long pauses and intro
     */
    private fun addWaitEntries(lines: List<LrcEntryLine>): List<LrcEntry> {
        if (lines.isEmpty()) return emptyList()

        val result = mutableListOf<LrcEntry>()

        // Calculate pause statistics
        val pauses = mutableListOf<Long>()
        for (i in 1 until lines.size) {
            val pause = lines[i].getTime() - lines[i - 1].getTime()
            if (pause > 0) pauses.add(pause)
        }

        // Calculate mean pause duration (5 seconds if no pauses found)
        val meanPause = if (pauses.isNotEmpty()) pauses.sum() / pauses.size else 5 * SECOND

        // Threshold for long pauses (5 times the mean, minimum 10 seconds)
        val longPauseThreshold = maxOf(meanPause * 5, 10 * SECOND)

        // Add intro wait entry if first lyrics starts after 5 seconds
        val firstLyricsTime = lines.first().getTime()
        if (firstLyricsTime > 5 * SECOND) {
            result.add(LrcEntryWait(0L, firstLyricsTime, LrcEntryWait.WaitReason.INTRO))
        }

        // Add lyrics and wait entries for long pauses
        for (i in lines.indices) {
            result.add(lines[i])
            if (i == lines.size - 1) break

            // Check if there's a long pause before the next lyrics
            val currentTime = lines[i].getTime()
            val nextTime = lines[i + 1].getTime()

            if (nextTime - currentTime >= longPauseThreshold) {
                // Start wait 5 second after current lyrics
                result.add(LrcEntryWait(currentTime + 5 * SECOND, nextTime, LrcEntryWait.WaitReason.LONG_PAUSE))
            }
        }

        return result
    }

    /**
     * Builds the content of an LRC file.
     * Lines that weren't synced yet (i.e. they're at 00:00, as plain text lyrics start out) are placed a second after the line before them.
     */
    fun buildLrc(meta: List<LrcEntryMeta>, lines: List<LrcEntryLine>): String {
        val builder = StringBuilder()

        // the tool tag is ours
        val toolTag = LrcEntryMeta("tool", TOOL_NAME)
        val tags = meta.map { if (it.getKey() == "tool") toolTag else it }.toMutableList()
        if (!tags.contains(toolTag)) tags.add(0, toolTag)

        for (tag in tags) builder.append('[').append(tag.getKey()).append(':').append(tag.getValue()).append("]\n")

        var lastTime = 0L
        lines.forEachIndexed { index, line ->
            var time = line.getTime()
            if (time == 0L && index > 0) time = lastTime + SECOND
            lastTime = time

            // a line that's timed word by word in milliseconds has its own time in milliseconds as well (that's how such files are written,
            // and it keeps their lines as they were when the file is saved after a small change)
            val isInMillis = PATTERN_INLINE_MILLIS.containsMatchIn(line.getRaw())
            builder.append('[').append(formatTime(time, isInMillis)).append(']').append(line.getRaw()).append('\n')
        }

        return builder.toString()
    }

    /**
     * Format time in milliseconds to LRC format: mm:ss.xx (or mm:ss.xxx when the time doesn't fit in hundredths)
     */
    fun formatTime(timeMs: Long, forceMillis: Boolean = false): String {
        val minutes = timeMs / MINUTE
        val seconds = (timeMs % MINUTE) / SECOND
        val millis = timeMs % SECOND

        return if (forceMillis || millis % 10 != 0L) String.format(Locale.US, "%02d:%02d.%03d", minutes, seconds, millis)
        else String.format(Locale.US, "%02d:%02d.%02d", minutes, seconds, millis / 10)
    }

    /**
     * Format countdown time as seconds
     */
    fun formatCountdown(milli: Long): String {
        return (milli / SECOND).coerceAtLeast(0).toString()
    }
}
