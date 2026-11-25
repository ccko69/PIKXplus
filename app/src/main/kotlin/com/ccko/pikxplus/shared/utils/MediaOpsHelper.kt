package com.ccko.pikxplus.shared.utils

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.ccko.pikxplus.shared.data.MediaItems
import com.ccko.pikxplus.shared.data.MediaOperations
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * UI-facing coordinator for Phase 4 file operations.
 * Shows outcome toasts/dialogs; never reports partial success as full success.
 */
class MediaOpsHelper(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onRefreshNeeded: () -> Unit = {}
) {
    private val ops = MediaOperations(context)

    fun targetFrom(item: MediaItems): MediaOperations.Target =
        MediaOperations.Target(
            uri = item.uri,
            displayName = item.name,
            mimeType = item.mimeType,
            relativePath = item.relativePath,
            isVideo = item.isVideo(),
            volumeName = item.volumeName
        )

    fun report(result: MediaOperations.BatchResult) {
        val msg = when (result.status) {
            MediaOperations.BatchResult.Status.SUCCESS ->
                result.message ?: "Done (${result.successCount})"
            MediaOperations.BatchResult.Status.PARTIAL ->
                result.message
                    ?: "Partial: ${result.successCount} ok, ${result.failureCount} failed"
            MediaOperations.BatchResult.Status.PERMISSION_REQUIRED ->
                result.message ?: "Folder access required"
            MediaOperations.BatchResult.Status.UNSUPPORTED ->
                result.message ?: "Not supported for this file"
            MediaOperations.BatchResult.Status.CANCELLED ->
                result.message ?: "Cancelled"
            MediaOperations.BatchResult.Status.FAILURE ->
                result.message
                    ?: result.failures.firstOrNull()?.reason
                    ?: "Operation failed"
        }
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        if (result.successCount > 0) onRefreshNeeded()
    }

    fun rename(item: MediaItems, newName: String, onDone: (MediaOperations.BatchResult) -> Unit = {}) {
        scope.launch {
            val result = ops.rename(targetFrom(item), newName)
            withContext(Dispatchers.Main) {
                report(result)
                onDone(result)
            }
        }
    }

    fun copyToPath(items: List<MediaItems>, destRelativePath: String) {
        if (items.isEmpty()) return
        scope.launch {
            val result = ops.copyToRelativePath(items.map { targetFrom(it) }, destRelativePath)
            withContext(Dispatchers.Main) { report(result) }
        }
    }

    fun moveToPath(items: List<MediaItems>, destRelativePath: String) {
        if (items.isEmpty()) return
        scope.launch {
            val result = ops.moveToRelativePath(items.map { targetFrom(it) }, destRelativePath)
            withContext(Dispatchers.Main) { report(result) }
        }
    }

    fun copyToSaf(items: List<MediaItems>, destDirUri: Uri) {
        if (items.isEmpty()) return
        scope.launch {
            val result = ops.copyToSafFolder(items.map { targetFrom(it) }, destDirUri)
            withContext(Dispatchers.Main) { report(result) }
        }
    }

    fun createFolder(parentDirUri: Uri, name: String) {
        scope.launch {
            val result = ops.createSafFolder(parentDirUri, name)
            withContext(Dispatchers.Main) { report(result) }
        }
    }

    /** Confirm then copy current item into Pictures/PIKX/. */
    fun promptCopyToPikx(item: MediaItems) {
        AlertDialog.Builder(context)
            .setTitle("Copy")
            .setMessage("Copy ${item.name} to Pictures/PIKX/?")
            .setPositiveButton("Copy") { _, _ -> copyToPath(listOf(item), "Pictures/PIKX/") }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun promptRename(item: MediaItems, onRenamed: (newName: String, newUri: android.net.Uri?) -> Unit = { _, _ -> }) {
        val input = android.widget.EditText(context).apply {
            setText(item.name)
            setSelection(item.name.substringBeforeLast('.').length.coerceAtMost(item.name.length))
        }
        AlertDialog.Builder(context)
            .setTitle("Rename")
            .setView(input)
            .setPositiveButton("Rename") { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty()
                if (name.isEmpty()) {
                    Toast.makeText(context, "Name is empty", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                rename(item, name) { result ->
                    if (result.isFullSuccess) {
                        val newUri = result.succeeded.firstOrNull()?.uri
                        onRenamed(name, newUri)
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun promptMoveToPikx(item: MediaItems) {
        AlertDialog.Builder(context)
            .setTitle("Move")
            .setMessage("Move ${item.name} to Pictures/PIKX/?\nThe original will be removed after a successful copy.")
            .setPositiveButton("Move") { _, _ -> moveToPath(listOf(item), "Pictures/PIKX/") }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
