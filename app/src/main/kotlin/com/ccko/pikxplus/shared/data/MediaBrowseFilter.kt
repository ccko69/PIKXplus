package com.ccko.pikxplus.shared.data
import java.util.Locale
/**
 * Repository-level filter shared by Photos and its Image Viewer session.
 *
 * Search text matches MediaStore DISPLAY_NAME. Media type follows the current
 * PIKX+ Search contract: ordinary images exclude image/gif, Videos query only
 * the video table. Animated selects GIF and WebP MIME candidates; WebP rows
 * are inspected by the repository and only animated WebP is retained.
 */
data class MediaBrowseFilter(
  val type: Type = Type.ALL,
  val nameQuery: String = ""
) {
  enum class Type { ALL, PHOTOS, VIDEOS, ANIMATED }
  data class SqlSelection(val clause: String, val args: List<String> = emptyList())
  fun shouldQueryImages(): Boolean = type != Type.VIDEOS
  fun shouldQueryVideos(): Boolean = type == Type.ALL || type == Type.VIDEOS
  /** Candidate WebP rows must be inspected; MIME type alone cannot distinguish animation. */
  fun shouldIncludeAnimatedItem(mimeType: String?, isAnimatedWebp: Boolean): Boolean =
  when (mimeType?.lowercase(Locale.ROOT)) {
    GIF_MIME -> true
    WEBP_MIME -> isAnimatedWebp
    else -> false
  }
  fun imageSelection(): SqlSelection? {
    if (!shouldQueryImages()) return SqlSelection("0")
    val clauses = mutableListOf<String>()
    val args = mutableListOf<String>()
    when (type) {
      Type.ALL -> Unit
      Type.PHOTOS -> {
        clauses += "(LOWER(mime_type) IS NULL OR LOWER(mime_type) != ?)"
        args += GIF_MIME
      }
      Type.ANIMATED -> {
        clauses += "LOWER(mime_type) IN (?, ?)"
        args += GIF_MIME
        args += WEBP_MIME
      }
      Type.VIDEOS -> return SqlSelection("0")
    }
    addNameQuery(clauses, args)
    return clauses.takeIf { it.isNotEmpty() }?.let {
      SqlSelection(it.joinToString(" AND ") { clause -> "($clause)" }, args)
    }
  }
  fun videoSelection(): SqlSelection? {
    if (!shouldQueryVideos()) return SqlSelection("0")
    val clauses = mutableListOf<String>()
    val args = mutableListOf<String>()
    addNameQuery(clauses, args)
    return clauses.takeIf { it.isNotEmpty() }?.let {
      SqlSelection(it.joinToString(" AND ") { clause -> "($clause)" }, args)
    }
  }
  private fun addNameQuery(clauses: MutableList<String>, args: MutableList<String>) {
    val query = nameQuery.trim()
    if (query.isEmpty()) return
    clauses += "LOWER(display_name) LIKE ? ESCAPE '!'"
    args += "%${escapeLike(query.lowercase(Locale.ROOT))}%"
  }
  private fun escapeLike(value: String): String = value
  .replace("!", "!!")
  .replace("%", "!%")
  .replace("_", "!_")
  companion object {
    private const val GIF_MIME = "image/gif"
    private const val WEBP_MIME = "image/webp"
  }
}
/**
 * Album browsing should materialize every media row for a physical album.
 * The synthetic All Media collection remains paged to avoid a library-wide
 * in-memory list on ordinary browsing.
 */
/*object MediaBrowseLoadPolicy {
  private const val ALL_MEDIA_ID = "all_media"
  fun shouldLoadEntireAlbum(albumId: String?, folderName: String? = null): Boolean =
  albumId != ALL_MEDIA_ID &&
  (!albumId.isNullOrBlank() || !folderName.isNullOrBlank())
  fun LoadEntireAlbum(albumId: String?, folderName: String? = null): Boolean =
  albumId == ALL_MEDIA_ID
}*/
object MediaBrowseLoadPolicy {
  private const val ALL_MEDIA_ID = "all_media"
  /** True for the synthetic All Media view. */
  fun isAllMediaView(albumId: String?): Boolean = albumId == ALL_MEDIA_ID
  /**
     * True whenever we have a real collection to enumerate: a physical album,
     * a folder, or the synthetic All Media view. False only when there's no
     * album context at all, in which case paged loading is the safe fallback.
     *
     * All Media is now loaded eagerly like a physical album so that Name and
     * Random sorts apply to the whole collection instead of only the loaded page.
     */
  fun shouldLoadEntireAlbum(albumId: String?, folderName: String? = null): Boolean =
  !albumId.isNullOrBlank() || !folderName.isNullOrBlank()
}
