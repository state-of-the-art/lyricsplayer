package mohsen.muhammad.minimalist.app.lyrics

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import java.io.File

/**
 * Manages storage permissions for lyrics file operations
 */
class StoragePermissionManager(private val fragment: Fragment) {
    private var writePermissionLauncher: ActivityResultLauncher<String>? = null
    private var pendingWriteOperation: (() -> Unit)? = null
    
    fun initialize() {
        writePermissionLauncher = fragment.registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted ->
            if (isGranted) {
                pendingWriteOperation?.invoke()
            } else {
                // Permission denied, use fallback location
                pendingWriteOperation?.invoke()
            }
            pendingWriteOperation = null
        }
    }
    
    fun requestWritePermissionIfNeeded(file: File, onPermissionResult: () -> Unit) {
        if (needsWritePermission(file)) {
            if (hasWritePermission()) {
                android.util.Log.d("StoragePermissionManager", "Already have write permission")
                onPermissionResult()
            } else {
                pendingWriteOperation = onPermissionResult
                android.util.Log.d("StoragePermissionManager", "Requesting write permission")
                requestWritePermission()
            }
        } else {
            android.util.Log.d("StoragePermissionManager", "Don't need write permission")
            onPermissionResult()
        }
    }
    
    private fun needsWritePermission(file: File): Boolean {
        // Check if file is on external storage
        val externalStorageDir = Environment.getExternalStorageDirectory()
        return file.absolutePath.startsWith(externalStorageDir.absolutePath)
    }
    
    private fun hasWritePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 11+ uses scoped storage, check if we can write to the specific location
            Environment.isExternalStorageManager()
        } else {
            // Android 10 and below
            ContextCompat.checkSelfPermission(
                fragment.requireContext(),
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }
    
    private fun requestWritePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // For Android 11+, we might need to request MANAGE_EXTERNAL_STORAGE
            // For now, we'll fall back to app directory
            pendingWriteOperation?.invoke()
            pendingWriteOperation = null
        } else {
            // For Android 10 and below, request WRITE_EXTERNAL_STORAGE
            writePermissionLauncher?.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }
    
    fun canWriteToExternalStorage(): Boolean {
        return hasWritePermission()
    }
}
