package mohsen.muhammad.minimalist.app.lyrics

import java.io.*

/**
 * Utility for finding lyrics files
 */
object LyricUtil {
    /**
     * Get synchronized lyrics file for a track
     */
    fun getSyncedLyricsFile(trackPath: String, title: String, artist: String): File? {
        // Check if lyrics file exists next to the original music file
        val originalLrcFile = File(getLrcOriginalPath(trackPath))
        if (originalLrcFile.exists()) {
            return originalLrcFile
        }

        return null
    }

    /**
     * Get any lyrics file (LRC or TXT) for a track
     */
    fun getLyricsFile(trackPath: String, title: String, artist: String): File? {
        // First try LRC files (timestamped lyrics)
        getSyncedLyricsFile(trackPath, title, artist)?.let { return it }

        // Then try TXT files next to the original music file
        val originalTxtFile = File(getTxtOriginalPath(trackPath))
        if (originalTxtFile.exists()) {
            return originalTxtFile
        }

        return null
    }

    /**
     * Generate lyrics file path next to original music file
     */
    private fun getLrcOriginalPath(filePath: String): String {
        return filePath.replace(filePath.substring(filePath.lastIndexOf(".") + 1), "lrc")
    }

    /**
     * Generate TXT lyrics file path next to original music file
     */
    private fun getTxtOriginalPath(filePath: String): String {
        return filePath.replace(filePath.substring(filePath.lastIndexOf(".") + 1), "txt")
    }

    /**
     * Check if a file is a text-based lyrics file (TXT or non-timestamped LRC)
     */
    fun isTextLyricsFile(file: File): Boolean {
        return file.extension.lowercase() == "txt" || !hasTimestamps(file)
    }

    /**
     * Check if an LRC file contains timestamps
     */
    private fun hasTimestamps(file: File): Boolean {
        if (!file.exists()) return false

        try {
            file.bufferedReader().use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val trimmedLine = line!!.trim()
                    if (trimmedLine.isNotEmpty() && trimmedLine.contains(Regex("\\[\\d\\d:\\d\\d\\.\\d{2,3}\\]"))) {
                        return true
                    }
                }
            }
        } catch (e: Exception) {
            // If we can't read the file, assume it's not timestamped
            return false
        }
        return false
    }

    /**
     * Data class for save result
     */
    data class SaveResult(val success: Boolean, val fileName: String? = null)

    /**
     * Save text to file
     */
    fun saveTextToFile(text: String, trackPath: String, title: String, artist: String): SaveResult {
        try {
            // Determine the best save location
            val saveFile = LyricUtil.determineSaveLocation(trackPath, title, artist)

            // Create parent directories if they don't exist
            saveFile.parentFile?.mkdirs()

            // Debug to console
            text.lines().forEach() { line ->
                android.util.Log.d("LyricUtil", line)
            }

            // Write lyrics file
            saveFile.bufferedWriter().use { writer ->
                writer.write(text)
            }
            return SaveResult(success = true, fileName = saveFile.name)
        } catch (e: Exception) {
            return SaveResult(success = false)
        }
    }

    /**
     * Save synced lyrics entries to file
     */
    fun saveLyricsToFile(entries: List<LrcEntry>, trackPath: String, title: String, artist: String): SaveResult {
        try {
            // Determine the best save location
            val saveFile = determineSaveLocation(trackPath, title, artist)

            // Create parent directories if they don't exist
            saveFile.parentFile?.mkdirs()

            // Prepare lines and debug to console
            val processEntries = mutableListOf<LrcEntry>()
            processEntries.addAll(entries)
            val metaEntry = LrcEntryMeta("tool", "rLrcPlay")
            var processed = false
            var lastTime = 0L
            processEntries.forEachIndexed() { index, entry ->
                if (entry is LrcEntryMeta) {
                    if (entry.getKey() == "tool") {
                        processEntries[index] = metaEntry
                        processed = true
                        android.util.Log.d("LyricUtil", "[${metaEntry.getKey()}:${metaEntry.getValue()}]")
                    } else {
                        android.util.Log.d("LyricUtil", "[${entry.getKey()}:${entry.getValue()}]")
                    }
                } else if (entry is LrcEntryLine) {
                    var time = entry.getTime()
                    if (time == 0L && index > 0) {
                        // The line was not synced, so increment to +1 sec since the last one
                        time = lastTime + 1000
                    }
                    lastTime = 0+time
                    val text = entry.getText()
                    val formattedTime = formatTime(time)
                    android.util.Log.d("LyricUtil", "[$formattedTime] $text")
                }
            }
            if (!processed) {
                processEntries.add(0, metaEntry)
            }

            // Write LRC format
            saveFile.bufferedWriter().use { writer ->
                processEntries.forEachIndexed() { index, entry ->
                    if (entry is LrcEntryMeta) {
                        writer.write("[${entry.getKey()}:${entry.getValue()}]")
                        writer.newLine()
                    } else if (entry is LrcEntryLine) {
                        var time = entry.getTime()
                        if (time == 0L && index > 0) {
                            // The line was not synced, so increment to +1 sec since the last one
                            time = lastTime + 1000
                        }
                        lastTime = 0+time
                        val text = entry.getText()
                        val formattedTime = formatTime(time)
                        writer.write("[$formattedTime] $text")
                        writer.newLine()
                    }
                }
            }

            android.util.Log.d("LyricUtil", "Saved lyrics to: ${saveFile.absolutePath}")
            return SaveResult(success = true, fileName = saveFile.name)

        } catch (e: Exception) {
            android.util.Log.e("LyricUtil", "Failed to save lyrics", e)
            return SaveResult(success = false)
        }
    }

    /**
     * Determine the best location to save the lyrics file
     * Saves as trackname.lrc next to the original track file
     */
    fun determineSaveLocation(trackPath: String, title: String, artist: String): File {
        val originalFile = File(trackPath)
        val originalDir = originalFile.parentFile

        // Save as trackname.lrc next to the original track file
        val trackNameWithoutExtension = originalFile.nameWithoutExtension
        return File(originalDir, "$trackNameWithoutExtension.lrc")
    }

    /**
     * Format time in milliseconds to LRC format (mm:ss.xx)
     */
    private fun formatTime(timeMs: Long): String {
        val totalSeconds = timeMs / 1000
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        val centiseconds = (timeMs % 1000) / 10

        return String.format("%02d:%02d.%02d", minutes, seconds, centiseconds)
    }
}
