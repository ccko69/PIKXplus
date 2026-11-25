package com.ccko.pikxplus.viewers

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.ccko.pikxplus.shared.data.MediaItems
import com.ccko.pikxplus.viewers.img.ImageViewerActivity
import com.ccko.pikxplus.viewers.vid.VideoViewerActivity
/**
 * Shared extras / launch helpers for dedicated viewer activities (Phase 3).
 *
 * Viewers use [Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS] so they do not create
 * their own entry in the system Recents list. In-app opens also stay in the
 * caller's task; external VIEW intents may start a transient task that is
 * still excluded from Recents.
 */
object ViewerIntents {
  const val EXTRA_START_INDEX = "viewer_start_index"
  const val EXTRA_ALBUM_ID = "viewer_album_id"
  const val EXTRA_ALBUM_NAME = "viewer_album_name"
  const val EXTRA_FOLDER_NAME = "viewer_folder_name"
  const val EXTRA_TOTAL_COUNT = "viewer_total_count"
  const val EXTRA_HAS_MORE = "viewer_has_more"
  const val EXTRA_BEFORE_DATE = "viewer_before_date"
  const val EXTRA_BEFORE_ID = "viewer_before_id"
  /** When true, activity should resolve the URI and load folder siblings. */
  const val EXTRA_EXTERNAL_URI = "viewer_external_uri"

  fun imageIntent(context: Context): Intent =
    Intent(context, ImageViewerActivity::class.java).apply {
      addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
    }
  fun videoIntent(context: Context): Intent =
    Intent(context, VideoViewerActivity::class.java).apply {
      addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
    }
  /** In-app open: image session already prepared in [com.ccko.pikxplus.viewers.img.ImgVM]. */
  fun openImageSession(context: Context, startIndex: Int) {
    context.startActivity(
      imageIntent(context).putExtra(EXTRA_START_INDEX, startIndex)
    )
  }
  fun openVideoSession(context: Context, startIndex: Int) {
    context.startActivity(
      videoIntent(context).putExtra(EXTRA_START_INDEX, startIndex)
    )
  }
  /** External / single-item open by content URI. */
  fun openExternal(context: Context, uri: Uri, isVideo: Boolean) {
    val intent = (if (isVideo) videoIntent(context) else imageIntent(context)).apply {
      action = Intent.ACTION_VIEW
      data = uri
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      // Standalone task from a third-party app, still hidden from Recents
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
    }
    context.startActivity(intent)
  }
  fun isVideoMime(mime: String?): Boolean =
    mime?.startsWith("video/", ignoreCase = true) == true
}
