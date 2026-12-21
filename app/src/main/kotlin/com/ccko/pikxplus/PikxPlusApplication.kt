package com.ccko.pikxplus
import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.decode.VideoFrameDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.bumptech.glide.Glide
import com.bumptech.glide.GlideBuilder
import com.bumptech.glide.load.engine.cache.DiskLruCacheFactory
import com.ccko.pikxplus.shared.cache.ThumbnailCachePolicy
/** App-wide initialization shared by the gallery and independently launched viewers. */
class PikxPlusApplication : Application(), ImageLoaderFactory {
  override fun onCreate() {
    super.onCreate()
    initGlideThumbnailCache()
  }
  /**
   * Points Glide's disk cache at the persistent, app-private thumbnail directory.
   *
   * This is done explicitly instead of relying only on the @GlideModule annotation
   * processor ([PikxGlideModule]). If a build pipeline does not run Glide's annotation
   * processor, no generated module exists and Glide silently falls back to its default
   * cache inside cacheDir, which the system's "Clear cache" action wipes. Calling
   * [Glide.init] here works with or without the generated module, and when it exists it
   * applies the very same settings again, so the two never disagree.
   */
  private fun initGlideThumbnailCache() {
    try {
      val directory = ThumbnailCachePolicy.directoryUnder(noBackupFilesDir)
      Glide.init(
        this,
        GlideBuilder().setDiskCache(
          DiskLruCacheFactory(directory.absolutePath, ThumbnailCachePolicy.MAX_DISK_CACHE_BYTES)
        )
      )
    } catch (_: Exception) {
      // Thumbnails still load; Glide just keeps its default (disposable) cache.
    }
  }
  override fun newImageLoader(): ImageLoader {
    return ImageLoader.Builder(this)
    .memoryCache {
      // Glide owns repeated grid thumbnails; Coil is primarily used by viewers.
      MemoryCache.Builder(this).maxSizePercent(0.20).build()
    }
    .diskCache {
      // This is an ordinary disposable cache. Persistent gallery thumbnails
      // are owned by Glide in noBackupFilesDir instead.
      DiskCache.Builder()
      .directory(cacheDir.resolve("coil_cache"))
      .maxSizeBytes(200L * 1024L * 1024L)
      .build()
    }
    .components {
      add(GifDecoder.Factory())
      if (android.os.Build.VERSION.SDK_INT >= 28) {
        add(ImageDecoderDecoder.Factory())
      }
      add(VideoFrameDecoder.Factory())
    }
    .respectCacheHeaders(false)
    .build()
  }
}
