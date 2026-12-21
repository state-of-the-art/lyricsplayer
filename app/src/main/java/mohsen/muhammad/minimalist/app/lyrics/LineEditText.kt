package mohsen.muhammad.minimalist.app.lyrics

import android.content.Context
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import androidx.appcompat.widget.AppCompatEditText

/**
 * The text of a line in the lyrics line editor.
 * It's an EditText that tells when the cursor moves, and when backspace is pressed at the very beginning of it (that's how lines are joined,
 * and there's no other way to find out about it: there's nothing to delete, so the text doesn't change).
 */
class LineEditText @JvmOverloads constructor(context: Context, attributes: AttributeSet? = null, defStyleAttr: Int = android.R.attr.editTextStyle)
	: AppCompatEditText(context, attributes, defStyleAttr) {

	/** Backspace at the beginning of the text. Returns whether it was handled. */
	var onBackspaceAtStart: (() -> Boolean)? = null

	var onCursorMoved: (() -> Unit)? = null

	private val isCursorAtStart: Boolean
		get() = selectionStart == 0 && selectionEnd == 0

	override fun onSelectionChanged(selStart: Int, selEnd: Int) {
		super.onSelectionChanged(selStart, selEnd)
		onCursorMoved?.invoke() // null while the view is being constructed (which is when this is first called)
	}

	// hardware keyboards
	override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
		if (keyCode == KeyEvent.KEYCODE_DEL && isCursorAtStart && onBackspaceAtStart?.invoke() == true) return true
		return super.onKeyDown(keyCode, event)
	}

	// on-screen keyboards: some send the key, others ask for the character before the cursor to be deleted
	override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
		val connection = super.onCreateInputConnection(outAttrs) ?: return null

		// enter is a new line (multi-line text fields get that by default, except that some keyboards go by the action instead)
		outAttrs.imeOptions = outAttrs.imeOptions or EditorInfo.IME_FLAG_NO_ENTER_ACTION

		return object : InputConnectionWrapper(connection, true) {
			override fun sendKeyEvent(event: KeyEvent): Boolean {
				if (event.keyCode == KeyEvent.KEYCODE_DEL && isCursorAtStart) {
					if (event.action == KeyEvent.ACTION_UP) return true
					if (onBackspaceAtStart?.invoke() == true) return true
				}
				return super.sendKeyEvent(event)
			}

			override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
				if (beforeLength > 0 && afterLength == 0 && isCursorAtStart && onBackspaceAtStart?.invoke() == true) return true
				return super.deleteSurroundingText(beforeLength, afterLength)
			}
		}
	}
}
