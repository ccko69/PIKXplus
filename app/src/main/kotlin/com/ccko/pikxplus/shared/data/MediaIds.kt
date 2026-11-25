package com.ccko.pikxplus.shared.data

/**
 * Stable identity helpers for albums and media.
 *
 * MediaStore BUCKET_ID alone is not universal: same-named folders on different
 * volumes (or after MediaStore re-indexing) can collide. Prefer volume +
 * normalized relative path when available, falling back to bucket id.
 */
object MediaIds {

    private const val ALL_MEDIA_ID = "all_media"

    /** True for the synthetic "All Media" album. */
    fun isAllMedia(id: String?): Boolean = id == ALL_MEDIA_ID

    /**
     * Build a stable album key.
     * Format when path is known:  "{volume}|{normalizedRelativePath}"
     * Fallback:                   "bucket:{bucketId}"
     * Synthetic:                  "all_media"
     */
    fun albumId(
        bucketId: String?,
        relativePath: String?,
        volumeName: String?,
        isAllMedia: Boolean = false
    ): String {
        if (isAllMedia) return ALL_MEDIA_ID

        val path = normalizeRelativePath(relativePath)
        val volume = volumeName?.takeIf { it.isNotBlank() } ?: "external_primary"

        return if (!path.isNullOrBlank()) {
            "$volume|$path"
        } else if (!bucketId.isNullOrBlank()) {
            "bucket:$bucketId"
        } else {
            "unknown"
        }
    }

    /**
     * Normalize MediaStore RELATIVE_PATH so keys stay stable.
     * - null/blank → null
     * - ensure trailing slash for directory identity
     * - collapse duplicate separators
     */
    fun normalizeRelativePath(path: String?): String? {
        if (path.isNullOrBlank()) return null
        var p = path.trim().replace('\\', '/')
        while (p.contains("//")) p = p.replace("//", "/")
        if (!p.endsWith("/")) p = "$p/"
        if (p.startsWith("/")) p = p.removePrefix("/")
        return p
    }

    /**
     * Stable media item key for lists/selection (not for ContentResolver).
     * Prefer MediaStore _ID + volume so the same file on different volumes
     * never collapses into one row.
     */
    fun mediaKey(mediaStoreId: String, volumeName: String?): String {
        val volume = volumeName?.takeIf { it.isNotBlank() } ?: "external_primary"
        return "$volume:$mediaStoreId"
    }
}
