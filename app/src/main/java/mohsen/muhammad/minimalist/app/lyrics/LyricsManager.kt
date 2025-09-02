package mohsen.muhammad.minimalist.app.lyrics

import android.widget.TextView
import androidx.viewpager2.widget.ViewPager2
import mohsen.muhammad.minimalist.app.player.PlaybackManager
import mohsen.muhammad.minimalist.core.evt.EventBus
import mohsen.muhammad.minimalist.data.EventType
import mohsen.muhammad.minimalist.data.State
import mohsen.muhammad.minimalist.data.SystemEvent
import mohsen.muhammad.minimalist.databinding.MainFragmentBinding

/**
 * Manages lyrics display and integration with the music player
 */
class LyricsManager(
    private val binding: MainFragmentBinding
) : EventBus.Subscriber {
    
    private var viewPager: ViewPager2? = null
    private var lrcView: LrcView? = null
    private var noLyricsFoundView: TextView? = null
    private var adapter: ExplorerLyricsAdapter? = null
    
    private var lyricsType = LyricsType.NONE
    private var isTrackPlaying = false
    
    enum class LyricsType {
        NONE,
        SYNCED_LYRICS
    }
    
    fun initialize() {
        EventBus.subscribe(this)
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
                    }
                    ExplorerLyricsAdapter.LYRICS_PAGE -> {
                        if (isTrackPlaying && lyricsType != LyricsType.NONE) {
                            startLyricsUpdate()
                        }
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
                    android.util.Log.d("LyricsManager", "METADATA_UPDATE: isPlaying=${State.isPlaying}")
                    if (State.isPlaying) {
                        isTrackPlaying = true
                        loadLyrics()
                    }
                }
                EventType.PLAY_ITEM -> {
                    android.util.Log.d("LyricsManager", "PLAY_ITEM event received")
                    isTrackPlaying = true
                    loadLyrics()
                }
                EventType.PLAY -> {
                    android.util.Log.d("LyricsManager", "PLAY event received")
                    isTrackPlaying = true
                    if (viewPager?.currentItem == ExplorerLyricsAdapter.LYRICS_PAGE) {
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
        
        // Try to load synchronized lyrics from files
        if (loadSyncedLyrics(trackPath, title, artist)) {
            lyricsType = LyricsType.SYNCED_LYRICS
            android.util.Log.d("LyricsManager", "Synced lyrics loaded successfully")
        } else {
            lyricsType = LyricsType.NONE
            android.util.Log.d("LyricsManager", "No synced lyrics found")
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
    
    private fun updateLyricsAvailability() {
        android.util.Log.d("LyricsManager", "updateLyricsAvailability: lyricsType=$lyricsType")
        adapter?.setHasLyrics(lyricsType != LyricsType.NONE)
    }
    
    // Method called by adapter to load lyrics into the LrcView
    fun loadLyricsIntoView(lrcView: LrcView) {
        this.lrcView = lrcView
        if (lyricsType == LyricsType.SYNCED_LYRICS) {
            val trackPath = State.Track.path
            val title = State.Track.title
            val artist = State.Track.artist
            loadSyncedLyrics(trackPath, title, artist)
        }
    }
    
    private fun startLyricsUpdate() {
        if (lyricsType == LyricsType.SYNCED_LYRICS) {
            // Update lyrics with current playback position
            updateLyricsPosition()
        }
    }
    
    private fun stopLyricsUpdate() {
        // Stop any ongoing lyrics updates
    }
    
    private fun updateLyricsPosition() {
        if (lyricsType == LyricsType.SYNCED_LYRICS && State.isPlaying) {
            val currentPosition = PlaybackManager.getCurrentPosition().toLong()
            lrcView?.updateTime(currentPosition)
            
            // Schedule next update
            lrcView?.postDelayed({ updateLyricsPosition() }, 100)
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
}
