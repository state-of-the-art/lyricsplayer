package mohsen.muhammad.minimalist.app.lyrics

import android.content.Context
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import mohsen.muhammad.minimalist.R
import mohsen.muhammad.minimalist.core.Moirai
import java.io.IOException

/**
 * Looking lyrics up online, as a series of dialogs: what to look for > what was found > what the lyrics are.
 * Nothing is sent anywhere until the user presses "search", and what's sent is what's in the two fields of the first dialog.
 */
class LyricsSearchDialog(private val context: Context) {

	private var dialog: AlertDialog? = null
	private var searchToken = 0 // a search that was cancelled (or followed by another) is of no interest when it's done
	private var isReleased = false

	private var duration = 0
	private var onPicked: ((lyrics: String) -> Unit)? = null

	private val density = context.resources.displayMetrics.density
	private val userAgent: String by lazy {
		val version = try {
			context.packageManager.getPackageInfo(context.packageName, 0).versionName
		} catch (e: Exception) {
			null
		}
		"LyricsPlayer/${version ?: "0"} (Android)"
	}

	/**
	 * @param duration of the track in seconds (the lyrics that fit it are listed first)
	 * @param onPicked called with the content of the lyrics that the user chose
	 */
	fun show(title: String, artist: String, duration: Int, onPicked: (lyrics: String) -> Unit) {
		this.duration = duration
		this.onPicked = onPicked
		showQuery(title, artist)
	}

	fun dismiss() {
		searchToken++
		dialog?.dismiss()
		dialog = null
	}

	fun release() {
		isReleased = true
		onPicked = null
		dismiss()
	}

	private fun replaceDialog(builder: AlertDialog.Builder): AlertDialog {
		dialog?.dismiss()
		return builder.show().also { dialog = it }
	}

	private fun showQuery(title: String, artist: String) {
		val padding = (20 * density).toInt()

		fun field(hint: Int, value: String) = EditText(context).apply {
			setHint(hint)
			setText(value)
			inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
			maxLines = 1
		}
		val titleField = field(R.string.lyrics_search_track, title)
		val artistField = field(R.string.lyrics_search_artist, artist)

		val note = TextView(context).apply {
			setText(R.string.lyrics_search_note)
			textSize = 12f
			setPadding(0, padding / 2, 0, 0)
		}

		val content = LinearLayout(context).apply {
			orientation = LinearLayout.VERTICAL
			setPadding(padding, padding / 2, padding, 0)
			addView(titleField)
			addView(artistField)
			addView(note)
		}

		val queryDialog = replaceDialog(AlertDialog.Builder(context)
			.setTitle(R.string.lyrics_search_title)
			.setView(content)
			.setPositiveButton(R.string.lyrics_search_go, null) // set below, so that it doesn't close the dialog when there's nothing to search for
			.setNegativeButton(R.string.lyrics_search_cancel, null))

		queryDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
			val queryTitle = titleField.text.toString().trim()
			if (queryTitle.isEmpty()) titleField.requestFocus()
			else search(queryTitle, artistField.text.toString().trim())
		}
	}

	private fun search(title: String, artist: String) {
		val token = ++searchToken

		replaceDialog(AlertDialog.Builder(context)
			.setMessage(R.string.lyrics_search_progress)
			.setNegativeButton(R.string.lyrics_search_cancel) { _, _ -> searchToken++ }
			.setOnCancelListener { searchToken++ })

		val agent = userAgent
		Moirai.BG.post {
			val results = try {
				LyricsSearch.sort(LyricsSearch.search(title, artist, agent), duration)
			} catch (e: IOException) {
				null
			}

			Moirai.MAIN.post main@{
				if (token != searchToken || isReleased) return@main

				if (results.isNullOrEmpty()) {
					Toast.makeText(context, if (results == null) R.string.lyrics_search_failed else R.string.lyrics_search_empty, Toast.LENGTH_LONG).show()
					showQuery(title, artist) // another go, with what was typed
				} else {
					showResults(results, title, artist)
				}
			}
		}
	}

	private fun showResults(results: List<LyricsSearch.Result>, title: String, artist: String) {
		val adapter = object : ArrayAdapter<LyricsSearch.Result>(context, android.R.layout.simple_list_item_2, android.R.id.text1, results) {
			override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
				val view = super.getView(position, convertView, parent)
				val result = results[position]

				view.findViewById<TextView>(android.R.id.text1).text = listOf(result.title, result.artist).filter { it.isNotEmpty() }.joinToString(" – ")
				view.findViewById<TextView>(android.R.id.text2).text = describe(result)
				return view
			}
		}

		replaceDialog(AlertDialog.Builder(context)
			.setTitle(context.getString(R.string.lyrics_search_results, results.size))
			.setAdapter(adapter) { _, which -> showPreview(results, which, title, artist) }
			.setNegativeButton(R.string.lyrics_search_back) { _, _ -> showQuery(title, artist) })
	}

	// "synced · 3:35 · Album"
	private fun describe(result: LyricsSearch.Result): String {
		val parts = ArrayList<String>()
		parts.add(context.getString(if (result.isSynced) R.string.lyrics_search_synced else R.string.lyrics_search_plain))
		if (result.duration > 0) parts.add(String.format("%d:%02d", result.duration / 60, result.duration % 60))
		if (result.album.isNotEmpty()) parts.add(result.album)
		return parts.joinToString(" · ")
	}

	// the lyrics, to make sure that they're the right ones before they replace what's in the editor
	private fun showPreview(results: List<LyricsSearch.Result>, index: Int, title: String, artist: String) {
		val result = results[index]

		replaceDialog(AlertDialog.Builder(context)
			.setTitle(describe(result))
			.setMessage(result.lyrics)
			.setPositiveButton(R.string.lyrics_search_use) { _, _ -> onPicked?.invoke(result.lyrics.trimEnd() + "\n") }
			.setNegativeButton(R.string.lyrics_search_back) { _, _ -> showResults(results, title, artist) })
	}
}
