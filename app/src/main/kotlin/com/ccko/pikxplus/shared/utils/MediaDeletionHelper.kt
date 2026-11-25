@file:Suppress("kt.usePropertyAccess")
package com.ccko.pikxplus.shared.utils
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.appcompat.app.AlertDialog
import androidx.preference.PreferenceManager
import com.ccko.pikxplus.shared.data.MediaOperations
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
/**
 * UI-facing deletion coordinator.
 *
 * Tries MediaStore first via [MediaOperations], then falls back to a persisted SAF tree (or
 * launches the folder picker). Does not perform storage I/O itself.
 */
data class MediaItemz(
  val uri: Uri,
  val displayName: String,
  val relativePath: String? = null,
  val volumeName: String? = null
)
class MediaDeletionHelper(
  private val context: Context,
  private val treePickerLauncher: ActivityResultLauncher<Uri?>,
  private val onAllDeletionsComplete: (deletedCount: Int, failedCount: Int) -> Unit,
  private val scope: CoroutineScope
) {
  private val prefs: SharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
  private val ops = MediaOperations(context)
  private var pendingSafItems: List<MediaItemz> = emptyList()
  private var pendingDeletedCount = 0
  /** Delete a list of media items. MediaStore first; SAF for the rest. */
  fun deleteItems(items: List<MediaItemz>) {
    if (items.isEmpty()) return
    scope.launch {
      val targets = items.map { MediaOperations.DeleteTarget(it.uri, it.displayName, it.relativePath, it.volumeName) }
      val mediaStoreResult = ops.deleteViaMediaStore(targets)
      if (mediaStoreResult.failed.isEmpty()) {
        withContext(Dispatchers.Main) { onAllDeletionsComplete(mediaStoreResult.successCount, 0) }
        return@launch
      }
      val failedAsItemz = mediaStoreResult.failed.map { MediaItemz(it.uri, it.displayName, it.relativePath, it.volumeName) }
      val cachedTreeUri = prefs.getString("saf_tree_uri", null)?.let { Uri.parse(it) }
      if (cachedTreeUri != null && ops.isTreeUriValid(cachedTreeUri)) {
        val safResult = ops.deleteViaSafTree(cachedTreeUri, mediaStoreResult.failed)
        val totalDeleted = mediaStoreResult.successCount + safResult.successCount
        val remaining = safResult.failed.map { MediaItemz(it.uri, it.displayName, it.relativePath, it.volumeName) }
        if (remaining.isEmpty()) {
          withContext(Dispatchers.Main) { onAllDeletionsComplete(totalDeleted, 0) }
        } else {
          pendingSafItems = remaining
          pendingDeletedCount = totalDeleted
          withContext(Dispatchers.Main) { showPickerDialog() }
        }
      } else {
        pendingSafItems = failedAsItemz
        pendingDeletedCount = mediaStoreResult.successCount
        withContext(Dispatchers.Main) { showPickerDialog() }
      }
    }
  }
  /** Handle the tree picker result from the fragment/activity. */
  fun handleTreePickerResult(treeUri: Uri?) {
    if (treeUri == null) {
      Toast.makeText(context, "Folder selection cancelled", Toast.LENGTH_SHORT).show()
      val failedCount = pendingSafItems.size
      pendingSafItems = emptyList()
      onAllDeletionsComplete(pendingDeletedCount, failedCount)
      return
    }
    prefs.edit().putString("saf_tree_uri", treeUri.toString()).apply()
    val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    try {
      context.contentResolver.takePersistableUriPermission(treeUri, takeFlags)
    } catch (e: SecurityException) {
      Toast.makeText(context, "Could not persist folder access", Toast.LENGTH_SHORT).show()
    }
    val pending = pendingSafItems
    scope.launch {
      val targets = pending.map { MediaOperations.DeleteTarget(it.uri, it.displayName, it.relativePath, it.volumeName) }
      val safResult = ops.deleteViaSafTree(treeUri, targets)
      val totalDeleted = pendingDeletedCount + safResult.successCount
      // val totalFailed = safResult.failCount
      val totalFailed = safResult.failureCount
      pendingSafItems = emptyList()
      withContext(Dispatchers.Main) { onAllDeletionsComplete(totalDeleted, totalFailed) }
    }
  }
  private fun showPickerDialog() {
    AlertDialog.Builder(context)
    .setTitle("Permission Required")
    .setMessage(
      "To delete this file, you need to grant access to the folder where it is stored.\n\n" +
      "Please navigate to that folder and tap \"Allow\"."
    )
    .setPositiveButton("Open folder picker") { _, _ -> treePickerLauncher.launch(null) }
    .setNegativeButton("Cancel") { _, _ ->
      val failedCount = pendingSafItems.size
      pendingSafItems = emptyList()
      onAllDeletionsComplete(pendingDeletedCount, failedCount)
    }
    .show()
  }
}
