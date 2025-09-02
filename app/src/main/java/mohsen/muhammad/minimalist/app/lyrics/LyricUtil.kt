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
}
