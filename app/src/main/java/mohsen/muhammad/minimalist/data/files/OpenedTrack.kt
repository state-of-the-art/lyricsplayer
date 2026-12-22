package mohsen.muhammad.minimalist.data.files

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import android.webkit.MimeTypeMap
import java.io.File

/**
 * The file behind what another app asked to be played ("open with" in a file manager, a download, an attachment in a messenger...)
 *
 * The player works with files (what plays next is what's next to the file, and that's where the lyrics are as well), so it's the file itself
 * that's looked for. When there's none to be found (or it can't be read), the content is copied over, and it's the copy that's played.
 */
object OpenedTrack {

	private const val TAG = "OpenedTrack"

	private const val COPIES_DIRECTORY = "opened" // in the cache
	private const val DEFAULT_NAME = "track"
	private const val MAX_NAME_LENGTH = 100

	// the system's own document providers (what the system's file picker, and "Files" hand out)
	private const val AUTHORITY_STORAGE = "com.android.externalstorage.documents"
	private const val AUTHORITY_DOWNLOADS = "com.android.providers.downloads.documents"
	private const val AUTHORITY_MEDIA = "com.android.providers.media.documents"

	/**
	 * It reads the content (and may copy all of it), so it's not something for the main thread
	 * @return the path of the file to play, null when there's nothing behind the uri that could be played
	 */
	fun resolve(context: Context, uri: Uri): String? {
		val file = try {
			findFile(context, uri)

		} catch (e: Exception) { // whatever a provider may come up with
			Log.d(TAG, "findFile: $e")
			null
		}

		return file ?: copy(context, uri)
	}

	/** whether the path is of a copy that was made here (as opposed to a file that's somewhere the explorer goes) */
	fun isCopy(context: Context, path: String): Boolean {
		return File(path).parentFile?.absolutePath == copiesDirectory(context).absolutePath
	}

	private fun copiesDirectory(context: Context) = File(context.cacheDir, COPIES_DIRECTORY)

	// region the file itself

	private fun findFile(context: Context, uri: Uri): String? {
		if (uri.scheme == ContentResolver.SCHEME_FILE) return uri.path?.takeIf { isReadable(it) }
		if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null

		// where the provider says it is (the system's providers, and the ones that are open about where their files are)
		val known = documentPath(context, uri) ?: dataColumn(context, uri)
		if (known != null && isReadable(known)) return known

		// file managers tend to have the path in the uri, in one form or another
		// that's a guess, and it's only taken when the file is as big as the content is said to be
		val size = queryLong(context, uri, OpenableColumns.SIZE) ?: return null
		return pathsIn(uri).firstOrNull { isReadable(it) && File(it).length() == size }
	}

	private fun isReadable(path: String): Boolean {
		val file = File(path)
		return file.isFile && file.canRead()
	}

	// the IDs of the system's document providers say where the document is (e.g. "primary:Music/Album/01.mp3")
	private fun documentPath(context: Context, uri: Uri): String? {
		if (!DocumentsContract.isDocumentUri(context, uri)) return null

		val id = DocumentsContract.getDocumentId(uri)
		val type = id.substringBefore(':', "")
		val rest = id.substringAfter(':', "")
		if (type.isEmpty() || rest.isEmpty()) return null

		return when (uri.authority) {
			AUTHORITY_STORAGE -> when (type.lowercase()) {
				"primary" -> "${Environment.getExternalStorageDirectory().path}/$rest"
				"home" -> "${Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS).path}/$rest"
				else -> "${ExplorerFile.ACTUAL_ROOT}/$type/$rest" // an SD card (the type is the ID of the volume)
			}
			AUTHORITY_DOWNLOADS -> when (type) {
				"raw" -> rest
				"msf" -> mediaStorePath(context, rest)
				else -> null
			}
			AUTHORITY_MEDIA -> mediaStorePath(context, rest) // "audio:<the ID in the media store>"
			else -> null
		}
	}

