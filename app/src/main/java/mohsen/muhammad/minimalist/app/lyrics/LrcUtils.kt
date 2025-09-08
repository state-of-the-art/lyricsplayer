package mohsen.muhammad.minimalist.app.lyrics

import android.text.TextUtils
import android.text.format.DateUtils
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.regex.Pattern

/**
 * Lyrics parsing utilities
 * Adapted from RetroMusicPlayer
 */
object LrcUtils {
    private val PATTERN_LINE = Pattern.compile("((\\[\\d\\d:\\d\\d\\.\\d{2,3}\\])+)(.*)")
    private val PATTERN_TIME = Pattern.compile("\\[(\\d\\d):(\\d\\d)\\.(\\d{2,3})\\]")
    private val PATTERN_PARTY = Pattern.compile("^(?:\\[\\d\\d:\\d\\d\\.\\d{2,3}\\])+(v[1-9]|[cfmg]|\\w{1,2}):(.+)$")
    private val PATTERN_WORD_BEFORE = Pattern.compile("<(\\d\\d:\\d\\d\\.\\d{2,3})>\\s*([^<\\s]+)")
    private val PATTERN_WORD_PAIRED = Pattern.compile("<(\\d\\d:\\d\\d\\.\\d{2,3})>([^<]+)<(\\d\\d:\\d\\d\\.\\d{2,3})>")
    
    /**
     * Parse lyrics from file
     */
    fun parseLrc(lrcFile: File?): List<LrcEntryBase>? {
        if (lrcFile == null || !lrcFile.exists()) {
            return null
        }
        
        // Check if this is a text-based lyrics file
        if (LyricUtil.isTextLyricsFile(lrcFile)) {
            return parseTextLyrics(lrcFile)
        }
        
        val lrcEntryList = mutableListOf<LrcEntry>()
        try {
            val br = BufferedReader(
                InputStreamReader(FileInputStream(lrcFile), StandardCharsets.UTF_8)
            )
            var line: String?
            while (br.readLine().also { line = it } != null) {
                val list = parseLine(line!!)
                if (!list.isNullOrEmpty()) {
                    lrcEntryList.addAll(list)
                }
            }
            br.close()
        } catch (e: IOException) {
            e.printStackTrace()
        }
        
        lrcEntryList.sort()
        return addWaitEntries(lrcEntryList)
    }
    
    /**
     * Parse text-based lyrics (TXT files or non-timestamped LRC files)
     */
    private fun parseTextLyrics(file: File): List<LrcEntryBase>? {
        try {
            val txtEntryList = mutableListOf<TxtEntry>()
            val br = BufferedReader(
                InputStreamReader(FileInputStream(file), StandardCharsets.UTF_8)
            )
            var line: String?
            var lineIndex = 0
            
            while (br.readLine().also { line = it } != null) {
                val trimmedLine = line!!.trim()
                // Skip empty lines and LRC metadata lines (like [ar:Artist], [ti:Title])
                if (trimmedLine.isNotEmpty() && !isLrcMetadata(trimmedLine)) {
                    txtEntryList.add(TxtEntry(trimmedLine, lineIndex))
                    lineIndex++
                }
            }
            br.close()
            
            return if (txtEntryList.isNotEmpty()) txtEntryList else null
        } catch (e: IOException) {
            e.printStackTrace()
            return null
        }
    }
    
    /**
     * Check if a line is LRC metadata (like [ar:Artist], [ti:Title], etc.)
     */
    private fun isLrcMetadata(line: String): Boolean {
        return line.matches(Regex("\\[[a-zA-Z]+:.*\\]"))
    }
    
    /**
     * Parse lyrics from text string
     */
    fun parseLrc(lrcText: String?): List<LrcEntryBase>? {
        if (TextUtils.isEmpty(lrcText)) {
            return null
        }
        
        var text = lrcText!!
        if (text.startsWith("\uFEFF")) {
            text = text.replace("\uFEFF", "")
        }
        
        val lrcEntryList = mutableListOf<LrcEntry>()
        val array = text.split("\n")
        for (line in array) {
            val list = parseLine(line)
            if (!list.isNullOrEmpty()) {
                lrcEntryList.addAll(list)
            }
        }
        
        lrcEntryList.sort()
        return addWaitEntries(lrcEntryList)
    }
    
