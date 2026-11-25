package com.ccko.pikxplus.shared.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Centralized media file operations (Phase 4).
 * UI must not implement delete/copy/move/rename itself — call into this layer.
 */
class MediaOperations(private val context: Context) {

    companion object {
        private const val TAG = "MediaOperations"
    }

    data class Target(
        val uri: Uri,
        val displayName: String,
        val mimeType: String? = null,
        val relativePath: String? = null,
        val isVideo: Boolean = false,
        val volumeName: String? = null
    )

    data class ItemFailure(
        val uri: Uri,
        val displayName: String,
        val reason: String
    )

    data class BatchResult(
        val status: Status,
        val succeeded: List<Target> = emptyList(),
        val failures: List<ItemFailure> = emptyList(),
        val message: String? = null,
        val permissionTreeHint: Uri? = null
    ) {
        val successCount: Int get() = succeeded.size
        val failureCount: Int get() = failures.size
        val isFullSuccess: Boolean get() = status == Status.SUCCESS && failures.isEmpty()
        val isPartial: Boolean get() = status == Status.PARTIAL

        enum class Status {
            SUCCESS, CANCELLED, PERMISSION_REQUIRED, UNSUPPORTED, PARTIAL, FAILURE
        }
    }

    // Back-compat for MediaDeletionHelper
    data class DeleteTarget(
        val uri: Uri,
        val displayName: String,
        val relativePath: String? = null,
        val volumeName: String? = null
    )
    data class OpResult(
        val succeeded: List<DeleteTarget>,
        val failed: List<DeleteTarget>
    ) {
        val successCount: Int get() = succeeded.size
        val failureCount: Int get() = failed.size
    }

    suspend fun deleteViaMediaStore(targets: List<DeleteTarget>): OpResult =
        withContext(Dispatchers.IO) {
            val succeeded = mutableListOf<DeleteTarget>()
            val failed = mutableListOf<DeleteTarget>()
            val resolver = context.contentResolver
            for (target in targets) {
                try {
                    // SAF document URIs must use DocumentsContract; MediaStore rows use
                    // ContentResolver.delete(). Do not mutate IS_PENDING before deletion.
                    val deleted = if (DocumentsContract.isDocumentUri(context, target.uri)) {
                        DocumentsContract.deleteDocument(resolver, target.uri)
                    } else {
                        resolver.delete(target.uri, null, null) > 0
                    }
                    if (deleted) succeeded += target
                    else {
                        Log.w(TAG, "Delete not permitted or item missing: ${target.displayName}")
                        failed += target
                    }
                } catch (e: SecurityException) {
                    Log.w(TAG, "Delete security: ${target.displayName}", e)
                    failed += target
                } catch (e: Exception) {
                    Log.e(TAG, "Delete failed: ${target.displayName}", e)
                    failed += target
                }
            }
            OpResult(succeeded = succeeded, failed = failed)
        }

    private data class SafEntry(
        val uri: Uri,
        val displayName: String,
        val parentPath: String?
    )

