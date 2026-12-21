package mohsen.muhammad.minimalist.app.lyrics

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment

/**
 * Manages the storage permission that's needed to save lyrics files next to the tracks
 */
class StoragePermissionManager(private val fragment: Fragment) {
    private var writePermissionLauncher: ActivityResultLauncher<String>? = null
    private var pendingWriteOperation: (() -> Unit)? = null

    // has to be called before the fragment is created (i.e. in its onCreate at the latest)
    fun initialize() {
        writePermissionLauncher = fragment.registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            // granted or not, the operation goes ahead...if it wasn't, the write fails, and the user is told about it
            pendingWriteOperation?.invoke()
            pendingWriteOperation = null
        }
    }

    fun requestWritePermissionIfNeeded(onPermissionResult: () -> Unit) {
        // the permission doesn't exist as of Android 11: what the app can write there is up to the system (scoped storage)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R || hasWritePermission()) {
            onPermissionResult()
            return
        }

        val launcher = writePermissionLauncher
        if (launcher == null) {
            onPermissionResult()
            return
        }

        pendingWriteOperation = onPermissionResult
        launcher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    private fun hasWritePermission(): Boolean {
        return ContextCompat.checkSelfPermission(fragment.requireContext(), Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }
}
