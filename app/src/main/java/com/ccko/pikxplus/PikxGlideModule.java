package com.ccko.pikxplus;

import android.content.Context;
import androidx.annotation.NonNull;
import com.bumptech.glide.GlideBuilder;
import com.bumptech.glide.Glide;
import com.bumptech.glide.annotation.GlideModule;
import com.bumptech.glide.load.engine.cache.DiskLruCacheFactory;
import com.bumptech.glide.module.AppGlideModule;
import com.ccko.pikxplus.shared.cache.ThumbnailCachePolicy;
import java.io.File;
/** Configures Glide's persistent thumbnail cache. */
@GlideModule
public final class PikxGlideModule extends AppGlideModule {
  @Override
  public void applyOptions(@NonNull Context context, @NonNull GlideBuilder builder) {
    File cacheDirectory = ThumbnailCachePolicy.INSTANCE
      .directoryUnder(context.getNoBackupFilesDir());
    builder
      .setDiskCache(
        new DiskLruCacheFactory(cacheDirectory.getAbsolutePath(),
          (int) ThumbnailCachePolicy.MAX_DISK_CACHE_BYTES));
  }
  @Override
  public boolean isManifestParsingEnabled() {
    return false;
  }
}
