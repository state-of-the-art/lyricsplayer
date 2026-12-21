package mohsen.muhammad.minimalist.app.lyrics

import android.content.Context
import android.graphics.Rect
import android.view.View
import android.view.ViewTreeObserver
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.updatePadding
import androidx.viewpager2.widget.ViewPager2
import mohsen.muhammad.minimalist.R
import mohsen.muhammad.minimalist.app.player.PlaybackManager
import mohsen.muhammad.minimalist.app.player.PlayerControlsManager
import mohsen.muhammad.minimalist.core.Moirai
import mohsen.muhammad.minimalist.core.OnTextChangeListener
import mohsen.muhammad.minimalist.core.evt.EventBus
import mohsen.muhammad.minimalist.data.EventSource
import mohsen.muhammad.minimalist.data.EventType
import mohsen.muhammad.minimalist.data.State
import mohsen.muhammad.minimalist.data.SystemEvent
import mohsen.muhammad.minimalist.databinding.MainFragmentBinding
import mohsen.muhammad.minimalist.databinding.PageLyricsBinding
import java.io.File

/**
 * Manages the lyrics page: loading the lyrics of the current track, keeping them in step with the playback, and the modes that they can be in.
 *
 * The page is always in one of three modes:
 * - VIEW: the lyrics are displayed, and they follow the playback
 * - SYNC: the lines are listed with their timestamps, and tapping a line stamps it with the current playback position
 * - EDIT: the lyrics are edited, either line by line the way they're displayed (the default), or as the text of the lyrics file
 *
 * The mode button cycles through them (VIEW > SYNC > EDIT > VIEW), "cancel" goes back to VIEW, and so does "save" (after saving).
 * Nothing that was changed is thrown away without asking first.
 */