    /**
     * Parse a single line of lyrics
     */
    private fun parseLine(line: String): List<LrcEntry>? {
        if (TextUtils.isEmpty(line)) {
            return null
        }

        val trimmedLine = line.trim()

        // Check if this is a multi-part line (with party identifier)
        val partyMatcher = PATTERN_PARTY.matcher(trimmedLine)
        if (partyMatcher.matches()) {
            return parseEnhancedLine(trimmedLine, partyMatcher)
        }

        // Check if this is a regular line with timestamps
        val lineMatcher = PATTERN_LINE.matcher(trimmedLine)
        if (!lineMatcher.matches()) {
            return null
        }

        val times = lineMatcher.group(1) ?: return null
        val text = lineMatcher.group(3) ?: return null

        // Check if text contains word-level timing
        val words = parseWordTiming(text)
        val entryList = mutableListOf<LrcEntry>()

        val timeMatcher = PATTERN_TIME.matcher(times)
        while (timeMatcher.find()) {
            val min = timeMatcher.group(1)?.toLongOrNull() ?: 0
            val sec = timeMatcher.group(2)?.toLongOrNull() ?: 0
            val milString = timeMatcher.group(3) ?: "0"
            var mil = milString.toLongOrNull() ?: 0

            // If milliseconds is two digits, multiply by 10
            if (milString.length == 2) {
                mil *= 10
            }

            val time = min * DateUtils.MINUTE_IN_MILLIS + sec * DateUtils.SECOND_IN_MILLIS + mil

            if (words != null) {
                // Create enhanced entry with word timing
                entryList.add(EnhancedLrcEntry(time, getCleanText(text), words = words))
            } else {
                // Create regular entry
                entryList.add(LrcEntry(time, text))
            }
        }
        return entryList
    }

    /**
     * Parse enhanced line with party identifier
     */
    private fun parseEnhancedLine(line: String, partyMatcher: java.util.regex.Matcher): List<LrcEntry>? {
        // Extract time stamps, party ID, and text
        val timeStamps = mutableListOf<Long>()
        val timeMatcher = PATTERN_TIME.matcher(line)

        while (timeMatcher.find()) {
            val min = timeMatcher.group(1)?.toLongOrNull() ?: 0
            val sec = timeMatcher.group(2)?.toLongOrNull() ?: 0
            val milString = timeMatcher.group(3) ?: "0"
            var mil = milString.toLongOrNull() ?: 0

            if (milString.length == 2) {
                mil *= 10
            }

            val time = min * DateUtils.MINUTE_IN_MILLIS + sec * DateUtils.SECOND_IN_MILLIS + mil
            timeStamps.add(time)
        }

        if (timeStamps.isEmpty()) return null

        val partyId = partyMatcher.group(1)
        val textWithTiming = partyMatcher.group(2)?.trim() ?: ""

        // Parse word timing if present
        val words = parseWordTiming(textWithTiming)
        val cleanText = getCleanText(textWithTiming)

        val entryList = mutableListOf<LrcEntry>()
        for (time in timeStamps) {
            if (words != null) {
                entryList.add(EnhancedLrcEntry(time, cleanText, partyId = partyId, words = words))
            } else {
                entryList.add(EnhancedLrcEntry(time, cleanText, partyId = partyId))
            }
        }

        return entryList
    }

    /**
     * Parse word-level timing from text
     */
    private fun parseWordTiming(text: String): List<EnhancedLrcEntry.WordSegment>? {
        val words = mutableListOf<EnhancedLrcEntry.WordSegment>()

        // Try paired timestamp format first: <start>word<end>
        val pairedMatcher = PATTERN_WORD_PAIRED.matcher(text)
        if (pairedMatcher.find()) {
            // Use paired format
            val processedText = StringBuilder()
            var lastEnd = 0

            do {
                val startTimeStr = pairedMatcher.group(1)
                val wordText = pairedMatcher.group(2)
                val endTimeStr = pairedMatcher.group(3)

                val startTime = parseTimeString(startTimeStr)
                val endTime = parseTimeString(endTimeStr)

                val startOffset = processedText.length
                processedText.append(wordText)
                val endOffset = processedText.length

                words.add(EnhancedLrcEntry.WordSegment(
                    text = wordText,
                    startTime = startTime,
                    endTime = endTime,
                    startOffset = startOffset,
                    endOffset = endOffset
                ))

                lastEnd = pairedMatcher.end()
            } while (pairedMatcher.find())

            // Add remaining text without timing
            if (lastEnd < text.length) {
                val remainingText = text.substring(lastEnd).replace(Regex("<[^>]+>"), "").trim()
                if (remainingText.isNotEmpty()) {
                    words.add(EnhancedLrcEntry.WordSegment(
                        text = remainingText,
                        startTime = words.lastOrNull()?.endTime ?: 0,
                        endTime = words.lastOrNull()?.endTime ?: 0,
                        startOffset = processedText.length,
                        endOffset = processedText.length + remainingText.length
                    ))
                    processedText.append(remainingText)
                }
            }

            return if (words.isNotEmpty()) words else null
        }

        // Try before-word format: <time> word
        val beforeMatcher = PATTERN_WORD_BEFORE.matcher(text)
        if (beforeMatcher.find()) {
            var currentTime = 0L
            val processedText = StringBuilder()
            var lastEnd = 0

            do {
                val timeStr = beforeMatcher.group(1)
                val wordText = beforeMatcher.group(2)

                currentTime = parseTimeString(timeStr)

                val startOffset = processedText.length
                processedText.append(wordText)
                val endOffset = processedText.length

                words.add(EnhancedLrcEntry.WordSegment(
                    text = wordText,
                    startTime = currentTime,
                    endTime = currentTime, // Will be updated by next word or end of line
                    startOffset = startOffset,
                    endOffset = endOffset
                ))

                lastEnd = beforeMatcher.end()
            } while (beforeMatcher.find())

            // Update end times based on next word's start time
            for (i in 0 until words.size - 1) {
                words[i] = words[i].copy(endTime = words[i + 1].startTime)
            }

            // Add remaining text without timing
            if (lastEnd < text.length) {
                val remainingText = text.substring(lastEnd).replace(Regex("<[^>]+>"), "").trim()
                if (remainingText.isNotEmpty()) {
                    words.add(EnhancedLrcEntry.WordSegment(
                        text = remainingText,
                        startTime = currentTime,
                        endTime = currentTime,
                        startOffset = processedText.length,
                        endOffset = processedText.length + remainingText.length
                    ))
                    processedText.append(remainingText)
                }
            }

            return if (words.isNotEmpty()) words else null
        }

        return null
    }

