package mohsen.muhammad.minimalist.app.main

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import mohsen.muhammad.minimalist.R
import mohsen.muhammad.minimalist.app.appbar.AppBarManager
import mohsen.muhammad.minimalist.app.explorer.ExplorerManager
import mohsen.muhammad.minimalist.app.lyrics.LyricsManager
import mohsen.muhammad.minimalist.app.lyrics.StoragePermissionManager
import mohsen.muhammad.minimalist.app.player.PlaybackManager
import mohsen.muhammad.minimalist.app.player.PlayerControlsManager
import mohsen.muhammad.minimalist.app.settings.SettingsManager
import mohsen.muhammad.minimalist.core.Moirai
import mohsen.muhammad.minimalist.core.evt.EventBus
import mohsen.muhammad.minimalist.data.EventSource
import mohsen.muhammad.minimalist.data.EventType
import mohsen.muhammad.minimalist.data.State
import mohsen.muhammad.minimalist.data.SystemEvent
import mohsen.muhammad.minimalist.data.files.ExplorerFile
import mohsen.muhammad.minimalist.data.files.OpenedTrack
import mohsen.muhammad.minimalist.databinding.MainFragmentBinding
import mohsen.muhammad.minimalist.databinding.PageExplorerBinding
import mohsen.muhammad.minimalist.databinding.PageLyricsBinding
import java.lang.ref.WeakReference


class MainFragment : Fragment() {

	private lateinit var binding: MainFragmentBinding
	private lateinit var permissionRequest: ActivityResultLauncher<String>
	private lateinit var storagePermissionManager: StoragePermissionManager

	// the different parts of the UI. They only live as long as the view does
	private var appBarManager: AppBarManager? = null
	private var playerControlsManager: PlayerControlsManager? = null
	private var settingsManager: SettingsManager? = null
	private var explorerManager: ExplorerManager? = null
	private var lyricsManager: LyricsManager? = null
	private var pagesLayout: PagesLayout? = null

	private var isStarted = false

