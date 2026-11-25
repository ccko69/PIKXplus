package com.ccko.pikxplus.viewers.img

import com.ccko.pikxplus.shared.data.MediaItems
import com.ccko.pikxplus.shared.data.MediaBrowseFilter
/**
 * One-shot handoff of an in-app image session from Photos → ImageViewerActivity.
 * Avoids stuffing large parcelable lists through the Intent binder.
 * Consumed exactly once on the viewer activity's first composition.
 */
object ImgSessionHandoff {
  data class Payload(
    val media: List<MediaItems>,
    val initialIndex: Int,
    val albumId: String?,
    val albumName: String?,
    val folderName: String?,
    val totalCount: Int,
    val hasMore: Boolean,
    val beforeDateModified: Long?,
    val beforeId: String?,
    val filter: MediaBrowseFilter?
  )
  @Volatile
  private var pending: Payload? = null

  fun place(
    media: List<MediaItems>,
    initialIndex: Int,
    albumId: String?,
    albumName: String?,
    folderName: String?,
    totalCount: Int,
    hasMore: Boolean,
    beforeDateModified: Long?,
    beforeId: String?,
    filter: MediaBrowseFilter?
  ) {
    pending = Payload(
      media = media,
      initialIndex = initialIndex,
      albumId = albumId,
      albumName = albumName,
      folderName = folderName,
      totalCount = totalCount,
      hasMore = hasMore,
      beforeDateModified = beforeDateModified,
      beforeId = beforeId,
      filter = filter
    )
  }
  fun clear() {
    pending = null
  }
  fun take(): Payload? {
    val p = pending
    pending = null
    return p
  }
}
