package com.ccko.pikxplus

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.decode.VideoFrameDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache

/** App-wide initialization shared by the gallery and independently launched viewers. */
class PikxPlusApplication : Application(), ImageLoaderFactory {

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
