package mohsen.muhammad.minimalist.app.player

import android.content.res.ColorStateList
import android.text.SpannableStringBuilder
import android.view.View
import android.widget.SeekBar
import androidx.core.content.ContextCompat
import androidx.core.text.bold
import mohsen.muhammad.minimalist.R
import mohsen.muhammad.minimalist.app.lyrics.LyricsManager
import mohsen.muhammad.minimalist.core.OnSeekBarChangeListener
import mohsen.muhammad.minimalist.core.evt.EventBus
import mohsen.muhammad.minimalist.core.ext.animateDrawable
import mohsen.muhammad.minimalist.core.ext.animateHeight
import mohsen.muhammad.minimalist.core.ext.setFillColor
import mohsen.muhammad.minimalist.data.EventSource
import mohsen.muhammad.minimalist.data.EventType
import mohsen.muhammad.minimalist.data.State
import mohsen.muhammad.minimalist.data.SystemEvent
import mohsen.muhammad.minimalist.databinding.MainFragmentBinding

/**
 * Created by muhammad.mohsen on 12/23/2018.
 * Manages the player controls section of the UI (omni button, current track, seek, etc.)
 */

class PlayerControlsManager(mainBinding: MainFragmentBinding) : EventBus.Subscriber {

	private val binding = mainBinding.layoutControls2

	// the lyrics buttons (mode, cancel, save) live here, but it's the lyrics manager that knows what they do
	var onLyricsModeClick: (() -> Unit)? = null
	var onLyricsCancelClick: (() -> Unit)? = null
	var onLyricsSaveClick: (() -> Unit)? = null

	// in a wide window: gives the lyrics the whole window, or puts the explorer back next to them
	var onLyricsExpandClick: (() -> Unit)? = null

	// asked before the track is changed from here...it calls back if it's OK to proceed (used to protect unsaved lyrics)
	var trackChangeGuard: ((proceed: () -> Unit) -> Unit)? = null

	private var isLyricsModeActive = false // syncing/editing lyrics

	// what's displayed (the text switchers animate whenever their text is set, even if it's the same text)
	private var displayedTitle: String? = null
	private var displayedSubtitle: String? = null

	// registers event handlers
	fun initialize() {

		// event bus subscription
		EventBus.subscribe(this)

		// seek change
		binding.seekBar.setOnSeekBarChangeListener(object : OnSeekBarChangeListener {
			override fun onProgressChanged(p0: SeekBar?, p1: Int, p2: Boolean) {
				if (p2) sendSeek(p1)
			}
		})

		// the service answers with what actually happened (PLAY/PAUSE), and that's when the button is updated
		binding.buttonOmni.setOnClickListener {
			EventBus.send(SystemEvent(EventSource.CONTROLS, if (!State.isPlaying) EventType.PLAY else EventType.PAUSE))
		}
		binding.buttonNext.setOnClickListener {
			changeTrack {
				binding.buttonNext.animateDrawable(R.drawable.anim_next)
				EventBus.send(SystemEvent(EventSource.CONTROLS, EventType.PLAY_NEXT))
			}
		}
		binding.buttonPrev.setOnClickListener {
			changeTrack {
				binding.buttonPrev.animateDrawable(R.drawable.anim_next)
				EventBus.send(SystemEvent(EventSource.CONTROLS, EventType.PLAY_PREVIOUS))
			}
		}

		binding.buttonNext.setOnLongClickListener {
			changeTrack { EventBus.send(SystemEvent(EventSource.CONTROLS, EventType.PLAY_NEXT_DIRECTORY)) }
			return@setOnLongClickListener true
		}
		binding.buttonPrev.setOnLongClickListener {
			changeTrack { EventBus.send(SystemEvent(EventSource.CONTROLS, EventType.PLAY_PREVIOUS_DIRECTORY)) }
			return@setOnLongClickListener true
		}

		binding.buttonSearch.setOnClickListener {
			State.isSearchModeActive = true
			EventBus.send(SystemEvent(EventSource.CONTROLS, EventType.SEARCH_MODE))
		}
		binding.buttonAlbumArt.setOnClickListener {
			val art = State.Track.albumArt ?: return@setOnClickListener

			binding.buttonAlbumArt.let {
				val animId = if (it.tag == R.drawable.anim_collapse_expand) R.drawable.anim_expand_collapse else R.drawable.anim_collapse_expand

				// (in a wide window, the whole of the album art would be taller than the window is...there, it gets most of the window, and it's cropped)
				val height = if (it.tag == R.drawable.anim_collapse_expand) it.resources.getDimension(R.dimen.albumArtCollapsedHeight)
				else minOf(art.height * (binding.imageViewAlbumArt.width) / art.width, (binding.root.height * ALBUM_ART_MAX_HEIGHT).toInt())

				it.tag = animId
				it.animateDrawable(animId)
				binding.mainPanel.animateHeight(height.toInt(), 500)
			}
		}

		// lyrics buttons
		binding.buttonChangeMode.setOnClickListener { onLyricsModeClick?.invoke() }
		binding.buttonChangeCancel.setOnClickListener { onLyricsCancelClick?.invoke() }
		binding.buttonChangeSave.setOnClickListener { onLyricsSaveClick?.invoke() }
		binding.buttonLyricsExpand.setOnClickListener { onLyricsExpandClick?.invoke() }

		// the UI may be created while something is already playing (e.g. the theme was changed)
		if (State.isPlaying) togglePlayPauseButton(true)
		if (State.Track.path.isNotEmpty()) updateTrack()
	}

