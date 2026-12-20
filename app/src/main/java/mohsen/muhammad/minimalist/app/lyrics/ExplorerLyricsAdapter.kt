package mohsen.muhammad.minimalist.app.lyrics

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import mohsen.muhammad.minimalist.app.explorer.ExplorerAdapter
import mohsen.muhammad.minimalist.app.player.PlaybackManager
import mohsen.muhammad.minimalist.core.Moirai
import mohsen.muhammad.minimalist.core.OnListItemInteractionListener
import mohsen.muhammad.minimalist.core.evt.EventBus
import mohsen.muhammad.minimalist.data.EventSource
import mohsen.muhammad.minimalist.data.EventType
import mohsen.muhammad.minimalist.data.ItemType
import mohsen.muhammad.minimalist.data.State
import mohsen.muhammad.minimalist.data.SystemEvent
import mohsen.muhammad.minimalist.data.files.FileCache
import mohsen.muhammad.minimalist.databinding.PageExplorerBinding
import mohsen.muhammad.minimalist.databinding.PageLyricsBinding
import java.io.File

/**
 * ViewPager2 adapter for switching between explorer and lyrics views
 * Uses static layouts for clean separation
 * Handles EventBus events for explorer functionality
 */
class ExplorerLyricsAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>(), EventBus.Subscriber {

    companion object {
        const val EXPLORER_PAGE = 0
        const val LYRICS_PAGE = 1
    }

    private var hasLyrics = false
    private var lyricsManager: LyricsManager? = null
    private var explorerViewHolder: ExplorerViewHolder? = null
    private var lyricsViewHolder: LyricsViewHolder? = null
    private var viewPager: ViewPager2? = null

    fun setHasLyrics(hasLyrics: Boolean) {
        val hadLyricsBefore = this.hasLyrics
        this.hasLyrics = hasLyrics
        android.util.Log.d("LyricsAdapter", "setHasLyrics: hasLyrics=$hasLyrics, hadLyricsBefore=$hadLyricsBefore")
        notifyItemChanged(LYRICS_PAGE)

        // Automatically switch to lyrics page when lyrics become available
        // Only switch if lyrics were not available before (to avoid unnecessary switches)
        if (hasLyrics && !hadLyricsBefore) {
            android.util.Log.d("LyricsAdapter", "Switching to lyrics page automatically")
            // Switch immediately but ensure the view is properly updated
            switchToLyricsPage()
        }
    }

    fun setLyricsManager(manager: LyricsManager) {
        this.lyricsManager = manager
    }

    fun setViewPager(viewPager: ViewPager2) {
        this.viewPager = viewPager
    }

    fun setMode(mode: String) {
        lyricsViewHolder?.setMode(mode)
    }

    private fun switchToExplorerPage() {
        viewPager?.setCurrentItem(EXPLORER_PAGE, true)
    }

    private fun switchToLyricsPage() {
        // Only switch if not already on the lyrics page
        if (viewPager?.currentItem != LYRICS_PAGE) {
            android.util.Log.d("LyricsAdapter", "Switching to lyrics page via setCurrentItem")
            viewPager?.setCurrentItem(LYRICS_PAGE, true)

            // Manually trigger lyrics update after page switch
            viewPager?.postDelayed({
                if (viewPager?.currentItem == LYRICS_PAGE) {
                    android.util.Log.d("LyricsAdapter", "Manually triggering lyrics update")
                    lyricsManager?.startLyricsUpdateIfNeeded()
                }
            }, 100)
        }
    }

    fun initialize() {
        EventBus.subscribe(this)
    }

    fun cleanup() {
        EventBus.unsubscribe(this)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)

