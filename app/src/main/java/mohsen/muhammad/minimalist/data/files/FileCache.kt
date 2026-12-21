package mohsen.muhammad.minimalist.data.files

import java.io.File

/**
 * Created by muhammad.mohsen on 11/3/2018
 * The file explorer cache
 */
object FileCache {

	// cache
	private val fileCache = HashMap<String, ArrayList<ExplorerFile>>()
	private val lastModifiedCache = HashMap<String, Long>()

	// cache API
	@Synchronized
	fun getExplorerFilesByDirectory(f: File): ArrayList<ExplorerFile> {
		val path = f.absolutePath
		var files = fileCache[path]
		val lastModified = f.lastModified()

		// if not cached, or directory was modified more recently than the cache
		if (files == null || lastModified > (lastModifiedCache[path] ?: 0L)) {
			files = ExplorerFile.listExplorerFiles(path)
			fileCache[path] = files

			lastModifiedCache[path] = lastModified
		}

		return files
	}

	fun getMediaPathsByPath(path: String): List<String> {
		val parentDir = File(path).parentFile ?: return emptyList()
		return getExplorerFilesByDirectory(parentDir).filter { file -> !file.isDirectory }.map { file -> file.absolutePath }
	}
}