	private fun mediaStorePath(context: Context, id: String): String? {
		return dataColumn(context, MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), "${MediaStore.MediaColumns._ID} = ?", arrayOf(id))
	}

	// the path of the file, from the providers that have it (the media store does)
	private fun dataColumn(context: Context, uri: Uri, selection: String? = null, arguments: Array<String>? = null): String? {
		return try {
			context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), selection, arguments, null)?.use { cursor ->
				val column = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
				if (column != -1 && cursor.moveToFirst()) cursor.getString(column) else null
			}

		} catch (e: Exception) { // no such column, no permission, etc.
			null
		}
	}

	// e.g. content://a.file.manager/external_files/Music/01.mp3, content://another.one/root/storage/emulated/0/Music/01.mp3
	// the path may be all there, or it may be what follows the root of the storage
	private fun pathsIn(uri: Uri): List<String> {
		val segments = uri.pathSegments
		val storage = Environment.getExternalStorageDirectory().path

		val paths = ArrayList<String>()
		for (i in segments.indices) {
			val tail = segments.subList(i, segments.size).joinToString("/")
			paths.add("/$tail")
			paths.add("$storage/$tail")
		}

		// (it's the shared storage that the guesses are about, nothing else)
		return paths.mapNotNull { path ->
			try {
				File(path).canonicalPath.takeIf { it.startsWith("${ExplorerFile.ACTUAL_ROOT}/") }

			} catch (e: Exception) {
				null
			}
		}
	}

	// endregion

	// region a copy of the content

	private fun copy(context: Context, uri: Uri): String? {
		if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null

		val directory = copiesDirectory(context)
		var temp: File? = null

		return try {
			directory.mkdirs()
			val file = File(directory, fileName(context, uri))

			// (a copy that's playing right now may be in the way: it's replaced, as opposed to written over)
			temp = File.createTempFile("opening", null, directory)
			val input = context.contentResolver.openInputStream(uri) ?: throw IllegalStateException("nothing to read")
			input.use { temp.outputStream().use { output -> it.copyTo(output) } }
			if (!temp.renameTo(file)) throw IllegalStateException("can't rename the copy")

			// only the last one is kept
			directory.listFiles()?.forEach { if (it != file) it.deleteRecursively() }

			file.absolutePath

		} catch (e: Exception) { // no permission, nothing there anymore, no space left, etc.
			Log.e(TAG, "copy", e)
			temp?.delete()
			null
		}
	}

	// the name is what the track goes by (it's its title), and the extension is what tells that it's a track
	private fun fileName(context: Context, uri: Uri): String {
		var name = (queryString(context, uri, OpenableColumns.DISPLAY_NAME) ?: uri.lastPathSegment ?: "")
			.substringAfterLast('/')
			.trim()
			.takeLast(MAX_NAME_LENGTH)

		if (name.isEmpty() || name == "." || name == "..") name = DEFAULT_NAME

		val extension = name.substringAfterLast('.', "").lowercase()
		if (!ExplorerFile.MEDIA_EXTENSIONS.contains(extension)) {
			val type = try { context.contentResolver.getType(uri) } catch (e: Exception) { null }
			val typeExtension = MimeTypeMap.getSingleton().getExtensionFromMimeType(type)
			if (typeExtension != null && ExplorerFile.MEDIA_EXTENSIONS.contains(typeExtension)) name = "$name.$typeExtension"
		}

		return name
	}

	// endregion

	private fun queryString(context: Context, uri: Uri, column: String): String? {
		return try {
			context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
				val index = cursor.getColumnIndex(column)
				if (index != -1 && cursor.moveToFirst() && !cursor.isNull(index)) cursor.getString(index) else null
			}

		} catch (e: Exception) {
			null
		}
	}

	private fun queryLong(context: Context, uri: Uri, column: String): Long? {
		return try {
			context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
				val index = cursor.getColumnIndex(column)
				if (index != -1 && cursor.moveToFirst() && !cursor.isNull(index)) cursor.getLong(index) else null
			}

		} catch (e: Exception) {
			null
		}
	}
}