	// what another app asked to be played, back when nothing could be (the storage permission was still being asked for)
	private var pendingRequest: (() -> Unit)? = null

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)

		// storage permission...must be in onCreate
		permissionRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted: Boolean ->
			if (isGranted) {
				initialize()

			} else {
				binding.layoutPermission.root.visibility = View.VISIBLE
				binding.layoutPermission.buttonGrantPermission.setOnClickListener {
					initialize()
				}
			}
		}

		// ...and so does the one for saving lyrics
		storagePermissionManager = StoragePermissionManager(this)
		storagePermissionManager.initialize()

		// back button
		requireActivity().onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
			override fun handleOnBackPressed() {
				onBackPressed()
			}
		})
	}

	override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
		binding = MainFragmentBinding.inflate(inflater, container, false)
		initialize()

		return binding.root
	}

	override fun onStart() {
		super.onStart()
		isStarted = true

		EventBus.send(SystemEvent(EventSource.FRAGMENT, EventType.APP_FOREGROUNDED))
		lyricsManager?.onStart()
	}

	override fun onStop() {
		isStarted = false
		lyricsManager?.onStop()
		super.onStop()
	}

	// the window changed (the phone was folded/unfolded, the window was resized, etc.). The UI carries on as is, in what the window has to offer now
	override fun onConfigurationChanged(newConfig: Configuration) {
		super.onConfigurationChanged(newConfig)
		pagesLayout?.update(newConfig.screenWidthDp)
	}

	override fun onDestroyView() {
		// the managers hold on to the views, and they're subscribed to the event bus...which outlives the views
		lyricsManager?.release()
		pagesLayout?.release()
		explorerManager?.release()
		settingsManager?.release()
		playerControlsManager?.release()
		appBarManager?.release()

		lyricsManager = null
		pagesLayout = null
		explorerManager = null
		settingsManager = null
		playerControlsManager = null
		appBarManager = null

		super.onDestroyView()
	}

	// initializes everything except the service!
	private fun initialize() {
		if (appBarManager != null) return // already did

		when {
			ContextCompat.checkSelfPermission(requireContext(), DISK_PERMISSION) == PackageManager.PERMISSION_GRANTED -> {
				binding.layoutPermission.root.visibility = View.GONE
				State.activity = WeakReference(requireActivity())

				// a new UI starts out with nothing open, and nothing selected...
				// and the state outlives the UI (e.g. when the theme is changed from the settings sheet)
				State.isSettingsSheetVisible = false
				State.isSearchModeActive = false
				State.selectedTracks.clear()

				// breadcrumbs
				val appBar = AppBarManager(binding).also { it.initialize() }
				appBarManager = appBar

				// controls
				val controls = PlayerControlsManager(binding).also { it.initialize() }
				playerControlsManager = controls

				// settings
				settingsManager = SettingsManager(binding).also { it.initialize() }

				// the pages (explorer, and lyrics)...both are created up front, and they're there to stay
				// (one at a time, or side by side: that's up to the window)
				val pager = binding.viewPagerExplorerLyrics
				val explorerPage = PageExplorerBinding.inflate(layoutInflater, pager, false)
				val lyricsPage = PageLyricsBinding.inflate(layoutInflater, pager, false)

				val pages = PagesLayout(binding, explorerPage.root, lyricsPage.root)
				pagesLayout = pages

				val explorer = ExplorerManager(explorerPage).also { it.initialize() }
				explorerManager = explorer

				val lyrics = LyricsManager(binding, lyricsPage, pages, controls, storagePermissionManager).also {
					it.initialize()
					if (isStarted) it.onStart()
				}
				lyricsManager = lyrics

				// with the explorer next to the lyrics, something else can be played while the lyrics are being worked on
				explorer.trackChangeGuard = lyrics::guardTrackChange
				appBar.trackChangeGuard = lyrics::guardTrackChange

				controls.onLyricsExpandClick = { pages.toggleLyricsExpanded() }
				pages.onChanged = {
					controls.setPagesState(pages.isWide, pages.isLyricsExpanded)
					lyrics.onPagesChanged()
				}
				pages.update(resources.configuration.screenWidthDp)

				// service
				PlaybackManager.start(requireActivity())

				// restore the state, now that everything is initialized
				// (if the metadata is still being read, the event will be on its way when it's in)
				if (State.Track.exists && State.Track.isLoaded) EventBus.send(SystemEvent(EventSource.FRAGMENT, EventType.METADATA_UPDATE))

				// ...and what the app was opened for can be played now
				pendingRequest?.let {
					pendingRequest = null
					it()
				}
			}
			else -> {
				permissionRequest.launch(DISK_PERMISSION)
			}
		}
	}

	// region what another app asked for (see MainActivity.handleIntent)

	/** Plays what was opened from another app ("open with" in a file manager, a download, an attachment in a messenger...) */
	fun open(uri: Uri) = request {
		val context = requireContext().applicationContext

		// (the content is read, and it may even be copied over: not something for the main thread)
		Moirai.BG.post {
			val path = OpenedTrack.resolve(context, uri)

			Moirai.MAIN.post {
				if (path != null) play(SystemEvent(EventSource.INTENT, EventType.PLAY_ITEM, path))
				else Toast.makeText(context, context.getString(R.string.cantPlay, uri.lastPathSegment ?: uri.toString()), Toast.LENGTH_SHORT).show()
			}
		}
	}

	/** Plays what was asked for by name ("play <something> on LyricsPlayer", said to an assistant) */
	fun search(query: String) = request {
		play(SystemEvent(EventSource.INTENT, EventType.PLAY_SEARCH, query))
	}

	// nothing can be played before the storage permission is granted (there's no service yet, either): initialize() gets back to it
	private fun request(request: () -> Unit) {
		if (appBarManager == null) pendingRequest = request
		else request()
	}

	// (the lyrics of what's playing may be in the middle of being worked on)
	private fun play(event: SystemEvent) {
		val proceed = { PlaybackManager.start(State.applicationContext, event) }

		val lyrics = lyricsManager
		if (lyrics != null) lyrics.guardTrackChange(proceed) else proceed()
	}

	// endregion

	// back peels off whatever is on top: the settings sheet, the lyrics (their modes first), select/search mode, and then it's up the directory tree
	private fun onBackPressed() {
		when {
			State.isSettingsSheetVisible -> EventBus.send(SystemEvent(EventSource.FRAGMENT, EventType.HIDE_SETTINGS))
			lyricsManager?.handleBack() == true -> {}
			State.isSelectModeActive or State.isSearchModeActive -> {
				State.selectedTracks.clear() // update the state
				State.isSearchModeActive = false
				EventBus.send(SystemEvent(EventSource.FRAGMENT, EventType.SELECT_MODE_INACTIVE))
			}
			ExplorerFile.isAtRoot(State.currentDirectory.absolutePath) -> {
				requireActivity().moveTaskToBack(true)
			}
			else -> {
				State.currentDirectory = State.currentDirectory.parentFile ?: State.currentDirectory
				EventBus.send(SystemEvent(EventSource.FRAGMENT, EventType.DIR_CHANGE, State.currentDirectory.absolutePath))
			}
		}
	}

	companion object {
		fun newInstance() = MainFragment()

		val DISK_PERMISSION = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_AUDIO
		else Manifest.permission.READ_EXTERNAL_STORAGE
	}
}