    /**
     * Parse time string in format mm:ss.xxx
     */
    private fun parseTimeString(timeStr: String): Long {
        val parts = timeStr.split(":")
        if (parts.size != 2) return 0L

        val min = parts[0].toLongOrNull() ?: 0L
        val secParts = parts[1].split(".")
        val sec = secParts[0].toLongOrNull() ?: 0L
        val mil = if (secParts.size > 1) {
            val milString = secParts[1]
            var mil = milString.toLongOrNull() ?: 0L
            if (milString.length == 2) mil *= 10
            mil
        } else 0L

        return min * DateUtils.MINUTE_IN_MILLIS + sec * DateUtils.SECOND_IN_MILLIS + mil
    }

    /**
     * Remove timing markup from text
     */
    private fun getCleanText(text: String): String {
        return text.replace(Regex("<[^>]+>"), "").trim()
    }
    
    /**
     * Add wait entries for long pauses and intro
     */
    private fun addWaitEntries(lrcEntries: List<LrcEntry>): List<LrcEntryBase> {
        if (lrcEntries.isEmpty()) {
            return emptyList()
        }
        
        val result = mutableListOf<LrcEntryBase>()
        
        // Calculate pause statistics
        val pauses = mutableListOf<Long>()
        for (i in 1 until lrcEntries.size) {
            val pause = lrcEntries[i].getTime() - lrcEntries[i - 1].getTime()
            if (pause > 0) {
                pauses.add(pause)
            }
        }
        
        // Calculate mean pause duration
        val meanPause = if (pauses.isNotEmpty()) {
            pauses.sum() / pauses.size
        } else {
            5000L // Default 5 seconds if no pauses found
        }
        
        // Threshold for long pauses (5 times the mean, minimum 10 seconds)
        val longPauseThreshold = maxOf(meanPause * 5, 10 * DateUtils.SECOND_IN_MILLIS)
        
        // Add intro wait entry if first lyrics starts after 5 seconds
        val firstLyricsTime = lrcEntries.first().getTime()
        if (firstLyricsTime > 5 * DateUtils.SECOND_IN_MILLIS) {
            result.add(WaitEntry(0L, firstLyricsTime, WaitEntry.WaitReason.INTRO))
        }
        
        // Add lyrics and wait entries for long pauses
        for (i in lrcEntries.indices) {
            result.add(lrcEntries[i])
            
            // Check if there's a long pause before the next lyrics
            if (i < lrcEntries.size - 1) {
                val currentTime = lrcEntries[i].getTime()
                val nextTime = lrcEntries[i + 1].getTime()
                val pause = nextTime - currentTime
                
                if (pause >= longPauseThreshold) {
                    result.add(WaitEntry(
                        currentTime + 1000L, // Start wait 1 second after current lyrics
                        nextTime,
                        WaitEntry.WaitReason.LONG_PAUSE
                    ))
                }
            }
        }
        
        result.sort()
        return result
    }
    
    /**
     * Format time as [mm:ss]
     */
    fun formatTime(milli: Long): String {
        val m = (milli / DateUtils.MINUTE_IN_MILLIS).toInt()
        val s = ((milli / DateUtils.SECOND_IN_MILLIS) % 60).toInt()
        val mm = String.format(Locale.getDefault(), "%02d", m)
        val ss = String.format(Locale.getDefault(), "%02d", s)
        return "$mm:$ss"
    }
    
    /**
     * Format countdown time as seconds
     */
    fun formatCountdown(milli: Long): String {
        val totalSeconds = (milli / 1000L).toInt()
        return if (totalSeconds > 0) "$totalSeconds" else "0"
    }
}