        return when (viewType) {
            EXPLORER_PAGE -> {
                val binding = PageExplorerBinding.inflate(inflater, parent, false)
                val holder = ExplorerViewHolder(binding)
                explorerViewHolder = holder // Keep reference for event handling
                holder
            }
            LYRICS_PAGE -> {
                val binding = PageLyricsBinding.inflate(inflater, parent, false)
                val holder = LyricsViewHolder(binding)
                lyricsViewHolder = holder // Keep reference for event handling
                holder
            }
            else -> throw IllegalArgumentException("Unknown view type: $viewType")
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is ExplorerViewHolder -> holder.bind()
            is LyricsViewHolder -> holder.bind(hasLyrics, lyricsManager)
        }
    }

    override fun getItemCount(): Int = 2

    override fun getItemViewType(position: Int): Int = position

    override fun receive(data: EventBus.EventData) {
        if (data is SystemEvent) {
            Moirai.MAIN.post {
                when (data.type) {
                    EventType.METADATA_UPDATE -> {
                        explorerViewHolder?.updateSelection(State.Track.path)
                        // If lyrics are available, switch to lyrics page
                        if (hasLyrics) {
                            switchToLyricsPage()
                        }
                    }
                    EventType.DIR_CHANGE -> {
                        explorerViewHolder?.updateDirectory(State.currentDirectory)
                        // Always switch to explorer page when directory changes
                        switchToExplorerPage()
                    }
                    EventType.PLAY_SELECTED -> explorerViewHolder?.updateSelection(State.Track.path)
                    EventType.SELECT_MODE_INACTIVE -> {
                        explorerViewHolder?.clearFilter()
                    }
                    EventType.SEARCH_QUERY -> explorerViewHolder?.filter(data.extras)
                    else -> {}
                }
            }
        }
    }

    class ExplorerViewHolder(private val binding: PageExplorerBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind() {
            // Set up explorer with current directory files
            val currentDirectory = State.currentDirectory
            val selectedTrack = State.Track.path
            val files = FileCache.getExplorerFilesByDirectory(currentDirectory)

            // Create a listener that handles file clicks
            val listener = object : OnListItemInteractionListener<File> {
                override fun onListItemClick(data: File?, source: Int) {
                    if (data == null) return

                    if (source == ItemType.DIRECTORY) {
                        // Handle directory navigation
                        State.currentDirectory = data
                        EventBus.send(SystemEvent(EventSource.EXPLORER, EventType.DIR_CHANGE))
                    } else {
                        // Handle track selection
                        EventBus.send(SystemEvent(EventSource.EXPLORER, EventType.PLAY_ITEM, data.absolutePath))
                        State.Track.path = data.absolutePath
                    }
                }

                override fun onListItemLongClick(data: File?, source: Int) {
                    // Handle long click if needed
                }
            }

            binding.recyclerViewExplorerPage.adapter = ExplorerAdapter(files, selectedTrack, listener)
        }

        fun updateSelection(trackPath: String) {
            (binding.recyclerViewExplorerPage.adapter as? ExplorerAdapter)?.updateSelection(trackPath)
        }

        fun updateDirectory(directory: File) {
            val files = FileCache.getExplorerFilesByDirectory(directory)
            (binding.recyclerViewExplorerPage.adapter as? ExplorerAdapter)?.update(files)
        }

        fun clearFilter() {
            (binding.recyclerViewExplorerPage.adapter as? ExplorerAdapter)?.let { adapter ->
                adapter.filter("")
                adapter.notifyDataSetChanged()
            }
        }

        fun filter(query: String) {
            (binding.recyclerViewExplorerPage.adapter as? ExplorerAdapter)?.filter(query)
        }
    }

    class LyricsViewHolder(private val binding: PageLyricsBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(hasLyrics: Boolean, lyricsManager: LyricsManager?) {
            // Check current mode
            val isEditMode = lyricsManager?.isEditMode() ?: false

            // Update mode indicator
            when {
                isEditMode -> {
                    setMode("EDT")
                }
            }

            if (isEditMode) {
                // Show edit mode UI
                binding.lyricsView.visibility = View.GONE
                binding.noLyricsFound.visibility = View.GONE
                binding.editModeScrollView.visibility = View.VISIBLE

                // Set up EditText for proper touch handling
                binding.editModeTextEditor.apply {
                    isFocusable = true
                    isFocusableInTouchMode = true
                    isClickable = true
                    isLongClickable = true

                    // Request focus when entering edit mode
                    requestFocus()
                }

                // Load current lyrics text into editor if manager is available
                lyricsManager?.loadLyricsIntoEditor(binding.editModeTextEditor)
            } else if (hasLyrics) {
                // Show normal lyrics view
                binding.lyricsView.visibility = View.VISIBLE
                binding.noLyricsFound.visibility = View.GONE
                binding.editModeScrollView.visibility = View.GONE

                // Set up LrcView
                binding.lyricsView.apply {
                    setDraggable(true, object : LrcView.OnPlayClickListener {
                        override fun onPlayClick(time: Long): Boolean {
                            PlaybackManager.seekTo(time.toInt())
                            return true
                        }
                    })
                }

                // Load lyrics if manager is available
                lyricsManager?.loadLyricsIntoView(binding.lyricsView)
            } else {
                // Show no lyrics found
                binding.lyricsView.visibility = View.GONE
                binding.noLyricsFound.visibility = View.VISIBLE
                binding.editModeScrollView.visibility = View.GONE
            }
        }

        fun setMode(mode: String) {
            android.util.Log.d("ExplorerLyricsAdapter", "Setting mode $mode")
            binding.modeIndicator.text = mode
        }
    }
}
