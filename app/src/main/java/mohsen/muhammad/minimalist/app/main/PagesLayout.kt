package mohsen.muhammad.minimalist.app.main

import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.view.updatePadding
import androidx.viewpager2.widget.ViewPager2
import mohsen.muhammad.minimalist.app.lyrics.ExplorerLyricsAdapter
import mohsen.muhammad.minimalist.data.State
import mohsen.muhammad.minimalist.databinding.MainFragmentBinding

/**
 * Lays out the two pages of the app (the explorer, and the lyrics) in what the window has to offer:
 * - a narrow window (a phone) has one page at a time: they're in a pager, and they're swiped between
 * - a wide window (an unfolded phone, a tablet) has them side by side: the explorer on the left, and the lyrics on the right.
 *   There, the lyrics can be given the whole window (and the explorer is a button, or a "back" away)
 *
 * The pages themselves are the same views throughout: they're moved between the pager, and the panes when the window changes
 * (e.g. the phone is folded), so whatever is going on in them carries on.
 */
class PagesLayout(private val binding: MainFragmentBinding, private val explorerPage: View, private val lyricsPage: View) {

	private val pager = binding.viewPagerExplorerLyrics
	private val appBar = binding.layoutBreadcrumbs.root
	private val bottomPadding = pager.paddingBottom

	// called when what's visible changes (a page was swiped to, the panes were rearranged, etc.)
	var onChanged: (() -> Unit)? = null

	/**
	 * Whether the window is wide enough for both pages
	 */
	var isWide = false
		private set

	/**
	 * In a wide window: whether the lyrics have it all to themselves
	 */
	val isLyricsExpanded: Boolean
		get() = isWide && State.isLyricsExpanded

	val isLyricsVisible: Boolean
		get() = isWide || pager.currentItem == ExplorerLyricsAdapter.LYRICS_PAGE

	/**
	 * Whether the pages can be swiped between (which gets in the way when the lyrics are being worked on)
	 */
	var isSwipeEnabled = true
		set(value) {
			field = value
			pager.isUserInputEnabled = value
		}

	// the page that a narrow window shows. It's kept up with while the window is wide as well:
	// e.g. a track that's picked there has its lyrics on the screen when the phone is folded...the same as if it was picked on the folded phone
	private var narrowPage = ExplorerLyricsAdapter.EXPLORER_PAGE

	private var isKeyboardVisible = false
	private var isInitialized = false

