package com.ccko.pikxplus.shared.data

import android.net.Uri
import android.os.Parcelable
import java.util.Locale
import kotlinx.parcelize.Parcelize

import android.provider.MediaStore
import android.content.ContentResolver

@Parcelize
data class MediaItems(
        val id: String,
        val name: String,
        val dateModified: Long,
        val size: Long,
        val uri: Uri,
        val type: MediaType,
        val mimeType: String,
        val width: Int,
        val height: Int,
        val duration: Long = 0,
        val bucketId: String? = null,
        val bucketName: String? = null,
        val relativePath: String? = null,
        val volumeName: String? = null
) : Parcelable {

  enum class MediaType {
    IMAGE, VIDEO, ANIMATED
  }
  val isOnSdCard: Boolean
    get() = volumeName != null && volumeName != "external_primary"

  /**
   * Stable cross-volume identity for selection, diffing, and bookmarks.
   * Do not use adapter position as identity.
   */
  val stableKey: String
    get() = MediaIds.mediaKey(id, volumeName)

  fun isVideo(): Boolean = type == MediaType.VIDEO
  fun isAnimated(): Boolean = type == MediaType.ANIMATED
  fun isStaticImage(): Boolean = type == MediaType.IMAGE

  fun getFormattedDuration(): String {
    if (!isVideo() || duration <= 0) return ""
    val totalSeconds = duration / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
      String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
    } else {
      String.format(Locale.getDefault(), "%d:%02d", minutes, seconds)
    }
  }
  fun getFormattedDimensions(): String {
    return if (width > 0 && height > 0) "${width}x${height}" else ""
  }
  companion object {
    fun createImage(
            id: String,
            name: String,
            dateModified: Long,
            size: Long,
            uri: Uri,
            mimeType: String,
            width: Int,
            height: Int,
            bucketId: String? = null,
            bucketName: String? = null,
            relativePath: String? = null,
            volumeName: String? = null
    ): MediaItems {
      return MediaItems(
              id = id,
              name = name,
              dateModified = dateModified,
              size = size,
              uri = uri,
              type = MediaType.IMAGE,
              mimeType = mimeType,
              width = width,
              height = height,
              duration = 0,
              bucketId = bucketId,
              bucketName = bucketName,
              relativePath = relativePath,
              volumeName = volumeName
      )
    }
    fun createVideo(
            id: String,
            name: String,
            dateModified: Long,
            size: Long,
            uri: Uri,
            mimeType: String,
            width: Int,
            height: Int,
            duration: Long,
            bucketId: String? = null,
            bucketName: String? = null,
            relativePath: String? = null,
            volumeName: String? = null
    ): MediaItems {
      return MediaItems(
              id = id,
              name = name,
              dateModified = dateModified,
              size = size,
              uri = uri,
              type = MediaType.VIDEO,
              mimeType = mimeType,
              width = width,
              height = height,
              duration = duration,
              bucketId = bucketId,
              bucketName = bucketName,
              relativePath = relativePath,
              volumeName = volumeName
      )
    }
        /**
     * Builds a single MediaItems from a content URI.
     * Safe fallback when the URI doesn’t belong to a known album bucket.
     */
    /**
     * Builds a single MediaItems from a content/file URI.
     * Tolerates partial columns and non-MediaStore providers (file managers).
     * Always returns at least a minimal item when the URI is readable.
     */
    fun fromUri(uri: Uri, contentResolver: ContentResolver): MediaItems? {
        fun col(c: android.database.Cursor, name: String): Int =
            c.getColumnIndex(name)

        fun str(c: android.database.Cursor, name: String): String? {
            val i = col(c, name)
            return if (i >= 0 && !c.isNull(i)) c.getString(i) else null
        }
        fun lng(c: android.database.Cursor, name: String): Long {
            val i = col(c, name)
            return if (i >= 0 && !c.isNull(i)) c.getLong(i) else 0L
        }
        fun intv(c: android.database.Cursor, name: String): Int {
            val i = col(c, name)
            return if (i >= 0 && !c.isNull(i)) c.getInt(i) else 0
        }

        // 1) Prefer a MediaStore-style query with optional columns
        try {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val mimeType = str(cursor, MediaStore.MediaColumns.MIME_TYPE)
                        ?: contentResolver.getType(uri)
                        ?: "image/*"
                    val id = lng(cursor, MediaStore.MediaColumns._ID).let {
                        if (it != 0L) it.toString() else uri.toString().hashCode().toString()
                    }
                    val name = str(cursor, MediaStore.MediaColumns.DISPLAY_NAME)
                        ?: uri.lastPathSegment
                        ?: "media"
                    val dateModified = lng(cursor, MediaStore.MediaColumns.DATE_MODIFIED)
                    val size = lng(cursor, MediaStore.MediaColumns.SIZE)
                    val width = intv(cursor, MediaStore.MediaColumns.WIDTH)
                    val height = intv(cursor, MediaStore.MediaColumns.HEIGHT)
                    val duration = if (mimeType.startsWith("video/"))
                        lng(cursor, MediaStore.MediaColumns.DURATION) else 0L
                    val bucketId = str(cursor, MediaStore.MediaColumns.BUCKET_ID)
                    val bucketName = str(cursor, MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                    val relativePath = str(cursor, MediaStore.MediaColumns.RELATIVE_PATH)
                    val volumeName = str(cursor, MediaStore.MediaColumns.VOLUME_NAME)

                    return if (mimeType.startsWith("video/")) {
                        createVideo(
                            id = id, name = name, dateModified = dateModified, size = size,
                            uri = uri, mimeType = mimeType, width = width, height = height,
                            duration = duration, bucketId = bucketId, bucketName = bucketName,
                            relativePath = relativePath, volumeName = volumeName
                        )
                    } else {
                        createImage(
                            id = id, name = name, dateModified = dateModified, size = size,
                            uri = uri, mimeType = mimeType, width = width, height = height,
                            bucketId = bucketId, bucketName = bucketName,
                            relativePath = relativePath, volumeName = volumeName
                        )
                    }
                }
            }
        } catch (_: Exception) { /* fall through to minimal item */ }

        // 2) Minimal fallback so external VIEW still opens something
        val mime = try { contentResolver.getType(uri) } catch (_: Exception) { null }
            ?: when {
                uri.toString().contains("video", true) -> "video/*"
                else -> "image/*"
            }
        val name = uri.lastPathSegment ?: "media"
        val id = uri.toString().hashCode().toString()
        return if (mime.startsWith("video/")) {
            createVideo(
                id = id, name = name, dateModified = 0L, size = 0L,
                uri = uri, mimeType = mime, width = 0, height = 0, duration = 0L
            )
        } else {
            createImage(
                id = id, name = name, dateModified = 0L, size = 0L,
                uri = uri, mimeType = mime, width = 0, height = 0
            )
        }
    }
    
  }
}