    suspend fun deleteViaSafTree(treeUri: Uri, targets: List<DeleteTarget>): OpResult =
        withContext(Dispatchers.IO) {
            if (targets.isEmpty()) return@withContext OpResult(emptyList(), emptyList())
            val rootDocId = try {
                DocumentsContract.getTreeDocumentId(treeUri)
            } catch (e: Exception) {
                Log.e(TAG, "Invalid tree URI", e)
                return@withContext OpResult(emptyList(), targets)
            }

            // For Android's external-storage provider, document IDs encode the path
            // (for example, primary:DCIM/Camera). Other providers may use opaque IDs;
            // in that case path-based deletion is intentionally refused.
            val rootPath = if (treeUri.authority == "com.android.externalstorage.documents") {
                rootDocId.substringAfter(':', missingDelimiterValue = "")
                    .takeIf { ':' in rootDocId }
                    ?.replace('\\', '/')
                    ?.trim('/')
            } else {
                null
            }
            val isExternalStorageTree =
                treeUri.authority == "com.android.externalstorage.documents"
            val entries = mutableListOf<SafEntry>()
            val visited = mutableSetOf<String>()
            val scanned = collectSafEntries(
                treeUri = treeUri,
                parentDocumentId = rootDocId,
                parentPath = rootPath,
                visited = visited,
                entries = entries
            )
            if (!scanned) {
                Log.w(TAG, "SAF tree scan incomplete; refusing name-based deletion")
                return@withContext OpResult(emptyList(), targets)
            }

            val succeeded = mutableListOf<DeleteTarget>()
            val failed = mutableListOf<DeleteTarget>()
            val remainingEntries = entries.toMutableList()
            val seenTargets = mutableSetOf<String>()
            for (target in targets) {
                if (!seenTargets.add(target.uri.toString())) continue
                // Never infer a volume from a filename or relative path. A path such as
                // DCIM/Camera can exist on both internal and removable storage.
                if (!isExternalStorageTree ||
                    !MediaOperationSafety.isSameSafVolume(target.volumeName, rootDocId)
                ) {
                    Log.w(TAG, "SAF volume cannot be verified for ${target.displayName}")
                    failed += target
                    continue
                }
                val match = MediaOperationSafety.findUniqueSafCandidate(
                    targetDisplayName = target.displayName,
                    targetRelativePath = target.relativePath,
                    candidates = remainingEntries,
                    displayName = { it.displayName },
                    parentPath = { it.parentPath }
                )
                if (match == null) {
                    Log.w(TAG, "No unique SAF match for ${target.displayName} (${target.relativePath})")
                    failed += target
                    continue
                }
                try {
                    if (DocumentsContract.deleteDocument(context.contentResolver, match.uri)) {
                        succeeded += target
                        remainingEntries.remove(match)
                    } else {
                        failed += target
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "SAF delete failed for ${target.displayName}", e)
                    failed += target
                }
            }
            val processed = succeeded.map { it.uri.toString() }.toSet()
            failed += targets.filter { it.uri.toString() !in processed && it !in failed }
            OpResult(succeeded = succeeded, failed = failed)
        }

    suspend fun delete(targets: List<Target>): BatchResult = withContext(Dispatchers.IO) {
        if (targets.isEmpty()) {
            return@withContext BatchResult(BatchResult.Status.CANCELLED, message = "Nothing to delete")
        }
        val deleteTargets = targets.map {
            DeleteTarget(it.uri, it.displayName, it.relativePath, it.volumeName)
        }
        val ms = deleteViaMediaStore(deleteTargets)
        val succeeded = targets.filter { t -> ms.succeeded.any { it.uri == t.uri } }
        if (ms.failed.isEmpty()) {
            return@withContext BatchResult(BatchResult.Status.SUCCESS, succeeded = succeeded)
        }
        val failed = ms.failed.map {
            ItemFailure(it.uri, it.displayName, "Needs folder access or delete not permitted")
        }
        BatchResult(
            status = if (succeeded.isEmpty()) BatchResult.Status.PERMISSION_REQUIRED
            else BatchResult.Status.PARTIAL,
            succeeded = succeeded,
            failures = failed,
            message = if (succeeded.isEmpty()) "Folder access required to delete remaining items"
            else "Deleted ${succeeded.size}, ${failed.size} need folder access"
        )
    }

