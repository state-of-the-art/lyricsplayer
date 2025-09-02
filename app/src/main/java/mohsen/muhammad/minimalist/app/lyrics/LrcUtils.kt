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
    fun parseLrc(lrcFile: File?): List<LrcEntry>? {
        if (lrcFile == null || !lrcFile.exists()) {
            return null
        }
        
        val entryList = mutableListOf<LrcEntry>()
        try {
            val br = BufferedReader(
                InputStreamReader(FileInputStream(lrcFile), StandardCharsets.UTF_8)
            )
            var line: String?
            while (br.readLine().also { line = it } != null) {
                val list = parseLine(line!!)
                if (!list.isNullOrEmpty()) {
                    entryList.addAll(list)
                }
            }
            br.close()
        } catch (e: IOException) {
            e.printStackTrace()
        }
        
        entryList.sort()
        return entryList
    }
    
    /**
     * Parse lyrics from text string
     */
    fun parseLrc(lrcText: String?): List<LrcEntry>? {
        if (TextUtils.isEmpty(lrcText)) {
            return null
        }
        
        var text = lrcText!!
        if (text.startsWith("\uFEFF")) {
            text = text.replace("\uFEFF", "")
        }
        
        val entryList = mutableListOf<LrcEntry>()
        val array = text.split("\n")
        for (line in array) {
            val list = parseLine(line)
            if (!list.isNullOrEmpty()) {
                entryList.addAll(list)
            }
        }
        
        entryList.sort()
        return entryList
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
     * Format time as [mm:ss]
     */
    fun formatTime(milli: Long): String {
        val m = (milli / DateUtils.MINUTE_IN_MILLIS).toInt()
        val s = ((milli / DateUtils.SECOND_IN_MILLIS) % 60).toInt()
        val mm = String.format(Locale.getDefault(), "%02d", m)
        val ss = String.format(Locale.getDefault(), "%02d", s)
        return "$mm:$ss"
    }
}
