package mohsen.muhammad.minimalist.app.lyrics

import android.os.Environment
import java.io.*

/**
 * Utility for finding lyrics files
 * Read-only implementation for minimalist lyrics viewer
 */
object LyricUtil {
    private val lrcRootPath = "${Environment.getExternalStorageDirectory()}/MinimalistMusic/lyrics/"
    
    /**
     * Get synchronized lyrics file for a track
     */
    fun getSyncedLyricsFile(trackPath: String, title: String, artist: String): File? {
        // Check if lyrics file exists next to the original music file
        val originalLrcFile = File(getLrcOriginalPath(trackPath))
        if (originalLrcFile.exists()) {
            return originalLrcFile
        }
        
        // Check if lyrics file exists in app directory
        val appLrcFile = File(getLrcPath(title, artist))
        if (appLrcFile.exists()) {
            return appLrcFile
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
        
        // Finally try TXT files in app directory
        val appTxtFile = File(getTxtPath(title, artist))
        if (appTxtFile.exists()) {
            return appTxtFile
        }
        
        return null
    }
    
    /**
     * Generate lyrics file path in app directory
     */
    private fun getLrcPath(title: String, artist: String): String {
        return "$lrcRootPath$title - $artist.lrc"
    }
    
    /**
     * Generate lyrics file path next to original music file
     */
    private fun getLrcOriginalPath(filePath: String): String {
        return filePath.replace(filePath.substring(filePath.lastIndexOf(".") + 1), "lrc")
    }
    
    /**
     * Generate TXT lyrics file path in app directory
     */
    private fun getTxtPath(title: String, artist: String): String {
        return "$lrcRootPath$title - $artist.txt"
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
}
