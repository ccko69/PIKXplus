package tools.tests

import com.ccko.pikxplus.shared.cache.ThumbnailCachePolicy
import java.io.File

fun main() {
    val failures = mutableListOf<String>()

    runTest("thumbnail cache is capped at 500 MiB", failures) {
        check(ThumbnailCachePolicy.MAX_DISK_CACHE_BYTES == 500L * 1024L * 1024L)
    }

    runTest("thumbnail cache uses a stable dedicated directory", failures) {
        check(ThumbnailCachePolicy.DIRECTORY_NAME == "glide_thumbnails")
        val noBackup = File("/sandbox/app/no_backup")
        check(ThumbnailCachePolicy.directoryUnder(noBackup) == File(noBackup, "glide_thumbnails"))
    }

    runTest("thumbnail directory is not the ordinary cache directory", failures) {
        val cacheDir = File("/sandbox/app/cache")
        val noBackupDir = File("/sandbox/app/no_backup")
        check(ThumbnailCachePolicy.directoryUnder(noBackupDir) != File(cacheDir, "glide_thumbnails"))
    }

    if (failures.isNotEmpty()) error(failures.joinToString("\n"))
    println("Thumbnail cache policy tests: 3 passed")
}

private inline fun runTest(name: String, failures: MutableList<String>, block: () -> Unit) {
    try {
        block()
    } catch (error: Throwable) {
        failures += "$name: ${error.message}"
    }
}
