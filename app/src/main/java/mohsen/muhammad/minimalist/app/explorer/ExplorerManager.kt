package mohsen.muhammad.minimalist.app.explorer

import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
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
import java.io.File


/**
 * Created by muhammad.mohsen on 11/3/2018.
 * controls the explorer page: the directory listing, the current track indicator, multi-selection, and search
 */

class ExplorerManager(private val binding: PageExplorerBinding) : EventBus.Subscriber, OnListItemInteractionListener<File> {

	private val recyclerViewExplorer = binding.recyclerViewExplorerPage

	private val explorerAdapter: ExplorerAdapter
		get() = recyclerViewExplorer.adapter as ExplorerAdapter

	private val layoutManager: LinearLayoutManager
		get() = recyclerViewExplorer.layoutManager as LinearLayoutManager

	// asked before something is played from here...it calls back if it's OK to proceed (used to protect unsaved lyrics)
	var trackChangeGuard: ((proceed: () -> Unit) -> Unit)? = null

	// what's displayed (as opposed to State.currentDirectory, which is where we're supposed to be)
	private var displayedDirectory = State.currentDirectory.absolutePath

	// where each directory was scrolled to (position, and offset), so that going back to a directory puts you where you left off
	private val scrollPositions = HashMap<String, Pair<Int, Int>>()

	fun initialize() {
		EventBus.subscribe(this)

		val files = FileCache.getExplorerFilesByDirectory(State.currentDirectory)

		recyclerViewExplorer.adapter = ExplorerAdapter(files, State.Track.path, this)
		recyclerViewExplorer.itemAnimator = ExplorerItemAnimator()
		toggleEmptyDirLayout(files.isEmpty())

		recyclerViewExplorer.post { scrollToSelectedTrack() } // post-ed because the offset is based on the view's height, which isn't known yet
	}

	fun release() {
		EventBus.unsubscribe(this)
	}

	// explorer item click
	override fun onListItemClick(data: File?, source: Int) {
		if (data == null) return

		if (source == ItemType.DIRECTORY) {
			if (data.absolutePath == State.currentDirectory.absolutePath) return // clicking the same directory should do nothing

			State.currentDirectory = data
			onDirectoryChange(data) // repopulate the recycler view

			EventBus.send(SystemEvent(EventSource.EXPLORER, EventType.DIR_CHANGE))

		} else { // track item clicks

			// check if select mode is active
			if (State.isSelectModeActive)
				onMultiSelectionChange(data)
			else {
				changeTrack {
					EventBus.send(SystemEvent(EventSource.EXPLORER, EventType.PLAY_ITEM, data.absolutePath))
					explorerAdapter.updateSelection(data.absolutePath) // the indicator shouldn't wait for the metadata
				}
			}
		}
	}

	private fun changeTrack(proceed: () -> Unit) {
		val guard = trackChangeGuard
		if (guard != null) guard(proceed) else proceed()
	}

	override fun onListItemLongClick(data: File?, source: Int) {
		if (data == null) return
		onMultiSelectionChange(data) // dispatch the select mode active
	}

	override fun receive(data: EventBus.EventData) {
		if (data !is SystemEvent || data.source == EventSource.EXPLORER) return

		Moirai.MAIN.post {
			when (data.type) {
				EventType.TRACK_CHANGE -> explorerAdapter.updateSelection(State.Track.path)
				EventType.DIR_CHANGE -> onDirectoryChange(State.currentDirectory)
				EventType.SELECT_MODE_INACTIVE -> {
					explorerAdapter.filter("") // clear the filter
					explorerAdapter.refreshState() // the state should already be updated
				}
				EventType.SEARCH_QUERY -> explorerAdapter.filter(data.extras)
			}
		}
	}

	private fun onMultiSelectionChange(data: File) {
		val eventType = State.updateSelectedTracks(data.absolutePath) // update the state and figure out if the file was added or removed
		explorerAdapter.updateMultiSelection(data.absolutePath)

		EventBus.send(SystemEvent(EventSource.EXPLORER, eventType)) // dispatch the multi-selection change event
	}

	// called when the current directory is changed
	private fun onDirectoryChange(dir: File) {
		if (dir.absolutePath == displayedDirectory) return
		saveScrollPosition()

		val files = FileCache.getExplorerFilesByDirectory(dir)
		displayedDirectory = dir.absolutePath

		toggleEmptyDirLayout(files.isEmpty())
		explorerAdapter.update(files)

		if (!scrollToSelectedTrack()) restoreScrollPosition()
	}

	private fun toggleEmptyDirLayout(show: Boolean) {
		binding.textViewEmptyDirectory.visibility = if (show) View.VISIBLE else View.GONE
	}

	private fun saveScrollPosition() {
		val position = layoutManager.findFirstVisibleItemPosition()
		if (position == -1) return

		val offset = (layoutManager.findViewByPosition(position)?.top ?: 0) - recyclerViewExplorer.paddingTop
		scrollPositions[displayedDirectory] = Pair(position, offset)
	}
	private fun restoreScrollPosition() {
		val (position, offset) = scrollPositions[displayedDirectory] ?: Pair(0, 0)
		layoutManager.scrollToPositionWithOffset(position, offset)
	}

	// returns false if the current track isn't in the displayed directory
	private fun scrollToSelectedTrack(): Boolean {
		if (File(State.Track.path).parent != displayedDirectory) return false // if not at currently playing path, return

		val position = explorerAdapter.getPositionByPath(State.Track.path)
		if (position == -1) return false

		val offset = recyclerViewExplorer.height / 3 // arbitrary offset to center the track item

		layoutManager.scrollToPositionWithOffset(position, offset)
		return true
	}
}
