package mohsen.muhammad.minimalist.app.lyrics

import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.viewpager2.widget.ViewPager2
import mohsen.muhammad.minimalist.app.player.PlaybackManager
import mohsen.muhammad.minimalist.app.player.PlayerControlsManager
import mohsen.muhammad.minimalist.core.evt.EventBus
import mohsen.muhammad.minimalist.data.EventType
import mohsen.muhammad.minimalist.data.State
import mohsen.muhammad.minimalist.data.SystemEvent
import mohsen.muhammad.minimalist.databinding.MainFragmentBinding
import java.io.File

/**
 * Manages lyrics display and integration with the music player
 */
class LyricsManager(
    private val fragment: Fragment,
    private val binding: MainFragmentBinding
) : EventBus.Subscriber {

    private var viewPager: ViewPager2? = null
    private var lrcView: LrcView? = null
    private var playerControlsManager: PlayerControlsManager? = null
    private var adapter: ExplorerLyricsAdapter? = null
    private var lyricsSettings: LyricsSettings? = null
    private var storagePermissionManager: StoragePermissionManager? = null

    private var lyricsType = LyricsType.NONE
    private var isTrackPlaying = false
    private var isSyncMode = false
    private var isEditMode = false
    private var changeModeButtonListener: OnChangeModeButtonListener? = null
    private var currentEditText: String = ""
    private var editTextEditor: EditText? = null

    enum class LyricsType {
        NONE,
        SYNCED_LYRICS,
        TEXT_LYRICS
    }

    enum class Mode {
        VIEW,
        SYNC,
        EDIT
    }

    fun initialize(pcm: PlayerControlsManager) {
        EventBus.subscribe(this)
        // Initialize settings with the application context
        lyricsSettings = LyricsSettings(binding.root.context.applicationContext)
        // Initialize storage permission manager
        storagePermissionManager = StoragePermissionManager(fragment)
        storagePermissionManager?.initialize()
        playerControlsManager = pcm
        setupViewPager()
    }

    fun cleanup() {
        EventBus.unsubscribe(this)
        adapter?.cleanup()
        stopLyricsUpdate()
    }

    private fun setupViewPager() {
        // Use the static ViewPager2 from the layout
        viewPager = binding.viewPagerExplorerLyrics

        // Set up adapter
        adapter = ExplorerLyricsAdapter().apply {
            setLyricsManager(this@LyricsManager)
            viewPager?.let { setViewPager(it) }
            initialize() // Subscribe to EventBus
        }
        viewPager?.adapter = adapter

        // Always start with explorer page and enable user input
        viewPager?.setCurrentItem(ExplorerLyricsAdapter.EXPLORER_PAGE, false)
        viewPager?.isUserInputEnabled = true

        // Set up page change callback to handle lyrics updates
        viewPager?.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                android.util.Log.d("LyricsManager", "Page selected: $position")
                when (position) {
                    ExplorerLyricsAdapter.EXPLORER_PAGE -> {
                        stopLyricsUpdate()
                        playerControlsManager?.updateChangeModeButtonVisibility()
                    }
                    ExplorerLyricsAdapter.LYRICS_PAGE -> {
                        android.util.Log.d("LyricsManager", "Lyrics page selected, checking if update needed")
                        if (lyricsType != LyricsType.NONE) {
                            android.util.Log.d("LyricsManager", "Starting lyrics update from page callback")
                            startLyricsUpdate()
                        } else {
                            android.util.Log.d("LyricsManager", "Not starting lyrics update: isTrackPlaying=$isTrackPlaying, lyricsType=$lyricsType")
                        }
                        playerControlsManager?.updateChangeModeButtonVisibility()
                    }
                }
            }

            override fun onPageScrollStateChanged(state: Int) {
                super.onPageScrollStateChanged(state)
                // Additional check when scrolling is complete
                if (state == ViewPager2.SCROLL_STATE_IDLE && isLyricsPageVisible()) {
                    android.util.Log.d("LyricsManager", "Page scroll idle on lyrics page, checking update")
                    if (isTrackPlaying && lyricsType != LyricsType.NONE) {
                        startLyricsUpdate()
                    }
                }
            }
        })

        android.util.Log.d("LyricsManager", "ViewPager setup completed")
    }

    override fun receive(data: EventBus.EventData) {
        if (data is SystemEvent) {
            when (data.type) {
                EventType.METADATA_UPDATE -> {
                    android.util.Log.d("LyricsManager", "METADATA_UPDATE: isPlaying=${State.isPlaying}, trackPath=${State.Track.path}, title=${State.Track.title}")
                    if (State.isPlaying) {
                        isTrackPlaying = true
                        // Exit any special modes when track changes
                        if (isSyncMode) {
                            exitSyncMode()
                        }
                        if (isEditMode) {
                            exitEditMode()
                        }
                        loadLyrics()
                    }
                }
                EventType.PLAY_ITEM -> {
                    android.util.Log.d("LyricsManager", "PLAY_ITEM event received")
                    isTrackPlaying = true
                    // Exit any special modes when track changes
                    if (isSyncMode) {
                        exitSyncMode()
                    }
                    if (isEditMode) {
                        exitEditMode()
                    }
                    loadLyrics()
                }
                EventType.PLAY -> {
                    android.util.Log.d("LyricsManager", "PLAY event received")
                    isTrackPlaying = true
                    if (isLyricsPageVisible()) {
                        startLyricsUpdate()
                    }
                }
                EventType.PAUSE -> {
                    isTrackPlaying = State.isPlaying
                    stopLyricsUpdate()
                }
                else -> {}
            }
        }
    }

    private fun loadLyrics() {
        val trackPath = State.Track.path
        val title = State.Track.title
        val artist = State.Track.artist

        android.util.Log.d("LyricsManager", "loadLyrics: trackPath=$trackPath, title=$title, artist=$artist")

        if (trackPath.isEmpty() || title.isEmpty()) {
            lyricsType = LyricsType.NONE
            android.util.Log.d("LyricsManager", "No track info available, setting lyricsType to NONE")
            return
        }

        // Try to load synchronized lyrics from files first
        if (loadSyncedLyrics(trackPath, title, artist)) {
            lyricsType = LyricsType.SYNCED_LYRICS
            android.util.Log.d("LyricsManager", "Synced lyrics loaded successfully")
        } else if (loadTextLyrics(trackPath, title, artist)) {
            lyricsType = LyricsType.TEXT_LYRICS
            android.util.Log.d("LyricsManager", "Text lyrics loaded successfully")
        } else {
            lyricsType = LyricsType.NONE
            android.util.Log.d("LyricsManager", "No lyrics found")
        }

        updateLyricsAvailability()
    }

    private fun loadSyncedLyrics(trackPath: String, title: String, artist: String): Boolean {
        // Try to load from file
        val lrcFile = LyricUtil.getSyncedLyricsFile(trackPath, title, artist)
        if (lrcFile != null) {
            lrcView?.loadLrc(lrcFile)
            return true
        }

        return false
    }

    private fun loadTextLyrics(trackPath: String, title: String, artist: String): Boolean {
        // Try to load any lyrics file (including TXT files)
        val lyricsFile = LyricUtil.getLyricsFile(trackPath, title, artist)
        if (lyricsFile != null && LyricUtil.isTextLyricsFile(lyricsFile)) {
            lrcView?.loadLrc(lyricsFile)
            return true
        }

        return false
    }

    private fun updateLyricsAvailability() {
        android.util.Log.d("LyricsManager", "updateLyricsAvailability: lyricsType=$lyricsType")
        adapter?.setHasLyrics(lyricsType != LyricsType.NONE)
    }

    fun setMode(mode: String) {
        adapter?.setMode(mode)
    }

    // Method called by adapter to load lyrics into the LrcView
    fun loadLyricsIntoView(lrcView: LrcView) {
        lrcView.setLyricsManager(this)
        this.lrcView = lrcView
        // Apply settings to the LrcView
        lyricsSettings?.let { settings ->
            lrcView.setLyricsSettings(settings)
        }

        // Set track duration for text scrolling
        lrcView.setTrackDuration(State.Track.duration)

        // Set sync mode change listener
        lrcView.setSyncModeChangeListener(object : LrcView.OnSyncModeChangeListener {
            override fun onSyncModeChange(inSyncMode: Boolean, hasUnsavedChanges: Boolean) {
                changeModeButtonListener?.onChangeModeStateChanged(inSyncMode, hasUnsavedChanges)
            }
        })

        when (lyricsType) {
            LyricsType.SYNCED_LYRICS -> {
                val trackPath = State.Track.path
                val title = State.Track.title
                val artist = State.Track.artist
                loadSyncedLyrics(trackPath, title, artist)
            }
            LyricsType.TEXT_LYRICS -> {
                val trackPath = State.Track.path
                val title = State.Track.title
                val artist = State.Track.artist
                loadTextLyrics(trackPath, title, artist)
            }
            else -> {}
        }
    }

    private fun startLyricsUpdate() {
        android.util.Log.d("LyricsManager", "startLyricsUpdate called, lyricsType=$lyricsType")
        when (lyricsType) {
            LyricsType.SYNCED_LYRICS, LyricsType.TEXT_LYRICS -> {
                android.util.Log.d("LyricsManager", "Starting synced lyrics position update loop")
                // Update lyrics with current playback position
                updateLyricsPosition()
            }
            else -> {
                android.util.Log.d("LyricsManager", "Not starting lyrics update: no lyrics available")
            }
        }
    }

    fun startLyricsUpdateIfNeeded() {
        android.util.Log.d("LyricsManager", "startLyricsUpdateIfNeeded called")
        if (isTrackPlaying && lyricsType != LyricsType.NONE && isLyricsPageVisible()) {
            android.util.Log.d("LyricsManager", "Starting lyrics update loop")
            startLyricsUpdate()
        }
    }

    private fun stopLyricsUpdate() {
        // Stop any ongoing lyrics updates
    }

    private fun updateLyricsPosition() {
        if (lyricsType != LyricsType.NONE && State.isPlaying) {
            val currentPosition = PlaybackManager.getCurrentPosition().toLong()
            lrcView?.updateTime(currentPosition)

            // Schedule next update (continue even in sync mode for timestamp assignment)
            lrcView?.postDelayed({ updateLyricsPosition() }, 100)
        } else {
            android.util.Log.d("LyricsManager", "Stopping lyrics update: lyricsType=$lyricsType, isPlaying=${State.isPlaying}")
        }
    }

    fun toggleLyrics() {
        android.util.Log.d("LyricsManager", "toggleLyrics called")
        val currentPage = viewPager?.currentItem ?: ExplorerLyricsAdapter.EXPLORER_PAGE
        val targetPage = if (currentPage == ExplorerLyricsAdapter.EXPLORER_PAGE) {
            ExplorerLyricsAdapter.LYRICS_PAGE
        } else {
            ExplorerLyricsAdapter.EXPLORER_PAGE
        }
        viewPager?.setCurrentItem(targetPage, true)
    }

    /**
     * Get the lyrics settings for configuration
     */
    fun getLyricsSettings(): LyricsSettings? = lyricsSettings

    /**
     * Check if the lyrics page is selected
     */
    fun isLyricsPageVisible(): Boolean {
        return viewPager?.currentItem == ExplorerLyricsAdapter.LYRICS_PAGE
    }

    /**
     * Toggle between View, Sync, and Edit modes
     */
    fun toggleSyncMode() {
        android.util.Log.d("LyricsManager", "toggleSyncMode called, current mode: sync=$isSyncMode, edit=$isEditMode")

        when (getCurrentMode()) {
            Mode.VIEW -> {
                // From View mode, decide whether to go to Sync or Edit
                if (lyricsType == LyricsType.SYNCED_LYRICS) {
                    enterSyncMode()
                } else if (lyricsType == LyricsType.TEXT_LYRICS) {
                    enterSyncMode() // TXT files can be synced
                } else {
                    enterEditMode() // No lyrics, go to Edit mode
                }
            }
            Mode.SYNC -> {
                // From Sync mode, go to Edit mode
                exitSyncMode()
                enterEditMode()
            }
            Mode.EDIT -> {
                // From Edit mode, go back to View mode
                exitEditMode()
            }
        }
    }

    private fun getCurrentMode(): Mode {
        return when {
            isEditMode -> Mode.EDIT
            isSyncMode -> Mode.SYNC
            else -> Mode.VIEW
        }
    }

    /**
     * Enter sync mode
     */
    private fun enterSyncMode() {
        if (lyricsType == LyricsType.NONE) {
            android.util.Log.d("LyricsManager", "Cannot enter sync mode: no lyrics available")
            return
        }

        android.util.Log.d("LyricsManager", "Entering sync mode")
        isSyncMode = true
        lrcView?.enterSyncMode()
        changeModeButtonListener?.onChangeModeToggled(true)
        setMode("SYN")
    }

    /**
     * Exit sync mode
     */
    fun exitSyncMode() {
        android.util.Log.d("LyricsManager", "Exiting sync mode")
        isSyncMode = false
        lrcView?.exitSyncMode()
        changeModeButtonListener?.onChangeModeToggled(false)
    }

    /**
     * Enter edit mode
     */
    private fun enterEditMode() {
        android.util.Log.d("LyricsManager", "Entering edit mode")
        isEditMode = true

        // Load current lyrics text for editing
        loadCurrentLyricsText()

        // Disable ViewPager2 swiping to prevent interference with EditText
        viewPager?.isUserInputEnabled = false

        // Update UI
        updateLyricsPageUI()
        changeModeButtonListener?.onChangeModeToggled(true)
    }

    /**
     * Exit edit mode
     */
    private fun exitEditMode() {
        android.util.Log.d("LyricsManager", "Exiting edit mode")
        isEditMode = false
        editTextEditor = null

        // Re-enable ViewPager2 swiping
        viewPager?.isUserInputEnabled = true

        // Update UI
        updateLyricsPageUI()
        changeModeButtonListener?.onChangeModeToggled(false)
    }

    /**
     * Cancel sync mode changes and exit sync mode, or cancel edit mode
     */
    fun cancelSyncChanges() {
        android.util.Log.d("LyricsManager", "Cancelling changes and exiting mode")
        when (getCurrentMode()) {
            Mode.SYNC -> {
                lrcView?.cancelSyncChanges()
                exitSyncMode()
            }
            Mode.EDIT -> {
                exitEditMode()
            }
            else -> {
                // Should not happen, but handle gracefully
                android.util.Log.w("LyricsManager", "cancelSyncChanges called in View mode")
            }
        }
    }

    /**
     * Save sync mode changes or edit mode changes
     */
    fun saveSyncChanges() {
        android.util.Log.d("LyricsManager", "Saving changes")

        when (getCurrentMode()) {
            Mode.SYNC -> {
                saveSyncModeChanges()
            }
            Mode.EDIT -> {
                saveEditModeChanges()
            }
            else -> {
                android.util.Log.w("LyricsManager", "saveSyncChanges called in View mode")
            }
        }
    }

    private fun saveSyncModeChanges() {
        android.util.Log.d("LyricsManager", "Saving sync changes")
        val lrcView = this.lrcView ?: return

        if (!lrcView.isSyncMode() || !lrcView.hasUnsavedChanges()) {
            android.util.Log.d("LyricsManager", "No changes to save")
            return
        }

        val syncedEntries = lrcView.getMetaAndSyncedLrcEntries()
        if (syncedEntries.isEmpty()) {
            android.util.Log.d("LyricsManager", "No synced entries to save")
            return
        }

        // Determine the save location to check permissions
        val trackPath = State.Track.path
        val title = State.Track.title
        val artist = State.Track.artist

        val originalFile = File(trackPath)
        val originalDir = originalFile.parentFile
        val trackNameWithoutExtension = originalFile.nameWithoutExtension
        val saveFile = File(originalDir, "$trackNameWithoutExtension.lrc")

        // Check permissions before saving
        storagePermissionManager?.requestWritePermissionIfNeeded(saveFile) {
            android.util.Log.d("LyricsManager", "We have write permission")
            performSyncSave(syncedEntries, trackPath, title, artist, lrcView)
        }
    }

    private fun saveEditModeChanges() {
        android.util.Log.d("LyricsManager", "Saving edit changes")
        val editText = editTextEditor?.text?.toString() ?: currentEditText

        if (editText.trim().isEmpty()) {
            android.util.Log.d("LyricsManager", "No text to save")
            return
        }

        // Determine the save location
        val trackPath = State.Track.path
        val title = State.Track.title
        val artist = State.Track.artist

        val originalFile = File(trackPath)
        val originalDir = originalFile.parentFile
        val trackNameWithoutExtension = originalFile.nameWithoutExtension
        val saveFile = File(originalDir, "$trackNameWithoutExtension.lrc")

        // Check permissions before saving
        storagePermissionManager?.requestWritePermissionIfNeeded(saveFile) {
            android.util.Log.d("LyricsManager", "We have write permission for edit mode save")
            performEditSave(editText, trackPath, title, artist)
        }
    }

    private fun performSyncSave(syncedEntries: List<LrcEntry>, trackPath: String, title: String, artist: String, lrcView: LrcView) {
        val saveResult = LyricUtil.saveLyricsToFile(syncedEntries, trackPath, title, artist)
        if (saveResult.success) {
            lrcView.markChangesSaved()
            // Exit sync mode completely after successful save
            exitSyncMode()
            // Reload lyrics in view mode to show updated timestamps
            loadLyrics()
            android.util.Log.d("LyricsManager", "Sync changes saved successfully")

            // Show success toast with filename
            val fileName = saveResult.fileName ?: "lyrics file"
            Toast.makeText(binding.root.context, "Lyrics saved as $fileName", Toast.LENGTH_SHORT).show()
        } else {
            android.util.Log.e("LyricsManager", "Failed to save sync changes")

            // Show error toast
            Toast.makeText(binding.root.context, "Failed to save lyrics. Check storage permissions.", Toast.LENGTH_LONG).show()
        }
    }

    private fun performEditSave(text: String, trackPath: String, title: String, artist: String) {
        val saveResult = LyricUtil.saveTextToFile(text, trackPath, title, artist)
        if (saveResult.success) {
            // Exit edit mode completely after successful save
            exitEditMode()
            // Reload lyrics in view mode to show the new lyrics
            loadLyrics()
            android.util.Log.d("LyricsManager", "Edit changes saved successfully")

            // Show success toast with filename
            val fileName = saveResult.fileName ?: "lyrics file"
            Toast.makeText(binding.root.context, "Lyrics saved as $fileName", Toast.LENGTH_SHORT).show()
        } else {
            android.util.Log.e("LyricsManager", "Failed to save edit changes")

            // Show error toast
            Toast.makeText(binding.root.context, "Failed to save lyrics. Check storage permissions.", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Check if currently in sync mode
     */
    fun isSyncMode(): Boolean = isSyncMode

    /**
     * Check if currently in edit mode
     */
    fun isEditMode(): Boolean = isEditMode

    /**
     * Check if lyrics are available
     */
    fun hasLyrics(): Boolean = lyricsType != LyricsType.NONE

    /**
     * Load lyrics into edit text editor
     */
    fun loadLyricsIntoEditor(editText: EditText) {
        editTextEditor = editText
        editText.setText(currentEditText)
    }

    /**
     * Update the lyrics page UI
     */
    private fun updateLyricsPageUI() {
        adapter?.notifyItemChanged(ExplorerLyricsAdapter.LYRICS_PAGE)
    }

    /**
     * Load current lyrics text for editing
     */
    private fun loadCurrentLyricsText() {
        currentEditText = when (lyricsType) {
            LyricsType.SYNCED_LYRICS, LyricsType.TEXT_LYRICS -> {
                // Extract text from existing lyrics
                val trackPath = State.Track.path
                val title = State.Track.title
                val artist = State.Track.artist

                val lyricsFile = LyricUtil.getLyricsFile(trackPath, title, artist)
                if (lyricsFile != null) {
                    if (lyricsFile.length() < 102400) {
                        lyricsFile.readText() ?: "Unable to read lyrics file"
                    } else {
                        "Lyrics file is too big (>100KB)"
                    }
                } else {
                    ""
                }
            }
            LyricsType.NONE -> ""
        }
    }

    /**
     * Set sync mode button listener
     */
    fun setChangeModeButtonListener(listener: OnChangeModeButtonListener?) {
        changeModeButtonListener = listener
    }

    /**
     * Interface for sync mode button callbacks
     */
    interface OnChangeModeButtonListener {
        fun onChangeModeToggled(inSyncMode: Boolean)
        fun onChangeModeStateChanged(inSyncMode: Boolean, hasUnsavedChanges: Boolean)
    }
}
