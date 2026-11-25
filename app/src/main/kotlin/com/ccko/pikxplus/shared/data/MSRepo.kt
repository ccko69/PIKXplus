package com.ccko.pikxplus.shared.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.ContentResolver

/**
 * Repository for MediaStore queries.
 * All methods are suspend functions to run on IO dispatcher.
 *
 * GIFs are classified by MIME type. Animated WebP is inspected only when the
 * Animated/GIF Search filter is active, with results cached in app preferences.
 */
class MSRepo(private val context: Context) {

    companion object {
        private const val TAG = "MediaStoreRepository"
        private const val WEBP_CACHE_PREFS = "webp_cache"
    }

    private val webpAnimationCache by lazy {
        context.getSharedPreferences(WEBP_CACHE_PREFS, Context.MODE_PRIVATE)
    }
    // ===== ALBUM LOADING =====
    /**
     * Load all albums with separate photo and video counts.
     * Runs on IO dispatcher.
     */
    suspend fun loadAlbums(): List<AlbumInfo> = withContext(Dispatchers.IO) {
        val albumMap = LinkedHashMap<String, AlbumInfo>()
        loadImageAlbums(albumMap)
        loadVideoAlbums(albumMap)
        // Same leaf folder name under different parents (…/image/a vs …/pic/a)
        // → show "image/a" and "pic/a" so neither album disappears from the UI.
        disambiguateDuplicateAlbumNames(albumMap)

        val albums = mutableListOf<AlbumInfo>()
        var totalPhotos = 0
        var totalVideos = 0
        var latestThumbnail: Uri? = null

        for (album in albumMap.values) {
            totalPhotos += album.photoCount
            totalVideos += album.videoCount
            if (latestThumbnail == null) {
                latestThumbnail = album.thumbnailUri
            }
        }
        if (totalPhotos + totalVideos > 0 && latestThumbnail != null) {
            albums.add(
                AlbumInfo(
                    id = "all_media",
                    name = "All Media",
                    photoCount = totalPhotos,
                    videoCount = totalVideos,
                    thumbnailUri = latestThumbnail,
                    relativePath = null,
                    volumeName = "external_primary"
                )
            )
        }
        albums.addAll(albumMap.values)
        albums
    }