	private val pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
		override fun onPageSelected(position: Int) {
			if (isWide) return

			narrowPage = position
			onChanged?.invoke()
		}
	}

	// the breadcrumb bar belongs to the explorer, so it's as wide as the explorer is
	private val paneLayoutListener = View.OnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
		if (right - left != oldRight - oldLeft) appBar.post { updateAppBar() }
	}

	init {
		pager.offscreenPageLimit = 1
		pager.registerOnPageChangeCallback(pageChangeCallback)
		binding.paneExplorer.addOnLayoutChangeListener(paneLayoutListener)
	}

	fun release() {
		pager.unregisterOnPageChangeCallback(pageChangeCallback)
		binding.paneExplorer.removeOnLayoutChangeListener(paneLayoutListener)
		onChanged = null
	}

	/**
	 * Arranges the pages for a window of the given width. Called to begin with, and whenever the window changes.
	 */
	fun update(widthDp: Int) {
		val wide = widthDp >= WIDE_WIDTH_DP
		if (isInitialized && wide == isWide) {
			if (wide) updatePanes(widthDp) // how the panes share the window depends on how wide it is
			return
		}

		// the lyrics that are being worked on stay on the screen
		if (isInitialized && !wide && (isLyricsExpanded || !isSwipeEnabled)) narrowPage = ExplorerLyricsAdapter.LYRICS_PAGE

		isInitialized = true
		isWide = wide

		if (wide) {
			pager.adapter = null
			pager.visibility = View.GONE

			moveTo(explorerPage, binding.paneExplorer)
			moveTo(lyricsPage, binding.paneLyrics)
			binding.panes.visibility = View.VISIBLE
			updatePanes(widthDp)

		} else {
			binding.paneExplorer.removeView(explorerPage)
			binding.paneLyrics.removeView(lyricsPage)
			binding.panes.visibility = View.GONE

			pager.adapter = ExplorerLyricsAdapter(explorerPage, lyricsPage)
			pager.setCurrentItem(narrowPage, false)
			pager.visibility = View.VISIBLE
			updateAppBar()
		}

		onChanged?.invoke()
	}

	/**
	 * Brings the lyrics up (where they aren't already)
	 */
	fun showLyrics() {
		narrowPage = ExplorerLyricsAdapter.LYRICS_PAGE
		if (!isWide) pager.setCurrentItem(ExplorerLyricsAdapter.LYRICS_PAGE, true)
	}

	/**
	 * Brings the explorer up (where it isn't already)
	 */
	fun showExplorer() {
		narrowPage = ExplorerLyricsAdapter.EXPLORER_PAGE

		if (!isWide) pager.setCurrentItem(ExplorerLyricsAdapter.EXPLORER_PAGE, true)
		else if (State.isLyricsExpanded) setLyricsExpanded(false)
	}

	/**
	 * In a wide window: gives the lyrics the whole window, or puts the explorer back next to them
	 */
	fun toggleLyricsExpanded() {
		if (isWide) setLyricsExpanded(!State.isLyricsExpanded)
	}

	/**
	 * The back button: from the lyrics, it's back to the explorer (unless it's right there next to them)
	 * @return whether there was anything to go back from
	 */
	fun handleBack(): Boolean {
		return when {
			isWide && State.isLyricsExpanded -> {
				setLyricsExpanded(false)
				true
			}
			!isWide && pager.currentItem == ExplorerLyricsAdapter.LYRICS_PAGE -> {
				showExplorer()
				true
			}
			else -> false
		}
	}

	/**
	 * The keyboard leaves very little room, and the player controls step aside while it's up...so the pages get the room that the controls took
	 */
	fun setKeyboardVisible(visible: Boolean) {
		isKeyboardVisible = visible

		val bottom = if (visible) 0 else bottomPadding
		pager.updatePadding(bottom = bottom)
		binding.panes.updatePadding(bottom = bottom)
	}

	private fun setLyricsExpanded(expanded: Boolean) {
		if (State.isLyricsExpanded == expanded) return
		State.isLyricsExpanded = expanded

		updatePanes(binding.root.resources.configuration.screenWidthDp)

		// (the lyrics are laid out anew for their new width, which is the same thing as when the window changes...so no sliding around)
		binding.paneLyrics.alpha = 0F
		binding.paneLyrics.animate().alpha(1F).setDuration(EXPAND_FADE_DURATION).start()

		onChanged?.invoke()
	}

	private fun updatePanes(widthDp: Int) {
		val explorerVisibility = if (State.isLyricsExpanded) View.GONE else View.VISIBLE
		binding.paneExplorer.visibility = explorerVisibility
		binding.paneDivider.visibility = explorerVisibility

		// a window that's barely wide enough (an unfolded phone) is split down the middle, which is also where it folds.
		// With more room than that, the lyrics get more of it: a list of files doesn't need it
		val isRoomy = widthDp >= ROOMY_WIDTH_DP
		setWeight(binding.paneExplorer, if (isRoomy) 2F else 1F)
		setWeight(binding.paneLyrics, if (isRoomy) 3F else 1F)

		updateAppBar()
	}

	private fun updateAppBar() {
		val isOverExplorer = isWide && !State.isLyricsExpanded
		val width = if (isOverExplorer && binding.paneExplorer.width > 0) binding.paneExplorer.width else ViewGroup.LayoutParams.MATCH_PARENT

		appBar.visibility = if (isWide && State.isLyricsExpanded) View.GONE else View.VISIBLE
		if (appBar.layoutParams.width != width) {
			appBar.layoutParams.width = width
			appBar.requestLayout()
		}
	}

	private fun moveTo(page: View, pane: FrameLayout) {
		if (page.parent === pane) return

		(page.parent as? ViewGroup)?.removeView(page)
		pane.addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
	}

	private fun setWeight(pane: View, weight: Float) {
		val params = pane.layoutParams as LinearLayout.LayoutParams
		if (params.weight == weight) return

		params.weight = weight
		pane.layoutParams = params
	}

	companion object {
		private const val WIDE_WIDTH_DP = 600 // from here on, there's room for two pages (each as wide as a phone, or so)
		private const val ROOMY_WIDTH_DP = 840
		private const val EXPAND_FADE_DURATION = 150L
	}
}