	fun release() {
		EventBus.unsubscribe(this)
	}

	private fun changeTrack(proceed: () -> Unit) {
		val guard = trackChangeGuard
		if (guard != null) guard(proceed) else proceed()
	}

	// what's known as soon as the track changes
	private fun updateTrack() {
		if (displayedTitle != State.Track.title) {
			displayedTitle = State.Track.title
			binding.textViewTitle.setText(State.Track.title)
		}
		updateSeek()
	}

	// ...and the rest (which is read from the file)
	private fun updateMetadata() {
		updateTrack()

		// if the artist exists, set both album and artist (we're guaranteed album info in the form of the parent dir name)
		val subtitle = State.Track.album + if (State.Track.artist.isNotEmpty()) " | ${State.Track.artist}" else ""
		if (displayedSubtitle != subtitle) {
			displayedSubtitle = subtitle
			binding.textViewSubtitle.setText(SpannableStringBuilder()
				.bold { append(State.Track.album) }
				.append(if (State.Track.artist.isNotEmpty()) " | ${State.Track.artist}" else ""))
		}

		binding.textViewDuration.text = State.Track.readableDuration
		binding.seekBar.max = State.Track.duration.toInt()
		updateSeek()

		val art = State.Track.albumArt
		binding.imageViewAlbumArt.setImageBitmap(art)
		updateAlbumArtButton()

		// collapse the album art panel if the new file doesn't have any
		if (art == null && binding.buttonAlbumArt.tag == R.drawable.anim_collapse_expand) {
			binding.buttonAlbumArt.let {
				it.tag = R.drawable.anim_expand_collapse
				it.animateDrawable(R.drawable.anim_expand_collapse)
				binding.mainPanel.animateHeight(it.resources.getDimension(R.dimen.albumArtCollapsedHeight).toInt(), ALBUM_ART_ANIM_DURATION)
			}
		}
	}

	// the album art button gives its place to the "cancel" button while the lyrics are being synced/edited
	private fun updateAlbumArtButton() {
		binding.buttonAlbumArt.visibility = if (State.Track.albumArt != null && !isLyricsModeActive) View.VISIBLE else View.GONE
	}

	private fun updateSeek() {
		binding.seekBar.progress = State.Track.seek
		binding.textViewSeek.text = State.Track.readableSeek
	}
	private fun sendSeek(seek: Int) {
		EventBus.send(SystemEvent(EventSource.CONTROLS, EventType.SEEK_UPDATE, seek.toString()))
	}