class LyricsManager(
    private val mainBinding: MainFragmentBinding,
    private val page: PageLyricsBinding,
    private val controls: PlayerControlsManager,
    private val storagePermissionManager: StoragePermissionManager
) : EventBus.Subscriber {

    enum class Mode {
        VIEW,
        SYNC,
        EDIT
    }

    private val context = mainBinding.root.context
    private val pager = mainBinding.viewPagerExplorerLyrics
    private val lrcView = page.lyricsView
    private val editor = page.editModeTextEditor
    private val inputMethodManager = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager?

    private var mode = Mode.VIEW

    // what's loaded
    private var trackPath = ""
    private var lyrics: LrcUtils.ParsedLyrics? = null
    private var lyricsText = "" // the content of the lyrics file, as is
    private var isLoading = false
    private var loadToken = 0

    // EDIT mode has two editors: the line editor (the lyrics as they're displayed, with the text, and the times editable in place),
    // and the text editor (the lyrics file, as is)
    private val lineEditor = LyricsLineEditor(page)
    private var isLineEditing = true
    private var lineEditorText = "" // what the line editor was given to start with (it's not necessarily what's in the lyrics file)

    private val searchDialog = LyricsSearchDialog(context)
    private var isSaving = false

    private var autoSwitchPath: String? = null // the track that the user asked for (the lyrics page is shown when its lyrics are in)
    private var isStarted = false
    private var isReleased = false
    private var isKeyboardVisible = false
    private val pagerBottomPadding = pager.paddingBottom
    private var discardDialog: AlertDialog? = null

    private val isOnLyricsPage: Boolean
        get() = pager.currentItem == ExplorerLyricsAdapter.LYRICS_PAGE

    private val hasUnsavedChanges: Boolean
        get() = when (mode) {
            Mode.VIEW -> false
            Mode.SYNC -> lrcView.hasUnsavedChanges()
            Mode.EDIT -> editedText != lyricsText
        }

    // what the editor that's in use amounts to
    // (the line editor writes the file its own way, so what it was given only counts as changed when something was actually edited)
    private val editedText: String
        get() = when {
            !isLineEditing -> editor.text.toString()
            lineEditor.isModified -> lineEditor.serialize()
            else -> lineEditorText
        }

    // region ticker

    // there's only ever one of these running, and only while there's something to animate:
    // i.e. the lyrics are on the screen, and the track is playing
    private var isTicking = false
    private val ticker = object : Runnable {
        override fun run() {
            if (!isTicking) return

            // most of the time, 10 times a second is plenty...words that are highlighted as they're sung need every frame, though
            val needsEveryFrame = updateTime()
            if (needsEveryFrame) lrcView.postOnAnimation(this)
            else Moirai.MAIN.postDelayed(this, TICK_PERIOD)
        }
    }

    private fun stopTicker() {
        isTicking = false
        Moirai.MAIN.removeCallbacks(ticker)
        lrcView.removeCallbacks(ticker)
    }

    // tells whatever is displaying the lyrics where the playback is
    private fun updateTime(): Boolean {
        val position = PlaybackManager.getCurrentPosition().toLong()

        if (mode != Mode.EDIT) return lrcView.updateTime(position)
        if (isLineEditing) lineEditor.updateTime(position)
        return false
    }

    private fun updateTicker() {
        val hasSomethingToFollow = when (mode) {
            Mode.VIEW, Mode.SYNC -> lrcView.hasLrc()
            Mode.EDIT -> isLineEditing
        }
        val shouldTick = isStarted && !isReleased && !isLoading && isOnLyricsPage && hasSomethingToFollow && State.isPlaying
        if (shouldTick == isTicking) return

        stopTicker()
        if (shouldTick) {
            isTicking = true
            Moirai.MAIN.post(ticker)
        }
    }

    // endregion

    private val pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            if (position == ExplorerLyricsAdapter.LYRICS_PAGE) syncPosition()
            updateTicker()
            updateControls()
        }
    }

    // the keyboard takes up half the screen, and the player controls take up half of what's left...so they step aside while it's up
    private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener {
        val root = mainBinding.root
        val visibleFrame = Rect()
        root.getWindowVisibleDisplayFrame(visibleFrame)

        val isVisible = root.rootView.height - visibleFrame.bottom > KEYBOARD_MIN_HEIGHT_DP * root.resources.displayMetrics.density
        if (isVisible == isKeyboardVisible) return@OnGlobalLayoutListener

        isKeyboardVisible = isVisible
        controls.setCompact(isVisible)
        pager.updatePadding(bottom = if (isVisible) 0 else pagerBottomPadding)
        updateModeViews() // the banner steps aside as well
    }

    fun initialize() {
        EventBus.subscribe(this)

        lrcView.setLyricsSettings(LyricsSettings(context.applicationContext))
        lrcView.positionProvider = { PlaybackManager.getCurrentPosition().toLong() }
        lrcView.onSeekRequested = { time -> EventBus.send(SystemEvent(EventSource.LYRICS, EventType.SEEK_UPDATE, time.toString())) }
        lrcView.onSyncChanged = {
            updateSyncToolbar()
            updateControls()
        }

        lineEditor.positionProvider = { PlaybackManager.getCurrentPosition().toLong() }
        lineEditor.onChanged = { updateControls() }
        lineEditor.onPlayRequested = { time -> playFrom(time) }

        // sync tools
        page.shiftBack.setOnClickListener { shiftAll(-SHIFT_STEP) }
        page.shiftBack.setOnLongClickListener { shiftAll(-SHIFT_STEP_LONG); true }
        page.shiftForward.setOnClickListener { shiftAll(SHIFT_STEP) }
        page.shiftForward.setOnLongClickListener { shiftAll(SHIFT_STEP_LONG); true }
        page.rippleToggle.setOnClickListener {
            lrcView.rippleEnabled = !lrcView.rippleEnabled
            Toast.makeText(context, if (lrcView.rippleEnabled) R.string.lyrics_ripple_on else R.string.lyrics_ripple_off, Toast.LENGTH_SHORT).show()
            updateModeViews()
        }
        page.wordsToggle.setOnClickListener {
            lrcView.wordSyncEnabled = !lrcView.wordSyncEnabled
            updateModeViews()
        }

        // edit tools
        page.editorToggle.setOnClickListener { toggleEditor() }
        page.searchLyrics.setOnClickListener { searchLyrics() }
        page.searchLyricsEmpty.setOnClickListener { searchLyrics() }

        editor.addTextChangedListener(object : OnTextChangeListener {
            override fun afterTextChanged(s: android.text.Editable?) {
                if (mode == Mode.EDIT) updateControls()
            }
        })

        controls.onLyricsModeClick = { onModeClick() }
        controls.onLyricsCancelClick = { confirmDiscard { setMode(Mode.VIEW) } }
        controls.onLyricsSaveClick = { save() }
        controls.trackChangeGuard = { proceed ->
            if (hasUnsavedChanges) confirmDiscard { setMode(Mode.VIEW); proceed() } else proceed()
        }

        pager.registerOnPageChangeCallback(pageChangeCallback)
        mainBinding.root.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)

        State.isEditingLyrics = false
        updateModeViews()
        updateControls()

        if (State.Track.path.isNotEmpty()) loadLyrics(State.Track.path)
    }

    fun release() {
        isReleased = true
        EventBus.unsubscribe(this)

        stopTicker()

        pager.unregisterOnPageChangeCallback(pageChangeCallback)
        mainBinding.root.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
        discardDialog?.dismiss()
        searchDialog.release()

        controls.onLyricsModeClick = null
        controls.onLyricsCancelClick = null
        controls.onLyricsSaveClick = null
        controls.trackChangeGuard = null

        State.isEditingLyrics = false
    }

    // the fragment's onStart/onStop...nothing is animated while the app is in the background
    fun onStart() {
        isStarted = true
        syncPosition()
        updateTicker()
    }
    fun onStop() {
        isStarted = false
        updateTicker()
    }

    /**
     * Handles the back button
     * @return whether it did anything about it
     */
    fun handleBack(): Boolean {
        return when {
            mode != Mode.VIEW -> {
                confirmDiscard { setMode(Mode.VIEW) }
                true
            }
            isOnLyricsPage -> {
                pager.setCurrentItem(ExplorerLyricsAdapter.EXPLORER_PAGE, true)
                true
            }
            else -> false
        }
    }

    override fun receive(data: EventBus.EventData) {
        if (data !is SystemEvent || data.source == EventSource.LYRICS) return

        when (data.type) {
            // the user picked something to play, so they get to see its lyrics (as opposed to tracks that just follow one another)
            EventType.PLAY_ITEM -> if (data.source == EventSource.EXPLORER) requestLyricsPage(data.extras)
            EventType.PLAY_SELECTED -> requestLyricsPage(State.playlist.getTrackByIndex(0))

            EventType.TRACK_CHANGE, EventType.METADATA_UPDATE -> {
                onTrackChange()
                lrcView.setTrackDuration(State.Track.duration)
            }

            EventType.PLAY, EventType.PAUSE -> {
                updateTicker()
                if (mode == Mode.SYNC) updateModeViews() // the hint depends on it
            }
            EventType.SEEK_UPDATE -> if (!isTicking) syncPosition()

            EventType.LYRICS_SETTINGS -> lrcView.setLyricsSettings(LyricsSettings(context.applicationContext))

            // going somewhere in the explorer brings the explorer up (unless it's just the explorer following the playback)
            EventType.DIR_CHANGE -> if (data.source != EventSource.SERVICE) showExplorerPage()
            EventType.SEARCH_MODE -> showExplorerPage()
        }
    }

    private fun showExplorerPage() {
        if (mode == Mode.VIEW && isOnLyricsPage) pager.setCurrentItem(ExplorerLyricsAdapter.EXPLORER_PAGE, true)
    }

    private fun requestLyricsPage(path: String?) {
        if (path == null || mode != Mode.VIEW) return

        // already have them (the same track was started again)
        if (path == trackPath && !isLoading) {
            if (lyrics != null) pager.setCurrentItem(ExplorerLyricsAdapter.LYRICS_PAGE, true)
            return
        }
        autoSwitchPath = path
    }

    // region loading

    private fun onTrackChange() {
        val path = State.Track.path
        if (path == trackPath) return

        // whatever was being done belongs to the previous track
        if (mode != Mode.VIEW) {
            if (hasUnsavedChanges) Toast.makeText(context, R.string.lyrics_changes_dropped, Toast.LENGTH_LONG).show()
            discardDialog?.dismiss()
            searchDialog.dismiss()
            setMode(Mode.VIEW, show = false)
        }

        loadLyrics(path)
    }

    // the lyrics file is read, and parsed on the background thread
    private fun loadLyrics(path: String) {
        val token = ++loadToken
        trackPath = path
        isLoading = true
        updateTicker()

        Moirai.BG.post {
            val text = LrcUtils.readText(LyricUtil.getLyricsFile(path))
            val parsed = text?.let { LrcUtils.parse(it) }

            Moirai.MAIN.post main@{
                if (token != loadToken || isReleased) return@main // another track came along

                isLoading = false
                lyricsText = text ?: ""
                lyrics = parsed

                if (mode == Mode.VIEW) showLyrics()

                if (autoSwitchPath == path && parsed != null && mode == Mode.VIEW) pager.setCurrentItem(ExplorerLyricsAdapter.LYRICS_PAGE, true)
                autoSwitchPath = null
            }
        }
    }

    // displays what's loaded
    private fun showLyrics() {
        val parsed = lyrics
        lrcView.setTrackDuration(State.Track.duration)

        if (parsed != null) lrcView.setLyrics(parsed.entries, parsed.isText, PlaybackManager.getCurrentPosition().toLong())
        else lrcView.clear()

        updateModeViews()
        updateTicker()
    }

    // puts the lyrics where the playback is (when the ticker isn't doing so)
    private fun syncPosition() {
        if (isLoading) return
        if (mode == Mode.EDIT || lrcView.hasLrc()) updateTime()
    }

    // plays the track from the given position (which is how a line's time is checked in the editors)
    private fun playFrom(time: Long) {
        EventBus.send(SystemEvent(EventSource.LYRICS, EventType.SEEK_UPDATE, time.toString()))
        if (!State.isPlaying) EventBus.send(SystemEvent(EventSource.LYRICS, EventType.PLAY))
    }

    // endregion

    // region modes

    private fun onModeClick() {
        if (isLoading || isSaving) return

        when (mode) {
            // nothing to sync if there are no lyrics...so it's straight to the editor
            Mode.VIEW -> setMode(if (lyrics != null) Mode.SYNC else Mode.EDIT)

            // the new timestamps go along to the editor (so there's nothing to discard)
            Mode.SYNC -> {
                val syncedText = if (lrcView.hasUnsavedChanges()) buildSyncedText() else null
                setMode(Mode.EDIT, editorText = syncedText)
            }

            Mode.EDIT -> confirmDiscard { setMode(Mode.VIEW) }
        }
    }

    /**
     * @param editorText what the editor starts out with, if it's something other than the content of the lyrics file
     * @param show false to leave the lyrics view as is (because it's about to be given something else to display)
     */
    private fun setMode(newMode: Mode, editorText: String? = null, show: Boolean = true) {
        val previousMode = mode
        mode = newMode
        State.isEditingLyrics = newMode != Mode.VIEW // the player stays on this track while its lyrics are being worked on
        pager.isUserInputEnabled = newMode == Mode.VIEW // swiping gets in the way of scrolling, selecting text, etc.

        if (newMode != Mode.EDIT) {
            hideKeyboard()
            if (previousMode == Mode.EDIT) lineEditor.clear() // that's a lot of views to keep around for nothing
        }

        when (newMode) {
            Mode.VIEW -> if (show) showLyrics()
            Mode.SYNC -> lyrics?.let {
                lrcView.rippleEnabled = true
                lrcView.wordSyncEnabled = false
                isSyncingTimedLyrics = !it.isText
                lrcView.enterSyncMode(it.toSyncLines(), isSyncingTimedLyrics)
            }
            Mode.EDIT -> {
                isLineEditing = true // the default, every time
                isEditingSyncedText = editorText != null
                showEditor(editorText ?: lyricsText)
            }
        }

        updateModeViews()
        updateSyncToolbar()
        updateControls()
        updateTicker()
    }

    private var isEditingSyncedText = false // the editor was given what sync mode came up with
    private var isSyncingTimedLyrics = false // sync mode was given lyrics that had times already (so it's about fixing them)

    // gives the editor that's in use the lyrics to edit
    private fun showEditor(text: String) {
        if (isLineEditing) {
            lineEditorText = text
            lineEditor.load(text)

        } else {
            editor.setText(text)
            editor.setSelection(0)
            page.editModeScrollView.scrollTo(0, 0)
        }
    }

    // switches between the line editor, and the text editor. What was edited goes along.
    private fun toggleEditor() {
        if (mode != Mode.EDIT) return

        val text = editedText
        hideKeyboard()

        isLineEditing = !isLineEditing
        showEditor(text)
        if (!isLineEditing) lineEditor.clear()

        updateModeViews()
        updateControls()
        updateTicker()
    }

    // what's visible in each mode
    private fun updateModeViews() {
        val hasLyrics = lrcView.hasLrc()

        lrcView.visibility = if (mode != Mode.EDIT && hasLyrics) View.VISIBLE else View.INVISIBLE
        page.noLyricsFound.visibility = if (mode == Mode.VIEW && !hasLyrics) View.VISIBLE else View.GONE
        page.editModeScrollView.visibility = if (mode == Mode.EDIT && !isLineEditing) View.VISIBLE else View.GONE
        page.lineEditorScrollView.visibility = if (mode == Mode.EDIT && isLineEditing) View.VISIBLE else View.GONE

        // (while the keyboard is up, there's only room for what's being typed)
        page.modeBanner.visibility = if (mode != Mode.VIEW && !isKeyboardVisible) View.VISIBLE else View.GONE
        page.syncToolbar.visibility = if (mode == Mode.SYNC) View.VISIBLE else View.GONE
        page.editToolbar.visibility = if (mode == Mode.EDIT && !isKeyboardVisible) View.VISIBLE else View.GONE

        when (mode) {
            Mode.SYNC -> {
                page.modeIcon.setImageResource(R.drawable.ic_sync)
                page.modeTitle.setText(R.string.lyrics_mode_sync)
                page.modeHint.setText(when {
                    lrcView.wordSyncEnabled -> R.string.lyrics_sync_hint_words
                    !State.isPlaying -> R.string.lyrics_sync_hint_paused
                    lrcView.rippleEnabled && isSyncingTimedLyrics -> R.string.lyrics_sync_hint_ripple
                    else -> R.string.lyrics_sync_hint
                })

                page.rippleToggle.isSelected = lrcView.rippleEnabled
                page.rippleToggle.visibility = if (lrcView.wordSyncEnabled) View.INVISIBLE else View.VISIBLE // words don't ripple
                page.wordsToggle.isSelected = lrcView.wordSyncEnabled
            }
            Mode.EDIT -> {
                page.modeIcon.setImageResource(R.drawable.ic_edit)
                page.modeTitle.setText(R.string.lyrics_mode_edit)
                page.modeHint.setText(when {
                    isEditingSyncedText -> R.string.lyrics_edit_hint_unsaved_sync
                    isLineEditing -> R.string.lyrics_edit_hint_lines
                    else -> R.string.lyrics_edit_hint
                })

                page.editorToggle.setText(if (isLineEditing) R.string.lyrics_editor_text else R.string.lyrics_editor_lines) // where the button takes you
            }
            Mode.VIEW -> {}
        }
    }

    // region sync tools

    private fun shiftAll(delta: Long) {
        if (mode != Mode.SYNC) return

        if (!lrcView.shiftAll(delta)) {
            Toast.makeText(context, R.string.lyrics_shift_nothing, Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateSyncToolbar() {
        if (mode != Mode.SYNC) return

        // by how much everything was moved so far
        val shift = lrcView.totalShift
        val sign = if (shift > 0) "+" else if (shift < 0) "−" else ""
        val value = String.format(java.util.Locale.US, "%s%d.%d", sign, kotlin.math.abs(shift) / 1000, kotlin.math.abs(shift) % 1000 / 100)
        page.shiftLabel.text = context.getString(R.string.lyrics_shift_value, value)

        val canShift = lrcView.hasTimedLines()
        page.shiftBack.alpha = if (canShift) 1f else DISABLED_ALPHA
        page.shiftForward.alpha = if (canShift) 1f else DISABLED_ALPHA
        page.shiftLabel.alpha = if (canShift) 1f else DISABLED_ALPHA
    }

    // endregion

    // region search

    // looks the lyrics of the track up online, and puts what the user picks in the editor (it's up to them to save it)
    private fun searchLyrics() {
        if (isLoading || isSaving || trackPath.isEmpty() || mode == Mode.SYNC) return

        val path = trackPath
        val duration = (State.Track.duration / 1000).toInt()

        // the lyrics may know the track's name better than its file does
        fun tag(key: String) = lyrics?.meta?.firstOrNull { it.getKey().equals(key, true) }?.getValue()?.trim()?.takeIf { it.isNotEmpty() }
        val title = tag("ti") ?: LyricsSearch.cleanTitle(State.Track.title)
        val artist = tag("ar") ?: State.Track.artist

        searchDialog.show(title, artist, duration) { text ->
            if (isReleased || path != trackPath || mode == Mode.SYNC) return@show

            if (mode == Mode.VIEW) setMode(Mode.EDIT, editorText = text)
            else showEditor(text)

            isEditingSyncedText = false
            updateModeViews()
            updateControls()
            Toast.makeText(context, R.string.lyrics_search_loaded, Toast.LENGTH_LONG).show()
        }
    }

    // endregion

    private fun updateControls() {
        val canSave = when (mode) {
            Mode.VIEW -> false
            Mode.SYNC -> hasUnsavedChanges
            Mode.EDIT -> hasUnsavedChanges && !(if (isLineEditing) lineEditor.isBlank else editor.text.isBlank())
        }
        controls.setLyricsState(isOnLyricsPage, mode, canSave && !isSaving)
    }

    // runs the action right away if there's nothing to lose, otherwise asks first
    private fun confirmDiscard(action: () -> Unit) {
        if (!hasUnsavedChanges) {
            action()
            return
        }

        discardDialog?.dismiss()
        discardDialog = AlertDialog.Builder(context)
            .setTitle(R.string.lyrics_discard_title)
            .setMessage(R.string.lyrics_discard_message)
            .setPositiveButton(R.string.lyrics_discard) { _, _ -> action() }
            .setNegativeButton(R.string.lyrics_keep_editing, null)
            .setOnDismissListener { discardDialog = null }
            .show()
    }

    private fun hideKeyboard() {
        inputMethodManager?.hideSoftInputFromWindow(mainBinding.root.windowToken, 0)
        editor.clearFocus()
        lineEditor.clearFocus()
    }

    // endregion

    // region saving

    private fun buildSyncedText(): String {
        return LrcUtils.buildLrc(lyrics?.meta ?: emptyList(), lrcView.getSyncLines())
    }

    private fun save() {
        if (isSaving || !hasUnsavedChanges) return

        val path = trackPath
        val content = when (mode) {
            Mode.SYNC -> buildSyncedText()
            Mode.EDIT -> editedText.trimEnd() + "\n"
            Mode.VIEW -> return
        }
        if (content.isBlank()) return

        storagePermissionManager.requestWritePermissionIfNeeded {
            if (isReleased || path != trackPath || mode == Mode.VIEW) return@requestWritePermissionIfNeeded

            isSaving = true
            updateControls()

            Moirai.BG.post {
                val result = LyricUtil.saveLyrics(content, path)
                Moirai.MAIN.post { onSaved(path, content, result) }
            }
        }
    }

    private fun onSaved(path: String, content: String, result: LyricUtil.SaveResult) {
        isSaving = false
        if (isReleased) return

        if (!result.success) {
            Toast.makeText(context, R.string.lyrics_save_failed, Toast.LENGTH_LONG).show()
            updateControls()
            return
        }

        Toast.makeText(context, context.getString(R.string.lyrics_saved, result.fileName ?: File(path).name), Toast.LENGTH_SHORT).show()

        // what was saved is what's displayed from now on (unless the track changed in the meantime)
        if (path != trackPath) {
            updateControls()
            return
        }

        lyricsText = content
        lyrics = LrcUtils.parse(content)
        setMode(Mode.VIEW)
    }

    // endregion

    companion object {
        private const val TICK_PERIOD = 100L
        private const val KEYBOARD_MIN_HEIGHT_DP = 120

        private const val SHIFT_STEP = 100L // how much a tap on the shift buttons moves the lines by
        private const val SHIFT_STEP_LONG = 1000L // ...and a long press
        private const val DISABLED_ALPHA = 0.3f
    }
}
