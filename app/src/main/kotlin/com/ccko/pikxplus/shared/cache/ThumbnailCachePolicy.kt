package com.ccko.pikxplus.shared.cache

import java.io.File

/** Policy for Glide's persistent, app-private thumbnail cache. */
object ThumbnailCachePolicy {
    const val DIRECTORY_NAME = "glide_thumbnails"
    const val MAX_DISK_CACHE_BYTES = 500L * 1024L * 1024L

    /**
     * Keep thumbnails outside Android's ordinary cache directory so the system's
     * "Clear cache" action does not remove them. App-data clearing/uninstall still
     * removes this app-private directory.
     */
    fun directoryUnder(noBackupFilesDir: File): File = File(noBackupFilesDir, DIRECTORY_NAME)
}
