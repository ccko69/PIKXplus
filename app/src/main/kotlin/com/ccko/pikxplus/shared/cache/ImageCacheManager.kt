package com.ccko.pikxplus.shared.cache

import android.content.Context
import androidx.annotation.MainThread
import coil.Coil
import coil.annotation.ExperimentalCoilApi
import com.bumptech.glide.Glide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Clears image-loader caches without touching user media or app preferences. */
class ImageCacheManager(context: Context) {
    private val appContext = context.applicationContext

    /** Glide and Coil disk-cache operations are blocking and must run off the main thread. */
    @OptIn(ExperimentalCoilApi::class)
    suspend fun clearDiskCaches() = withContext(Dispatchers.IO) {
        var firstFailure: Throwable? = null

        try {
            Glide.get(appContext).clearDiskCache()
        } catch (error: Exception) {
            firstFailure = error
        }

        try {
            Coil.imageLoader(appContext).diskCache?.clear()
        } catch (error: Exception) {
            if (firstFailure == null) firstFailure = error
        }

        firstFailure?.let { throw IllegalStateException("Unable to clear all image disk caches", it) }
    }

    /** Glide requires memory-cache clearing on the main thread. */
    @MainThread
    fun clearMemoryCaches() {
        var firstFailure: Throwable? = null

        try {
            Glide.get(appContext).clearMemory()
        } catch (error: Exception) {
            firstFailure = error
        }

        try {
            Coil.imageLoader(appContext).memoryCache?.clear()
        } catch (error: Exception) {
            if (firstFailure == null) firstFailure = error
        }

        firstFailure?.let { throw IllegalStateException("Unable to clear all image memory caches", it) }
    }
}