    suspend fun rename(target: Target, newDisplayName: String): BatchResult =
        withContext(Dispatchers.IO) {
            val trimmed = newDisplayName.trim()
            if (trimmed.isEmpty()) {
                return@withContext BatchResult(
                    BatchResult.Status.FAILURE,
                    failures = listOf(ItemFailure(target.uri, target.displayName, "Name is empty")),
                    message = "Name is empty"
                )
            }
            if (trimmed == target.displayName) {
                return@withContext BatchResult(
                    BatchResult.Status.SUCCESS,
                    succeeded = listOf(target),
                    message = "Unchanged"
                )
            }
            try {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, trimmed)
                }
                val rows = context.contentResolver.update(target.uri, values, null, null)
                if (rows > 0) {
                    return@withContext BatchResult(
                        BatchResult.Status.SUCCESS,
                        succeeded = listOf(target.copy(displayName = trimmed)),
                        message = "Renamed"
                    )
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "MediaStore rename security: ${target.displayName}", e)
            } catch (e: Exception) {
                Log.w(TAG, "MediaStore rename failed: ${target.displayName}", e)
            }
            try {
                val renamed = DocumentsContract.renameDocument(
                    context.contentResolver, target.uri, trimmed
                )
                if (renamed != null) {
                    return@withContext BatchResult(
                        BatchResult.Status.SUCCESS,
                        succeeded = listOf(target.copy(uri = renamed, displayName = trimmed)),
                        message = "Renamed"
                    )
                }
            } catch (e: SecurityException) {
                return@withContext BatchResult(
                    BatchResult.Status.PERMISSION_REQUIRED,
                    failures = listOf(ItemFailure(target.uri, target.displayName, "Permission required")),
                    message = "Folder access required to rename"
                )
            } catch (e: UnsupportedOperationException) {
                return@withContext BatchResult(
                    BatchResult.Status.UNSUPPORTED,
                    failures = listOf(ItemFailure(target.uri, target.displayName, "Unsupported")),
                    message = "Rename not supported for this file"
                )
            } catch (e: Exception) {
                Log.e(TAG, "SAF rename failed", e)
            }
            BatchResult(
                BatchResult.Status.FAILURE,
                failures = listOf(ItemFailure(target.uri, target.displayName, "Could not rename")),
                message = "Could not rename file"
            )
        }

    private data class CopyBatch(
        val copies: List<MediaOperationSafety.CopyAssociation<Target, Target>>,
        val failures: List<ItemFailure>
    )

    suspend fun copyToRelativePath(
        targets: List<Target>,
        destRelativePath: String
    ): BatchResult = withContext(Dispatchers.IO) {
        if (targets.isEmpty()) {
            return@withContext BatchResult(BatchResult.Status.CANCELLED, message = "Nothing to copy")
        }
        val batch = copyTargetsToRelativePath(targets, normalizeRelativePath(destRelativePath))
        batchFrom(batch.copies.map { it.destination }, batch.failures, "Copied")
    }

    /** Caller must be on Dispatchers.IO. Keeps each copied item paired with its exact source. */
    private fun copyTargetsToRelativePath(targets: List<Target>, path: String): CopyBatch {
        val copies = mutableListOf<MediaOperationSafety.CopyAssociation<Target, Target>>()
        val failures = mutableListOf<ItemFailure>()
        for (target in targets) {
            try {
                val newUri = copyOneToMediaStore(target, path)
                if (newUri != null) {
                    copies += MediaOperationSafety.CopyAssociation(
                        source = target,
                        destination = target.copy(
                            uri = newUri,
                            relativePath = path,
                            volumeName = MediaStore.VOLUME_EXTERNAL_PRIMARY
                        )
                    )
                } else {
                    failures += ItemFailure(target.uri, target.displayName, "Copy returned null")
                }
            } catch (e: SecurityException) {
                failures += ItemFailure(target.uri, target.displayName, "Permission denied")
            } catch (e: Exception) {
                Log.e(TAG, "Copy failed: ${target.displayName}", e)
                failures += ItemFailure(target.uri, target.displayName, e.message ?: "Copy failed")
            }
        }
        return CopyBatch(copies, failures)
    }

    suspend fun copyToSafFolder(
        targets: List<Target>,
        destDirUri: Uri
    ): BatchResult = withContext(Dispatchers.IO) {
        if (targets.isEmpty()) {
            return@withContext BatchResult(BatchResult.Status.CANCELLED, message = "Nothing to copy")
        }
        val succeeded = mutableListOf<Target>()
        val failures = mutableListOf<ItemFailure>()
        for (target in targets) {
            var createdUri: Uri? = null
            try {
                val mime = target.mimeType
                    ?: context.contentResolver.getType(target.uri)
                    ?: "application/octet-stream"
                val name = target.displayName
                val destinationUri = DocumentsContract.createDocument(
                    context.contentResolver, destDirUri, mime, name
                ) ?: throw IOException("createDocument returned null")
                createdUri = destinationUri
                val input = context.contentResolver.openInputStream(target.uri)
                    ?: throw IOException("Cannot open input")
                input.use { source ->
                    val output = context.contentResolver.openOutputStream(destinationUri)
                        ?: throw IOException("Cannot open output")
                    output.use { destination -> source.copyTo(destination) }
                }
                succeeded += target.copy(
                    uri = destinationUri,
                    displayName = name,
                    relativePath = null,
                    volumeName = null
                )
            } catch (e: SecurityException) {
                createdUri?.let(::deletePartialSafDocument)
                failures += ItemFailure(target.uri, target.displayName, "Permission denied")
            } catch (e: Exception) {
                createdUri?.let(::deletePartialSafDocument)
                Log.e(TAG, "SAF copy failed: ${target.displayName}", e)
                failures += ItemFailure(target.uri, target.displayName, e.message ?: "Copy failed")
            }
        }
        batchFrom(succeeded, failures, "Copied")
    }

    suspend fun moveToRelativePath(
        targets: List<Target>,
        destRelativePath: String
    ): BatchResult = withContext(Dispatchers.IO) {
        if (targets.isEmpty()) {
            return@withContext BatchResult(BatchResult.Status.CANCELLED, message = "Nothing to move")
        }
        val copyBatch = copyTargetsToRelativePath(targets, normalizeRelativePath(destRelativePath))
        if (copyBatch.copies.isEmpty()) {
            return@withContext batchFrom(emptyList(), copyBatch.failures, "Moved")
        }
        val deleteTargets = copyBatch.copies.map { association ->
            val source = association.source
            DeleteTarget(source.uri, source.displayName, source.relativePath, source.volumeName)
        }
        val deleteResult = deleteViaMediaStore(deleteTargets)
        val deletedSourceKeys = deleteResult.succeeded.map { it.uri.toString() }.toSet()
        val movedCopies = MediaOperationSafety.destinationsWithDeletedSources(
            copies = copyBatch.copies,
            deletedSourceKeys = deletedSourceKeys,
            sourceKey = { it.uri.toString()
            // sourceKey = { it.source.uri.toString()
        }
        )
        val deletedKeys = deletedSourceKeys
        val moveFailures = buildList {
            addAll(copyBatch.failures)
            copyBatch.copies.forEach { association ->
                if (association.source.uri.toString() !in deletedKeys) {
                    add(
                        ItemFailure(
                            association.source.uri,
                            association.source.displayName,
                            "Copied but could not remove original"
                        )
                    )
                }
            }
        }

        when {
            moveFailures.isEmpty() -> BatchResult(
                BatchResult.Status.SUCCESS,
                succeeded = movedCopies,
                message = "Moved ${movedCopies.size}"
            )
            movedCopies.isNotEmpty() -> BatchResult(
                BatchResult.Status.PARTIAL,
                succeeded = movedCopies,
                failures = moveFailures,
                message = "Moved ${movedCopies.size}, ${moveFailures.size} incomplete"
            )
            copyBatch.copies.isNotEmpty() -> BatchResult(
                BatchResult.Status.PARTIAL,
                failures = moveFailures,
                message = "Copied ${copyBatch.copies.size}, but could not remove the originals"
            )
            else -> BatchResult(
                BatchResult.Status.FAILURE,
                failures = moveFailures,
                message = "Move failed"
            )
        }
    }

    suspend fun createSafFolder(parentDirUri: Uri, folderName: String): BatchResult =
        withContext(Dispatchers.IO) {
            val name = folderName.trim()
            if (name.isEmpty()) {
                return@withContext BatchResult(BatchResult.Status.FAILURE, message = "Folder name is empty")
            }
            try {
                val created = DocumentsContract.createDocument(
                    context.contentResolver,
                    parentDirUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    name
                )
                if (created != null) {
                    BatchResult(
                        BatchResult.Status.SUCCESS,
                        message = "Folder created",
                        succeeded = listOf(
                            Target(
                                uri = created,
                                displayName = name,
                                mimeType = DocumentsContract.Document.MIME_TYPE_DIR
                            )
                        )
                    )
                } else {
                    BatchResult(BatchResult.Status.FAILURE, message = "Could not create folder")
                }
            } catch (e: SecurityException) {
                BatchResult(BatchResult.Status.PERMISSION_REQUIRED, message = "Folder access required")
            } catch (e: Exception) {
                Log.e(TAG, "createSafFolder failed", e)
                BatchResult(BatchResult.Status.FAILURE, message = e.message ?: "Could not create folder")
            }
        }

    fun ensureMediaStoreRelativePath(relativePath: String): String = normalizeRelativePath(relativePath)

    fun isTreeUriValid(treeUri: Uri): Boolean {
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            context.contentResolver.query(
                children,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                null, null, null
            )?.use { true } ?: false
        } catch (e: Exception) {
            false
        }
    }

    private fun batchFrom(
        succeeded: List<Target>,
        failures: List<ItemFailure>,
        verb: String
    ): BatchResult = when {
        failures.isEmpty() -> BatchResult(
            BatchResult.Status.SUCCESS, succeeded = succeeded, message = "$verb ${succeeded.size}"
        )
        succeeded.isEmpty() -> BatchResult(
            BatchResult.Status.FAILURE, failures = failures, message = "$verb failed"
        )
        else -> BatchResult(
            BatchResult.Status.PARTIAL,
            succeeded = succeeded,
            failures = failures,
            message = "$verb ${succeeded.size}, ${failures.size} failed"
        )
    }

    private fun normalizeRelativePath(path: String): String {
        var p = path.trim().replace('\\', '/')
        while (p.startsWith("/")) p = p.removePrefix("/")
        if (p.isNotEmpty() && !p.endsWith("/")) p += "/"
        return p
    }

    private fun copyOneToMediaStore(target: Target, destRelativePath: String): Uri? {
        val resolver = context.contentResolver
        val mime = target.mimeType
            ?: resolver.getType(target.uri)
            ?: guessMime(target.displayName)
            ?: "application/octet-stream"
        val isVideo = target.isVideo || mime.startsWith("video/")
        val collection = if (isVideo) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, target.displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, destRelativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val outUri = resolver.insert(collection, values) ?: return null
        try {
            resolver.openInputStream(target.uri)?.use { input ->
                resolver.openOutputStream(outUri)?.use { output ->
                    input.copyTo(output)
                } ?: throw IOException("Cannot open output stream")
            } ?: throw IOException("Cannot open input stream")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(outUri, done, null, null)
            }
            return outUri
        } catch (e: Exception) {
            try { resolver.delete(outUri, null, null) } catch (_: Exception) { }
            throw e
        }
    }

    private fun guessMime(name: String): String? {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty()) return null
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
    }

    private fun deletePartialSafDocument(uri: Uri) {
        try {
            DocumentsContract.deleteDocument(context.contentResolver, uri)
        } catch (e: Exception) {
            Log.w(TAG, "Could not clean up partial SAF copy: $uri", e)
        }
    }

    /** Returns false if any subtree could not be enumerated; callers then delete nothing. */
    private fun collectSafEntries(
        treeUri: Uri,
        parentDocumentId: String,
        parentPath: String?,
        visited: MutableSet<String>,
        entries: MutableList<SafEntry>
    ): Boolean {
        if (!visited.add(parentDocumentId)) return true
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocumentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val cursor = try {
            context.contentResolver.query(childrenUri, projection, null, null, null)
        } catch (e: Exception) {
            Log.w(TAG, "SAF child query failed for $parentDocumentId", e)
            return false
        } ?: return false

        cursor.use { c ->
            val idColumn = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameColumn = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeColumn = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            if (idColumn < 0 || nameColumn < 0 || mimeColumn < 0) return false

            while (c.moveToNext()) {
                val documentId = c.getString(idColumn) ?: continue
                val displayName = c.getString(nameColumn) ?: continue
                val mimeType = c.getString(mimeColumn)
                if (DocumentsContract.Document.MIME_TYPE_DIR == mimeType) {
                    val childPath = parentPath?.let { joinPath(it, displayName) }
                    if (!collectSafEntries(treeUri, documentId, childPath, visited, entries)) {
                        return false
                    }
                } else {
                    entries += SafEntry(
                        uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId),
                        displayName = displayName,
                        parentPath = parentPath
                    )
                }
            }
        }
        return true
    }

    private fun joinPath(parent: String, child: String): String =
        listOf(parent.trim('/'), child.trim('/')).filter { it.isNotBlank() }.joinToString("/")

}