    /**
     * When two+ albums share the same bucket display name, prefix with the parent
     * folder from [AlbumInfo.relativePath] (e.g. image/a, pic/a).
     * If still colliding, widen to more path segments or append volume.
     */
    private fun disambiguateDuplicateAlbumNames(albumMap: MutableMap<String, AlbumInfo>) {
        fun pathSegments(rel: String?): List<String> =
            rel?.trim('/')
                ?.split('/')
                ?.map { it.trim() }
                ?.filter { it.isNotBlank() }
                .orEmpty()

        fun displayWithParents(segments: List<String>, leaf: String, depth: Int): String {
            if (segments.isEmpty()) return leaf
            val take = depth.coerceAtMost(segments.size)
            val parents = segments.takeLast(take).dropLast(1) // drop leaf if included
            // segments are path folders; leaf is bucket name which is usually last segment
            val prefix = segments.dropLast(1).takeLast(depth.coerceAtLeast(1))
            return if (prefix.isEmpty()) leaf else prefix.joinToString("/") + "/" + leaf
        }

        var depth = 1
        while (depth <= 4) {
            val groups = albumMap.values.groupBy { it.name.lowercase() }
            val collisions = groups.filter { it.value.size > 1 }
            if (collisions.isEmpty()) break
            for (group in collisions.values) {
                for (album in group) {
                    val segs = pathSegments(album.relativePath)
                    val leaf = album.name.substringAfterLast('/')
                    val newName = when {
                        segs.size >= 2 -> {
                            val parents = segs.dropLast(1).takeLast(depth)
                            (parents + leaf).joinToString("/")
                        }
                        !album.volumeName.isNullOrBlank() &&
                            album.volumeName != "external_primary" ->
                            "${album.volumeName}/$leaf"
                        else -> leaf
                    }
                    if (newName != album.name) {
                        albumMap[album.id] = album.copy(name = newName)
                    }
                }
            }
            depth++
        }
    }
    /**
     * Load image albums and populate the map.
     * Thumbnail is set once on first encounter (newest image, since query is DATE_TAKEN DESC).
     */
    private fun loadImageAlbums(albumMap: MutableMap<String, AlbumInfo>) {
        val projection = arrayOf(
            MediaStore.Images.Media.BUCKET_ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.RELATIVE_PATH,
            MediaStore.Images.Media.VOLUME_NAME
        )
        try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Images.Media.DATE_TAKEN} DESC"
            )?.use { cursor ->
                if (cursor.count == 0) return

                val bucketIdCol   = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_ID)
                val bucketNameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val idCol         = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val relPathCol    = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH)
                val volumeCol     = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.VOLUME_NAME)

                while (cursor.moveToNext()) {
                    val bucketId     = cursor.getString(bucketIdCol)
                    val bucketName   = cursor.getString(bucketNameCol)
                    val imageId      = cursor.getLong(idCol)
                    val relativePath = cursor.getString(relPathCol)
                    val volumeName   = cursor.getString(volumeCol)

                    val thumbnailUri = ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, imageId
                    )
                    // FIX: getOrPut only sets thumbnail on first encounter (newest image).
                    // it does NOT overwrite thumbnailUri afterward — that was making it the oldest.
                    val stableId = MediaIds.albumId(bucketId, relativePath, volumeName)
                    val album = albumMap.getOrPut(stableId) {
                        AlbumInfo(
                            id           = stableId,
                            name         = bucketName ?: "Unknown",
                            photoCount   = 0,
                            videoCount   = 0,
                            thumbnailUri = thumbnailUri,
                            relativePath = MediaIds.normalizeRelativePath(relativePath),
                            volumeName   = volumeName
                        )
                    }
                    album.photoCount++
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error loading image albums", e)
        }
    }
    /**
     * Load video albums and merge into existing map.
     * Thumbnail is only set for video-only albums (no photos).
     */
    private fun loadVideoAlbums(albumMap: MutableMap<String, AlbumInfo>) {
        val projection = arrayOf(
            MediaStore.Video.Media.BUCKET_ID,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.RELATIVE_PATH,
            MediaStore.Video.Media.VOLUME_NAME
        )
        try {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Video.Media.DATE_TAKEN} DESC"
            )?.use { cursor ->
                if (cursor.count == 0) return

                val bucketIdCol   = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_ID)
                val bucketNameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                val idCol         = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val relPathCol    = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.RELATIVE_PATH)
                val volumeCol     = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.VOLUME_NAME)

                while (cursor.moveToNext()) {
                    val bucketId     = cursor.getString(bucketIdCol)
                    val bucketName   = cursor.getString(bucketNameCol)
                    val videoId      = cursor.getLong(idCol)
                    val relativePath = cursor.getString(relPathCol)
                    val volumeName   = cursor.getString(volumeCol)

                    val thumbnailUri = ContentUris.withAppendedId(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI, videoId
                    )

                    val stableId = MediaIds.albumId(bucketId, relativePath, volumeName)
                    val album = albumMap.getOrPut(stableId) {
                        AlbumInfo(
                            id           = stableId,
                            name         = bucketName ?: "Unknown",
                            photoCount   = 0,
                            videoCount   = 0,
                            thumbnailUri = thumbnailUri, // Only used if no photos exist
                            relativePath = MediaIds.normalizeRelativePath(relativePath),
                            volumeName   = volumeName
                        )
                    }
                    album.videoCount++
                    // Keep photo thumbnail if photos exist; only set video thumbnail for video-only albums
                    if (album.photoCount == 0 && album.videoCount == 1) {
                        album.thumbnailUri = thumbnailUri // First (newest) video thumbnail
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error loading video albums", e)
        }
    }
    // ===== MEDIA COUNT =====
    /**
     * Get total media count for an album without loading all items.
     * Useful for showing "Loading X items..." progress.
     */
    suspend fun loadMediaCount(
        albumId: String?,
        albumName: String?,
        folderName: String?,
        filter: MediaBrowseFilter? = null
    ): Int = withContext(Dispatchers.IO) {
        val imageCount = if (filter?.type == MediaBrowseFilter.Type.ANIMATED) {
            countAnimatedImages(albumId, albumName, folderName, filter)
        } else {
            getImageCount(albumId, albumName, folderName, filter)
        }
        imageCount + getVideoCount(albumId, albumName, folderName, filter)
    }

    /** Exact GIF + animated-WebP count. Static WebP candidates are inspected and excluded. */
    private suspend fun countAnimatedImages(
        albumId: String?, albumName: String?, folderName: String?, filter: MediaBrowseFilter
    ): Int {
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.VOLUME_NAME,
            MediaStore.Images.Media.DATE_MODIFIED
        )
        val (selection, selectionArgs) = buildSelection(
            albumId, albumName, folderName, isVideo = false, filter = filter
        )
        var count = 0
        try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection, selection, selectionArgs, null
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
                val volumeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.VOLUME_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val mime = cursor.getString(mimeCol)
                    val animatedWebp = if (mime.equals("image/webp", ignoreCase = true)) {
                        val volume = cursor.getString(volumeCol)
                        val dateModified = cursor.getLong(dateCol)
                        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                        isAnimatedWebp(uri, id.toString(), dateModified, volume)
                    } else false
                    if (filter.shouldIncludeAnimatedItem(mime, animatedWebp)) count++
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error counting animated images", e)
        }
        return count
    }
    private fun getImageCount(
        albumId: String?, albumName: String?, folderName: String?, filter: MediaBrowseFilter?
    ): Int {
        if (filter != null && !filter.shouldQueryImages()) return 0
        val projection = arrayOf(MediaStore.Images.Media._ID)
        val (selection, selectionArgs) = buildSelection(
            albumId, albumName, folderName, isVideo = false, filter = filter
        )
        return try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection, selection, selectionArgs, null
            )?.use { it.count } ?: 0
        } catch (e: Exception) {
            Log.e(TAG, "Error counting images", e)
            0
        }
    }
    private fun getVideoCount(
        albumId: String?, albumName: String?, folderName: String?, filter: MediaBrowseFilter?
    ): Int {
        if (filter != null && !filter.shouldQueryVideos()) return 0
        val projection = arrayOf(MediaStore.Video.Media._ID)
        val (selection, selectionArgs) = buildSelection(
            albumId, albumName, folderName, isVideo = true, filter = filter
        )
        return try {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection, selection, selectionArgs, null
            )?.use { it.count } ?: 0
        } catch (e: Exception) {
            Log.e(TAG, "Error counting videos", e)
            0
        }
    }
    // ===== MEDIA LOADING =====
    /**
     * Load media items for a specific album with unified keyset pagination.
     *
     * Images and videos live in separate MediaStore tables. We query each with the
     * same album filter + optional composite cursor (date, id), merge-sort by
     * DATE_MODIFIED DESC / _ID DESC, then take [limit] items.
     *
     * @param limit  page size; 0 means load every matching media row (used for a selected album).
     * @param beforeDateModified  cursor date (seconds). Null = first page.
     * @param beforeId  MediaStore _ID string at the cursor; used with date for
     *                  stable ordering when many items share the same second.
     */
    suspend fun loadMediaForAlbum(
        albumId: String?,
        albumName: String?,
        folderName: String?,
        limit: Int = 0,
        beforeDateModified: Long? = null,
        beforeId: String? = null,
        filter: MediaBrowseFilter? = null
    ): List<MediaItems> = withContext(Dispatchers.IO) {
        if (limit <= 0) {
            val items = mutableListOf<MediaItems>()
            if (filter == null || filter.shouldQueryImages()) {
                items.addAll(loadImagesForAlbum(
                    albumId, albumName, folderName, limit = 0,
                    beforeDateModified = null, beforeId = null, filter = filter
                ))
            }
            if (filter == null || filter.shouldQueryVideos()) {
                items.addAll(loadVideosForAlbum(
                    albumId, albumName, folderName, limit = 0,
                    beforeDateModified = null, beforeId = null, filter = filter
                ))
            }
            return@withContext items.sortedWith(
                compareByDescending<MediaItems> { it.dateModified }.thenByDescending { it.id }
            )
        }

        val fetch = limit + 8
        val images = if (filter == null || filter.shouldQueryImages()) {
            loadImagesForAlbum(albumId, albumName, folderName, limit = fetch, beforeDateModified, beforeId, filter)
        } else emptyList()
        val videos = if (filter == null || filter.shouldQueryVideos()) {
            loadVideosForAlbum(albumId, albumName, folderName, limit = fetch, beforeDateModified, beforeId, filter)
        } else emptyList()

        val merged = ArrayList<MediaItems>(images.size + videos.size)
        merged.addAll(images)
        merged.addAll(videos)
        merged.sortWith(
            compareByDescending<MediaItems> { it.dateModified }
                .thenByDescending { it.id }
        )

        if (merged.size <= limit) merged
        else merged.subList(0, limit).toList()
    }
    /**
     * Load images for a specific album with pagination support.
     * Animated WebP is inspected only for the Animated/GIF filter; ordinary
     * browsing remains lightweight and continues to classify WebP lazily.
     */
     
    private suspend fun loadImagesForAlbum(
        albumId: String?,
        albumName: String?,
        folderName: String?,
        limit: Int = 0,
        beforeDateModified: Long? = null,
        beforeId: String? = null,
        filter: MediaBrowseFilter? = null
    ): List<MediaItems> {
        val images = mutableListOf<MediaItems>()

        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.BUCKET_ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.RELATIVE_PATH,
            MediaStore.Images.Media.VOLUME_NAME,
            MediaStore.Images.Media.MIME_TYPE
        )
        val (selection, selectionArgs) = buildSelection(
            albumId, albumName, folderName, isVideo = false,
            beforeDateModified = beforeDateModified, beforeId = beforeId, filter = filter
        )

        try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection, selection, selectionArgs,
                "${MediaStore.Images.Media.DATE_MODIFIED} DESC, ${MediaStore.Images.Media._ID} DESC"
            )?.use { cursor ->
                val idCol         = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol       = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val dateCol       = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
                val sizeCol       = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
                val widthCol      = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
                val heightCol     = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
                val mimeTypeCol   = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
                val volumeCol     = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.VOLUME_NAME)
                val bucketIdCol   = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_ID)
                val bucketNameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val relPathCol    = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH)

                var count = 0
                while (cursor.moveToNext() && (limit == 0 || count < limit)) {
                    val id           = cursor.getLong(idCol)
                    val name         = cursor.getString(nameCol)
                    val dateModified = cursor.getLong(dateCol)
                    val size         = cursor.getLong(sizeCol)
                    val width        = cursor.getInt(widthCol)
                    val height       = cursor.getInt(heightCol)
                    val mimeType     = cursor.getString(mimeTypeCol)
                    val volumeName   = cursor.getString(volumeCol)
                    val bucketId     = cursor.getString(bucketIdCol)
                    val bucketName   = cursor.getString(bucketNameCol)
                    val relativePath = cursor.getString(relPathCol)

                    val uri = ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id
                    )
                    // GIF is identifiable by MIME. For the Animated Search filter,
                    // inspect WebP headers and skip static WebP candidates before paging.
                    val isAnimatedFilter = filter?.type == MediaBrowseFilter.Type.ANIMATED
                    val type = when {
                        mimeType.equals("image/gif", ignoreCase = true) -> MediaItems.MediaType.ANIMATED
                        isAnimatedFilter && mimeType.equals("image/webp", ignoreCase = true) -> {
                            if (isAnimatedWebp(uri, id.toString(), dateModified, volumeName)) {
                                MediaItems.MediaType.ANIMATED
                            } else {
                                continue
                            }
                        }
                        else -> MediaItems.MediaType.IMAGE
                    }
                    if (isAnimatedFilter && !filter!!.shouldIncludeAnimatedItem(
                            mimeType, isAnimatedWebp = type == MediaItems.MediaType.ANIMATED &&
                                mimeType.equals("image/webp", ignoreCase = true)
                        )) continue

                    images.add(
                        MediaItems.createImage(
                            id           = id.toString(),
                            name         = name,
                            dateModified = dateModified,
                            size         = size,
                            uri          = uri,
                            mimeType     = mimeType,
                            width        = width,
                            height       = height,
                            bucketId     = bucketId,
                            bucketName   = bucketName,
                            relativePath = relativePath,
                            volumeName   = volumeName
                        ).copy(type = type)
                    )
                    count++
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error loading images", e)
        }
        return images
    }
    /**
     * Load videos for a specific album with keyset pagination support.
     */
    private fun loadVideosForAlbum(
        albumId: String?,
        albumName: String?,
        folderName: String?,
        limit: Int = 0,
        beforeDateModified: Long? = null,
        beforeId: String? = null,
        filter: MediaBrowseFilter? = null
    ): List<MediaItems> {
        val videos = mutableListOf<MediaItems>()

        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DATE_MODIFIED,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.BUCKET_ID,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Video.Media.RELATIVE_PATH,
            MediaStore.Video.Media.VOLUME_NAME,
            MediaStore.Video.Media.MIME_TYPE
        )
        val (selection, selectionArgs) = buildSelection(
            albumId, albumName, folderName, isVideo = true,
            beforeDateModified = beforeDateModified, beforeId = beforeId, filter = filter
        )
        
        try {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection, selection, selectionArgs,
                "${MediaStore.Video.Media.DATE_MODIFIED} DESC, ${MediaStore.Video.Media._ID} DESC"
            )?.use { cursor ->
                val idCol         = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol       = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val dateCol       = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)
                val sizeCol       = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val mimeTypeCol   = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
                val widthCol      = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                val heightCol     = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                val durationCol   = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val volumeCol     = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.VOLUME_NAME)
                val bucketIdCol   = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_ID)
                val bucketNameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                val relPathCol    = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.RELATIVE_PATH)

                var count = 0
                while (cursor.moveToNext() && (limit == 0 || count < limit)) {
                    val id           = cursor.getLong(idCol)
                    val name         = cursor.getString(nameCol)
                    val dateModified = cursor.getLong(dateCol)
                    val size         = cursor.getLong(sizeCol)
                    val mimeType     = cursor.getString(mimeTypeCol)
                    val width        = cursor.getInt(widthCol)
                    val height       = cursor.getInt(heightCol)
                    val duration     = cursor.getLong(durationCol)
                    val volumeName   = cursor.getString(volumeCol)
                    val bucketId     = cursor.getString(bucketIdCol)
                    val bucketName   = cursor.getString(bucketNameCol)
                    val relativePath = cursor.getString(relPathCol)

                    val uri = ContentUris.withAppendedId(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id
                    )
                    val type = if (mimeType == "image/gif") {
                        MediaItems.MediaType.ANIMATED
                    } else {
                        MediaItems.MediaType.VIDEO
                    }
                    videos.add(
                        MediaItems.createVideo(
                            id           = id.toString(),
                            name         = name,
                            dateModified = dateModified,
                            size         = size,
                            uri          = uri,
                            mimeType = mimeType, 
                            width        = width,
                            height       = height,
                            duration     = duration,
                            bucketId     = bucketId,
                            bucketName   = bucketName,
                            relativePath = relativePath,
                            volumeName   = volumeName
                        )
                    )
                    count++
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error loading videos", e)
        }
        return videos
    }
    // ===== HELPERS =====
    /**
     * Build a WHERE clause based on album parameters.
     * FIX: Uses correct MediaStore constants per media type (image vs video).
     */
    private fun buildSelection(
        albumId: String?,
        albumName: String?,
        folderName: String?,
        isVideo: Boolean,
        beforeDateModified: Long? = null,
        beforeId: String? = null,
        filter: MediaBrowseFilter? = null
    ): Pair<String?, Array<String>?> {
        val bucketNameCol = if (isVideo) MediaStore.Video.Media.BUCKET_DISPLAY_NAME
                           else MediaStore.Images.Media.BUCKET_DISPLAY_NAME
        val relativePathCol = if (isVideo) MediaStore.Video.Media.RELATIVE_PATH
                              else MediaStore.Images.Media.RELATIVE_PATH
        val bucketIdCol = if (isVideo) MediaStore.Video.Media.BUCKET_ID
                          else MediaStore.Images.Media.BUCKET_ID
        val volumeCol = if (isVideo) MediaStore.Video.Media.VOLUME_NAME
                        else MediaStore.Images.Media.VOLUME_NAME
        val dateCol = if (isVideo) MediaStore.Video.Media.DATE_MODIFIED
                      else MediaStore.Images.Media.DATE_MODIFIED
        val idCol = if (isVideo) MediaStore.Video.Media._ID
                    else MediaStore.Images.Media._ID

        val (baseSel, baseArgs) = when {
            MediaIds.isAllMedia(albumId) -> null to null

            // Stable key: volume|relativePath
            albumId != null && albumId.contains("|") -> {
                val parts = albumId.split("|", limit = 2)
                val volume = parts.getOrNull(0)
                val path = parts.getOrNull(1)
                when {
                    !path.isNullOrBlank() && !volume.isNullOrBlank() ->
                        "($relativePathCol = ? OR $relativePathCol = ?) AND $volumeCol = ?" to
                            arrayOf(path, path.removeSuffix("/"), volume)
                    !path.isNullOrBlank() ->
                        "($relativePathCol = ? OR $relativePathCol = ?)" to
                            arrayOf(path, path.removeSuffix("/"))
                    else -> null to null
                }
            }

            // Legacy / fallback key: bucket:{id}
            albumId != null && albumId.startsWith("bucket:") ->
                "$bucketIdCol = ?" to arrayOf(albumId.removePrefix("bucket:"))

            // Explicit folder path (from navigation)
            !folderName.isNullOrEmpty() -> {
                val normalized = MediaIds.normalizeRelativePath(folderName) ?: folderName
                "($relativePathCol = ? OR $relativePathCol = ?)" to
                    arrayOf(normalized, normalized.removeSuffix("/"))
            }

            // Name-only match (least preferred; can collide across volumes)
            !albumName.isNullOrEmpty() ->
                "$bucketNameCol = ?" to arrayOf(albumName)

            // Raw bucket id still accepted for older callers
            albumId != null ->
                "$bucketIdCol = ?" to arrayOf(albumId)

            else -> null to null
        }

        // Compose folder, repository-level filter, and keyset cursor predicates.
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (!baseSel.isNullOrBlank()) {
            clauses += "($baseSel)"
            args += baseArgs?.toList().orEmpty()
        }
        val filterSelection = if (isVideo) filter?.videoSelection() else filter?.imageSelection()
        if (filterSelection != null) {
            clauses += "(${filterSelection.clause})"
            args += filterSelection.args
        }

        // Composite keyset cursor: (date, id) both descending.
        //   (date < cursorDate) OR (date = cursorDate AND id < cursorId)
        if (beforeDateModified != null) {
            val cursorClause = if (!beforeId.isNullOrBlank()) {
                "($dateCol < ? OR ($dateCol = ? AND $idCol < ?))"
            } else {
                "$dateCol < ?"
            }
            clauses += "($cursorClause)"
            args += if (!beforeId.isNullOrBlank()) {
                listOf(beforeDateModified.toString(), beforeDateModified.toString(), beforeId)
            } else {
                listOf(beforeDateModified.toString())
            }
        }

        return clauses.takeIf { it.isNotEmpty() }?.joinToString(" AND ") to
            args.takeIf { it.isNotEmpty() }?.toTypedArray()
    }
    /** Cached WebP animation probe shared by GIF-filter loading and counting. */
    private suspend fun isAnimatedWebp(
        uri: Uri, id: String, dateModified: Long, volumeName: String?
    ): Boolean {
        val scopedKey = "${volumeName.orEmpty()}:$id:$dateModified"
        if (webpAnimationCache.contains(scopedKey)) {
            return webpAnimationCache.getBoolean(scopedKey, false)
        }

        // The legacy key omits volume and can collide across storage volumes;
        // do not trust it for repository filtering.
        val animated = detectAnimationType(uri, "image/webp") == MediaItems.MediaType.ANIMATED
        webpAnimationCache.edit().putBoolean(scopedKey, animated).apply()
        return animated
    }

    /**
     * Detect if an image is animated (GIF or animated WebP).
     * Used for the explicit Animated/GIF search filter and lazily by viewer/browsing paths.
     */
    suspend fun detectAnimationType(uri: Uri, mimeType: String?): MediaItems.MediaType =
        withContext(Dispatchers.IO) {
            if (mimeType == "image/gif") return@withContext MediaItems.MediaType.ANIMATED

            if (mimeType?.contains("webp") == true) {
                try {
                    context.contentResolver.openInputStream(uri)?.use { inputStream ->
                        val buffer = ByteArray(30)
                        var bytesRead = 0
                        while (bytesRead < buffer.size) {
                            val read = inputStream.read(buffer, bytesRead, buffer.size - bytesRead)
                            if (read <= 0) break
                            bytesRead += read
                        }
                        if (bytesRead >= buffer.size) {
                            // RIFF....WEBP header check
                            if (buffer[0] == 'R'.code.toByte() &&
                                buffer[1] == 'I'.code.toByte() &&
                                buffer[2] == 'F'.code.toByte() &&
                                buffer[3] == 'F'.code.toByte() &&
                                buffer[8] == 'W'.code.toByte() &&
                                buffer[9] == 'E'.code.toByte() &&
                                buffer[10] == 'B'.code.toByte() &&
                                buffer[11] == 'P'.code.toByte()
                            ) {
                                // VP8X chunk signals extended format (animation capable)
                                if (buffer[12] == 'V'.code.toByte() &&
                                    buffer[13] == 'P'.code.toByte() &&
                                    buffer[14] == '8'.code.toByte() &&
                                    buffer[15] == 'X'.code.toByte()
                                ) {
                                    // Byte 20: flags — bit 1 is the animation flag
                                    val hasAnimation = (buffer[20].toInt() and 0x02) != 0
                                    if (hasAnimation) return@withContext MediaItems.MediaType.ANIMATED
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Error detecting WebP animation", e)
                }
            }
            return@withContext MediaItems.MediaType.IMAGE
        }
}
