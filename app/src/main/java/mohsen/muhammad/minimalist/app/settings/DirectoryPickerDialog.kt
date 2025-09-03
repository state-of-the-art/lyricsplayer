package mohsen.muhammad.minimalist.app.settings

import android.app.Dialog
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import mohsen.muhammad.minimalist.R
import mohsen.muhammad.minimalist.data.files.ExplorerFile
import java.io.File

class DirectoryPickerDialog(
    private val context: Context,
    private val currentPath: String,
    private val onDirectorySelected: (String) -> Unit
) {
    
    private var dialog: Dialog? = null
    private var currentDirectory = File(currentPath)
    
    fun show() {
        dialog = Dialog(context)
        dialog?.setContentView(R.layout.dialog_directory_picker)
        dialog?.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        
        val recyclerView = dialog?.findViewById<RecyclerView>(R.id.recyclerViewDirectories)
        val titleText = dialog?.findViewById<TextView>(R.id.textViewTitle)
        val selectButton = dialog?.findViewById<TextView>(R.id.buttonSelect)
        val cancelButton = dialog?.findViewById<TextView>(R.id.buttonCancel)
        
        lateinit var adapter: DirectoryAdapter
        
        adapter = DirectoryAdapter { directory ->
            currentDirectory = directory
            titleText?.text = directory.absolutePath
            val directories = getDirectories(currentDirectory)
            adapter.updateDirectories(directories)
        }
        
        recyclerView?.layoutManager = LinearLayoutManager(context)
        recyclerView?.adapter = adapter
        
        titleText?.text = currentDirectory.absolutePath
        updateAdapter(recyclerView, adapter)
        
        selectButton?.setOnClickListener {
            onDirectorySelected(currentDirectory.absolutePath)
            dialog?.dismiss()
        }
        
        cancelButton?.setOnClickListener {
            dialog?.dismiss()
        }
        
        dialog?.show()
    }
    
    private fun updateAdapter(recyclerView: RecyclerView?, adapter: DirectoryAdapter) {
        val directories = getDirectories(currentDirectory)
        adapter.updateDirectories(directories)
    }
    
    private fun getDirectories(directory: File): List<File> {
        val directories = mutableListOf<File>()
        
        // Add parent directory if not at root
        if (directory.parent != null && directory.absolutePath != "/") {
            directories.add(File(".."))
        }
        
        // Add subdirectories
        try {
            directory.listFiles()?.let { files ->
                directories.addAll(files.filter { it.isDirectory && it.canRead() }.sortedBy { it.name })
            }
        } catch (e: SecurityException) {
            // Handle case where we don't have permission to read the directory
        }
        
        return directories
    }
    
    private inner class DirectoryAdapter(
        private val onDirectoryClick: (File) -> Unit
    ) : RecyclerView.Adapter<DirectoryAdapter.ViewHolder>() {
        
        private var directories: List<File> = emptyList()
        
        fun updateDirectories(newDirectories: List<File>) {
            directories = newDirectories
            notifyDataSetChanged()
        }
        
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(android.R.layout.simple_list_item_1, parent, false)
            return ViewHolder(view)
        }
        
        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val directory = directories[position]
            holder.textView.text = if (directory.name == "..") ".. (Parent Directory)" else directory.name
            holder.itemView.setOnClickListener {
                if (directory.name == "..") {
                    currentDirectory.parentFile?.let { parent ->
                        onDirectoryClick(parent)
                    }
                } else {
                    onDirectoryClick(directory)
                }
            }
        }
        
        override fun getItemCount(): Int = directories.size
        
        inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val textView: TextView = itemView.findViewById(android.R.id.text1)
        }
    }
}