	private fun togglePlayPauseButton(play: Boolean) {
		val animId = if (!play) R.drawable.anim_pause_play else R.drawable.anim_play_pause

		if (binding.buttonOmni.tag == animId) return // if the same animation is shown, do nothing
		if (binding.buttonOmni.tag == null && !play) return // it starts out showing "play"

		binding.buttonOmni.animateDrawable(animId)
		binding.buttonOmni.tag = animId // set the tag
	}

	override fun receive(data: EventBus.EventData) {
		if (data !is SystemEvent) return // not interested in event types other then SystemEvent
		if (data.source == EventSource.CONTROLS) return // not interested in events that were sent from here

		when (data.type) {
			EventType.PLAY -> togglePlayPauseButton(true) // show the pause icon
			EventType.PAUSE -> togglePlayPauseButton(false)
			EventType.TRACK_CHANGE -> updateTrack()
			EventType.METADATA_UPDATE -> updateMetadata()
			EventType.SEEK_UPDATE -> updateSeek()
		}
	}

	/**
	 * Updates the lyrics buttons
	 * @param onLyricsPage the mode button is only there when the lyrics are
	 * @param mode the current lyrics mode
	 * @param canSave whether there's something to save
	 */
	fun setLyricsState(onLyricsPage: Boolean, mode: LyricsManager.Mode, canSave: Boolean) {
		val context = binding.root.context
		isLyricsModeActive = mode != LyricsManager.Mode.VIEW

		// the mode button shows the current mode, and it stands out when that mode is something other than just viewing the lyrics
		val foreground = ContextCompat.getColor(context, R.color.mainForeground)
		val background = ContextCompat.getColor(context, R.color.mainBackground)

		binding.buttonChangeMode.apply {
			visibility = if (onLyricsPage || isLyricsModeActive) View.VISIBLE else View.GONE
			setImageResource(if (mode == LyricsManager.Mode.SYNC) R.drawable.ic_sync else R.drawable.ic_edit)
			setFillColor(if (isLyricsModeActive) foreground else background)
			imageTintList = ColorStateList.valueOf(if (isLyricsModeActive) background else foreground)
		}

		// cancel/save take the place of album art/settings
		val modeVisibility = if (isLyricsModeActive) View.VISIBLE else View.GONE
		binding.buttonChangeCancel.visibility = modeVisibility
		binding.buttonChangeSave.visibility = modeVisibility
		binding.buttonChangeSave.isEnabled = canSave
		binding.buttonChangeSave.alpha = if (canSave) 1F else DISABLED_ALPHA

		binding.buttonSettings.visibility = if (isLyricsModeActive) View.GONE else View.VISIBLE
		binding.buttonSearch.visibility = if (isLyricsModeActive) View.INVISIBLE else View.VISIBLE // nothing to search for in there
		updateAlbumArtButton()
	}

	/**
	 * Updates the button that gives the lyrics the whole window
	 * @param isWide whether the window is wide enough to have the explorer, and the lyrics side by side (the button is only there when it is)
	 * @param isLyricsExpanded whether the lyrics have the whole window
	 */
	fun setPagesState(isWide: Boolean, isLyricsExpanded: Boolean) {
		binding.buttonLyricsExpand.apply {
			visibility = if (isWide) View.VISIBLE else View.GONE

			// (it shows what it does, as opposed to how things are)
			setImageResource(if (isLyricsExpanded) R.drawable.ic_lyrics_split else R.drawable.ic_lyrics_expand)
			contentDescription = context.getString(if (isLyricsExpanded) R.string.lyrics_split else R.string.lyrics_expand)
		}
	}

	/**
	 * When the keyboard is up, there's very little room left...so only the buttons row stays
	 */
	fun setCompact(compact: Boolean) {
		val visibility = if (compact) View.INVISIBLE else View.VISIBLE
		binding.mainPanel.visibility = visibility
		binding.transportBar.visibility = visibility
	}

	companion object {
		private const val ALBUM_ART_ANIM_DURATION = 210L
		private const val ALBUM_ART_MAX_HEIGHT = 0.6F // of the window
		private const val DISABLED_ALPHA = 0.3F
	}

}
