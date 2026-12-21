package mohsen.muhammad.minimalist.app.lyrics

import android.util.Log
import java.io.File

/**
 * Utility for finding, and saving lyrics files.
 * The lyrics live next to the track: "Some Track.mp3" has its lyrics in "Some Track.lrc" (or "Some Track.txt" for plain text)
 */
object LyricUtil {

    /**
     * Get any lyrics file (LRC or TXT) for a track
     */
    fun getLyricsFile(trackPath: String): File? {
        // First try LRC files (timestamped lyrics), then TXT files
        return getLrcFile(trackPath).takeIf { it.isFile } ?: getSiblingFile(trackPath, "txt").takeIf { it.isFile }
    }

    /**
     * The LRC file of a track (which is where lyrics are saved), whether it exists or not
     */
    fun getLrcFile(trackPath: String): File = getSiblingFile(trackPath, "lrc")

    private fun getSiblingFile(trackPath: String, extension: String): File {
        val track = File(trackPath)
        return File(track.parentFile, "${track.nameWithoutExtension}.$extension")
    }

    /**
     * Data class for save result
     */
    data class SaveResult(val success: Boolean, val fileName: String? = null)

    /**
     * Saves the lyrics of a track to its LRC file
     */
    fun saveLyrics(content: String, trackPath: String): SaveResult {
        val saveFile = getLrcFile(trackPath)

        return try {
            // written to a temp file first so that a failure halfway through doesn't leave us with half the lyrics
            val tempFile = File(saveFile.parentFile, "${saveFile.name}.tmp")
            tempFile.writeText(content)

            if (!tempFile.renameTo(saveFile)) {
                saveFile.writeText(content)
                tempFile.delete()
            }

            SaveResult(success = true, fileName = saveFile.name)

        } catch (e: Exception) {
            Log.e("LyricUtil", "Failed to save lyrics to ${saveFile.absolutePath}", e)
            SaveResult(success = false)
        }
    }
}
