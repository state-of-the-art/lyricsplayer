package mohsen.muhammad.minimalist.app.appbar

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import mohsen.muhammad.minimalist.R
import mohsen.muhammad.minimalist.core.OnListItemClickListener
import mohsen.muhammad.minimalist.data.ItemType
import mohsen.muhammad.minimalist.databinding.BreadcrumbBarItemBinding
import java.io.File


/**
 * Created by muhammad.mohsen on 11/3/2018.
 */


class BreadcrumbAdapter(file: File, private val interactionListener: OnListItemClickListener<File>) : RecyclerView.Adapter<BreadcrumbAdapter.CrumbViewHolder>() {

	private val crumbs: ArrayList<String> = ArrayList(file.absolutePath.split("/")).apply {
		removeAt(0) // remove the empty crumb
	}

	// where the views are inflated
	override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CrumbViewHolder {
		val inflater = LayoutInflater.from(parent.context)
		return CrumbViewHolder(inflater.inflate(R.layout.breadcrumb_bar_item, parent, false))
	}

	override fun onBindViewHolder(holder: CrumbViewHolder, position: Int) {
		val file = File("/" + crumbs.subList(0, position + 1).joinToString("/"))

		with(holder) {
			crumbText.text = file.name

			crumbButton.setOnClickListener {
				interactionListener.onListItemClick(file, ItemType.CRUMB)
			}
		}
	}

	override fun getItemCount(): Int {
		return crumbs.size
	}

	internal fun update(file: File) {
		val crumbList = file.absolutePath.split("/").drop(1) // drop the empty crumb

		// what stays is whatever the old and new paths have in common
		var common = 0
		while (common < crumbs.size && common < crumbList.size && crumbs[common] == crumbList[common]) common++

		// what follows is removed...
		val removedCount = crumbs.size - common
		if (removedCount > 0) {
			for (i in crumbs.size - 1 downTo common) crumbs.removeAt(i)
			notifyItemRangeRemoved(common, removedCount)
		}

		// ...and replaced with the rest of the new path
		val addedCount = crumbList.size - common
		if (addedCount > 0) {
			crumbs.addAll(crumbList.subList(common, crumbList.size))
			notifyItemRangeInserted(common, addedCount)
		}
	}

	class CrumbViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
		private val binding = BreadcrumbBarItemBinding.bind(itemView)

		val crumbText = binding.crumbText
		val crumbButton = binding.crumbButton
	}

}
