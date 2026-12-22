package mohsen.muhammad.minimalist.app.player

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Process
import android.support.v4.media.MediaBrowserCompat.MediaItem
import android.support.v4.media.MediaDescriptionCompat
import mohsen.muhammad.minimalist.data.LibraryNavigator
import mohsen.muhammad.minimalist.data.State
import mohsen.muhammad.minimalist.data.files.ExplorerFile
import mohsen.muhammad.minimalist.data.files.FileCache
import java.io.File

/**
 * The music library, as it's seen by the things that control the player from the outside (a car, a headset, a watch, the system's media controls):
 * the directories, and the tracks of the music directory, the way the explorer shows them. It's the service that they ask (see PlaybackManager).
 *
 * The ID of an item is its path.
 */
object MediaLibrary {

	const val ROOT = "root" // the music directory
	const val RECENT_ROOT = "recent" // only has the track that playback would pick up from (the system offers to do just that, e.g. after a restart)

	private const val ICON_SIZE = 320

	private val navigator = LibraryNavigator { FileCache.getExplorerFilesByDirectory(it) }

	private val root: File
		get() = File(State.musicDirectory)

	/**
	 * Whether the app gets to connect to the service: to look around the library, and to control the player.
	 * What's in the library, and what's playing aren't things to hand out to whoever asks for them (an app needs the storage permission,
	 * or the access to the notifications to see those otherwise), so it's only the apps that are part of the system: Bluetooth, the system's UI, the assistant, etc.
	 */
	fun isTrusted(context: Context, packageName: String, uid: Int): Boolean {
		if (uid == Process.myUid() || uid == Process.SYSTEM_UID) return true

		return try {
			val info = context.packageManager.getApplicationInfo(packageName, 0)
			info.uid == uid && info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

		} catch (e: PackageManager.NameNotFoundException) {
			false
		}
	}

	/** What's in a directory (it's listed, so not on the main thread) */
	fun children(parentId: String): MutableList<MediaItem> {
		val directory = if (parentId == ROOT) root else File(parentId).normalize()
		if (!LibraryNavigator.isInside(directory, root)) return ArrayList() // (the IDs come from the outside)

		return FileCache.getExplorerFilesByDirectory(directory).mapTo(ArrayList()) { file ->
			val description = MediaDescriptionCompat.Builder()
				.setMediaId(file.absolutePath)
				.setTitle(if (file.isDirectory) file.name else file.nameWithoutExtension)
				.build()

			MediaItem(description, if (file.isDirectory) MediaItem.FLAG_BROWSABLE else MediaItem.FLAG_PLAYABLE)
		}
	}

	/** The track that playback would pick up from */
	fun recent(): MutableList<MediaItem> {
		if (!State.Track.exists) return ArrayList()

		val description = MediaDescriptionCompat.Builder()
			.setMediaId(State.Track.path)
			.setTitle(State.Track.title)
			.setSubtitle(State.Track.artist.ifEmpty { State.Track.album })
			.setIconBitmap(icon(State.Track.albumArt))
			.build()

		return arrayListOf(MediaItem(description, MediaItem.FLAG_PLAYABLE))
	}

	// (the album art is as big as the screen, which is too much to send to another app)
	private fun icon(art: Bitmap?): Bitmap? {
		if (art == null) return null

		val scale = ICON_SIZE.toFloat() / maxOf(art.width, art.height)
		if (scale >= 1) return art

		return try {
			Bitmap.createScaledBitmap(art, (art.width * scale).toInt().coerceAtLeast(1), (art.height * scale).toInt().coerceAtLeast(1), true)

		} catch (e: Throwable) { // including OutOfMemoryError
			null
		}
	}

	/** The track to play for an ID: the track itself, or the first track of the directory */
	fun trackOf(mediaId: String?): String? {
		if (mediaId.isNullOrEmpty()) return null

		val file = File(mediaId).normalize()
		return when {
			ExplorerFile.isTrack(file) -> file.absolutePath
			file.absolutePath == State.Track.path && State.Track.exists -> State.Track.path // (something that isn't told to be a track by its name, opened from another app)
			file.isDirectory && LibraryNavigator.isInside(file, root) -> navigator.firstTrack(file)?.absolutePath
			else -> null
		}
	}

	/** The first track of the library (for when there's nothing else to go by) */
	fun firstTrack(): String? = navigator.firstTrack(root)?.absolutePath

	/** The track that goes by the name, if any (it goes through the library, so not on the main thread) */
	fun find(query: String): String? = navigator.find(root, query)?.absolutePath
}
