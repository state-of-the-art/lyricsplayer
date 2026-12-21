package mohsen.muhammad.minimalist.app.lyrics

import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView

/**
 * ViewPager2 adapter for the two pages of the app: the explorer, and the lyrics.
 *
 * The pages are created once, and they're never re-bound: they're controlled by their managers (ExplorerManager, LyricsManager),
 * which hold on to their views. All that's done here is handing the pager those views.
 */
class ExplorerLyricsAdapter(private val explorerPage: View, private val lyricsPage: View) : RecyclerView.Adapter<ExplorerLyricsAdapter.PageViewHolder>() {

    companion object {
        const val EXPLORER_PAGE = 0
        const val LYRICS_PAGE = 1
    }

    init {
        setHasStableIds(true)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageViewHolder {
        val page = if (viewType == EXPLORER_PAGE) explorerPage else lyricsPage

        (page.parent as? ViewGroup)?.removeView(page)
        page.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        return PageViewHolder(page)
    }

    override fun onBindViewHolder(holder: PageViewHolder, position: Int) {}

    override fun getItemCount(): Int = 2

    override fun getItemViewType(position: Int): Int = position

    override fun getItemId(position: Int): Long = position.toLong()

    class PageViewHolder(view: View) : RecyclerView.ViewHolder(view)
}
