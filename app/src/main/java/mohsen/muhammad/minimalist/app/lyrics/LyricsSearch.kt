package mohsen.muhammad.minimalist.app.lyrics

import org.json.JSONArray
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

/**
 * Looks lyrics up online, at LRCLIB (https://lrclib.net): a free, open database of lyrics that doesn't need an account or a key.
 * The only things that are sent are what the user typed in the search dialog (a title, and an artist).
 */
object LyricsSearch {

	private const val ENDPOINT = "https://lrclib.net/api/search"
	private const val TIMEOUT = 15_000
	private const val MAX_RESPONSE_SIZE = 4 * 1024 * 1024

	/**
	 * @param duration in seconds (0 if unknown)
	 */
	class Result(val title: String, val artist: String, val album: String, val duration: Int, val syncedLyrics: String?, val plainLyrics: String?) {
		val isSynced: Boolean
			get() = syncedLyrics != null

		/** The lyrics as they'd go in a file (the synced ones, if there are any) */
		val lyrics: String
			get() = syncedLyrics ?: plainLyrics ?: ""
	}

	private val TRACK_NUMBER = Regex("""^\d{1,3}\s*[-–.)_]?\s+(?=\S)""")

	/**
	 * What to look a track up by: tracks without a title tag go by their file name, which usually starts with the track number
	 * ("02 Some Song", "02 - Some Song", "02. Some Song")
	 */
	fun cleanTitle(title: String): String {
		val trimmed = title.trim()
		return TRACK_NUMBER.replaceFirst(trimmed, "").ifEmpty { trimmed }
	}

	fun buildUrl(title: String, artist: String): String {
		val query = StringBuilder(ENDPOINT).append("?track_name=").append(URLEncoder.encode(title.trim(), "UTF-8"))
		if (artist.isNotBlank()) query.append("&artist_name=").append(URLEncoder.encode(artist.trim(), "UTF-8"))
		return query.toString()
	}

	/**
	 * Reads the response of the search (a JSON array). Entries without lyrics (instrumentals, etc.) are left out.
	 */
	fun parseResults(json: String): List<Result> {
		val array = JSONArray(json)
		val results = ArrayList<Result>()

		for (i in 0 until array.length()) {
			val item = array.optJSONObject(i) ?: continue

			fun text(key: String): String? = if (item.isNull(key)) null else item.optString(key).takeIf { it.isNotBlank() }

			val synced = text("syncedLyrics")
			val plain = text("plainLyrics")
			if (synced == null && plain == null) continue

			results.add(Result(
				text("trackName") ?: text("name") ?: "",
				text("artistName") ?: "",
				text("albumName") ?: "",
				item.optDouble("duration", 0.0).let { if (it.isNaN()) 0 else Math.round(it).toInt() },
				synced, plain
			))
		}
		return results
	}

	/**
	 * Puts the most promising results first: the ones that are as long as the track (lyrics that are synced to another cut of
	 * the song are of little use), and of those, the synced ones.
	 * @param duration of the track, in seconds (0 if unknown)
	 */
	fun sort(results: List<Result>, duration: Int): List<Result> {
		fun isSameCut(result: Result) = duration > 0 && result.duration > 0 && abs(result.duration - duration) <= 2

		return results.sortedWith(
			compareByDescending<Result> { isSameCut(it) }
				.thenByDescending { it.isSynced }
				.thenBy { if (duration > 0 && it.duration > 0) abs(it.duration - duration) else Int.MAX_VALUE }
		)
	}

	/**
	 * Runs the search (blocking, so not on the main thread)
	 * @throws IOException when the search couldn't be carried out
	 */
	fun search(title: String, artist: String, userAgent: String): List<Result> {
		val connection = URL(buildUrl(title, artist)).openConnection() as HttpURLConnection
		try {
			connection.connectTimeout = TIMEOUT
			connection.readTimeout = TIMEOUT
			connection.setRequestProperty("User-Agent", userAgent)
			connection.setRequestProperty("Accept", "application/json")

			if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")

			val bytes = connection.inputStream.use { it.readBytes() }
			if (bytes.size > MAX_RESPONSE_SIZE) throw IOException("Response too large")

			return parseResults(String(bytes, Charsets.UTF_8))

		} catch (e: IOException) {
			throw e
		} catch (e: Exception) { // malformed response, etc.
			throw IOException(e)
		} finally {
			connection.disconnect()
		}
	}
}
