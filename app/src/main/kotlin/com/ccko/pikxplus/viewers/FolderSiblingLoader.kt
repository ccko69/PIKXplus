package com.ccko.pikxplus.viewers
import android.content.ContentResolver
import android.net.Uri
import com.ccko.pikxplus.shared.data.MSRepo
import com.ccko.pikxplus.shared.data.MediaCursor
import com.ccko.pikxplus.shared.data.MediaItems
import com.ccko.pikxplus.shared.data.PagedSort
import com.ccko.pikxplus.shared.data.lastPagedCursor
import com.ccko.pikxplus.shared.utils.Constants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
/**
 * Resolves a single opened URI into a folder-scoped media list so the viewer
 * can swipe next/previous without returning to the third-party app (Phase 3).
 *
 * Strategy:
 *  1. Build [MediaItems] for the opened URI immediately.
 *  2. If MediaStore reports a relative path / bucket, load that folder via [MSRepo]
 *     (first page + total count) and locate the opened item's index.
 *  3. If MediaStore lookup fails (plain file provider, SAF without MediaStore
 *     row), return a single-item session so the file still opens.
 */
object FolderSiblingLoader {
  data class Session(
    val items: List<MediaItems>,
    val startIndex: Int,
    val albumId: String?,
    val albumName: String?,
    val folderName: String?,
    val totalCount: Int,
    val hasMore: Boolean,
    /** Last row read from MediaStore, in [sort] order; later pages continue after it. */
    val cursor: MediaCursor?,
    val sort: PagedSort
  )
  suspend fun load(
    resolver: ContentResolver,
    repo: MSRepo,
    uri: Uri,
    imagesOnly: Boolean
  ): Session = withContext(Dispatchers.IO) {
    val sort = PagedSort.DEFAULT
    val seed = MediaItems.fromUri(uri, resolver)
    ?: return@withContext Session(
      items = emptyList(),
      startIndex = 0,
      albumId = null,
      albumName = null,
      folderName = null,
      totalCount = 0,
      hasMore = false,
      cursor = null,
      sort = sort
    )
    val folder = seed.relativePath
    val albumName = seed.bucketName
    val albumId = seed.bucketId?.let { b ->
      // Prefer stable volume|path when available
      val vol = seed.volumeName
      val path = folder
      if (!vol.isNullOrBlank() && !path.isNullOrBlank()) {
        com.ccko.pikxplus.shared.data.MediaIds.albumId(b, path, vol)
      } else b
    }
    if (folder.isNullOrBlank() && albumName.isNullOrBlank()) {
      return@withContext Session(
        items = listOf(seed),
        startIndex = 0,
        albumId = albumId,
        albumName = albumName,
        folderName = folder,
        totalCount = 1,
        hasMore = false,
        cursor = null,
        sort = sort
      )
    }
    val total = try {
      repo.loadMediaCount(albumId, albumName, folder)
    } catch (_: Exception) {
      1
    }
    val firstPage = try {
      repo.loadMediaForAlbum(
        albumId = albumId,
        albumName = albumName,
        folderName = folder,
        limit = Constants.BATCH_SIZE.coerceAtLeast(50),
        sort = sort,
        cursor = null
      )
    } catch (_: Exception) {
      emptyList()
    }
    // Prefer MediaStore siblings; ensure the opened URI is present
    var items = firstPage
    if (items.none { it.uri == seed.uri || it.id == seed.id }) {
      items = listOf(seed) + items
    }
    // Optional type filter for dedicated image vs video activities
    if (imagesOnly) {
      items = items.filter { !it.isVideo() }
    } else {
      // Video activity: keep videos first but allow mixed folder swipe of videos only
      val videos = items.filter { it.isVideo() }
      if (videos.isNotEmpty()) items = videos
    }
    if (items.isEmpty()) items = listOf(seed)
    val startIndex = items.indexOfFirst {
      it.uri == seed.uri || it.id == seed.id || it.uri.toString() == uri.toString()
    }.coerceAtLeast(0)
    Session(
      items = items,
      startIndex = startIndex,
      albumId = albumId,
      albumName = albumName,
      folderName = folder,
      totalCount = total.coerceAtLeast(items.size),
      hasMore = items.size < total,
      // Based on the rows actually read, not the type-filtered view of them.
      cursor = lastPagedCursor(firstPage, sort),
      sort = sort
    )
  }
}
