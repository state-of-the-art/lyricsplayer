package mohsen.muhammad.minimalist.data.files

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import androidx.annotation.RequiresApi
import mohsen.muhammad.minimalist.core.ext.EMPTY
import mohsen.muhammad.minimalist.data.Const
import mohsen.muhammad.minimalist.data.State
import java.io.File


/**
 * Created by muhammad.mohsen on 4/15/2017.
 */

/**
 * A directory or a media file, as listed in the explorer
 */
class ExplorerFile(pathname: String, knownDirectory: Boolean? = null) : File(pathname) {

	// whether this is a directory is asked for a LOT (binding list items, building playlists), and every ask hits the file system
	// so it's only determined once
	private val directory: Boolean by lazy { knownDirectory ?: super.isDirectory() }

	override fun isDirectory(): Boolean = directory

	companion object {

		val ROOT: String by lazy { Environment.getExternalStorageDirectory().path } // root directory (actually the internal storage directory!)

		// these consts help work around the nuisances of Android storage APIs
		const val ACTUAL_ROOT = "/storage"
		private const val EMULATED = "/storage/emulated"
		private const val EMULATED_ZERO = "/storage/emulated/0"

		val MEDIA_EXTENSIONS = setOf("mp3", "wav", "m4b", "m4a", "flac", "midi", "ogg", "opus") // supported media extensions

		fun isAtRoot(path: String?): Boolean {
			return (path?.filter { it == '/' }?.length ?: 1) <= 1
		}

		fun isTrack(f: File): Boolean {
			return isMedia(f.name) && f.exists()
		}

		private fun isMedia(name: String): Boolean {
			return MEDIA_EXTENSIONS.contains(name.substringAfterLast('.', String.EMPTY).lowercase())
		}

		// lists the directories (first), and the media files of the given directory
		fun listExplorerFiles(path: String): ArrayList<ExplorerFile> {
			var files = File(path).listFiles()

			// just to make sure that we aren't trapped at the basement
			if (path == EMULATED && files == null) files = arrayOf(File(EMULATED_ZERO))
			else if (path == ACTUAL_ROOT && files == null) {
				files = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) listVolumes()
				else arrayOf(File(EMULATED))
			}

			if (files == null) return ArrayList()

			val directories = ArrayList<ExplorerFile>()
			val tracks = ArrayList<ExplorerFile>()
			for (f in files) {
				if (f.isDirectory) directories.add(ExplorerFile(f.absolutePath, true))
				else if (isMedia(f.name)) tracks.add(ExplorerFile(f.absolutePath, false))
			}

			val byName = Comparator<ExplorerFile> { o1, o2 -> o1.name.compareTo(o2.name, true) }
			directories.sortWith(byName)
			tracks.sortWith(byName)

			directories.addAll(tracks) // directories are always first
			return directories
		}

		// After the scoped storage changes, we can't access the SD card from "/storage".listFiles() anymore :)
		// this little guy returns them nonetheless
		@RequiresApi(Build.VERSION_CODES.R)
		private fun listVolumes(): Array<File> {
			val context = State.applicationContext

			val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
			return ArrayList(storageManager.storageVolumes.mapNotNull {
				if (it.directory?.absolutePath == EMULATED_ZERO) File(EMULATED) // leaving this as is, causes a minor navigation problem...we end up with the breadcrumbs looking like storage/0/0 when navigating
				else it.directory

			}).toTypedArray()
		}
	}
}

/**
 * Holds a track's chapter info
 */
class Chapter(val index: Int, val startTime: Long) {
	companion object {
		fun serialize(chapters: ArrayList<Chapter>): String {
			return chapters.joinToString(separator = "&&", transform = {
				it.index.toString() + "," + it.startTime.toString()
			})
		}

		fun deserialize(s: String?): ArrayList<Chapter> {
			if (s.isNullOrBlank()) return ArrayList()
			val chapters = s.split("&&").map {
				val props = it.split(",")
				Chapter(props.first().toInt(), props.last().toLong())
			}

			return ArrayList(chapters)
		}
	}
}
// the ArrayList is guaranteed to be sorted
// null means that there's no such chapter (we're at the last/first one)
fun ArrayList<Chapter>.getNextChapter(currentSeek: Long): Chapter? {
	return this.firstOrNull {
		it.startTime > currentSeek
	}
}
fun ArrayList<Chapter>.getPrevChapter(currentSeek: Long): Chapter? {
	return this.lastOrNull {
		it.startTime < currentSeek - Const.PREV_THRESHOLD // less than 5 seconds since the chapter began
	}
}
