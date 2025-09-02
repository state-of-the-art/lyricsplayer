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
    private val PATTERN_LINE = Pattern.compile("((\\[\\d\\d:\\d\\d\\.\\d{2,3}\\])+)(.+)")
    private val PATTERN_TIME = Pattern.compile("\\[(\\d\\d):(\\d\\d)\\.(\\d{2,3})\\]")
    
    /**
     * Parse lyrics from file
     */
    fun parseLrc(lrcFile: File?): List<LrcEntryBase>? {
        if (lrcFile == null || !lrcFile.exists()) {
            return null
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
        val lineMatcher = PATTERN_LINE.matcher(trimmedLine)
        if (!lineMatcher.matches()) {
            return null
        }
        
        val times = lineMatcher.group(1) ?: return null
        val text = lineMatcher.group(3) ?: return null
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
            entryList.add(LrcEntry(time, text))
        }
        return entryList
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
