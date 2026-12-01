package com.ccko.pikxplus.shared.data
/**
* Android-model adapters for [MediaKeyset]. Kept separate from MediaPaging.kt so the
* policy itself stays free of Android types and can be unit-tested with plain kotlinc.
*/
/** MediaStore table the item was read from. Videos are always `VIDEO`; GIF/WebP come from images. */
fun MediaItems.pagingTable(): Int = if (isVideo()) MediaTable.VIDEO else MediaTable.IMAGE
fun MediaItems.pagingId(): Long = id.toLongOrNull() ?: 0L
fun MediaItems.pagingSortValue(sort: PagedSort): Long = when (sort.field) {
  PagedSortField.DATE_MODIFIED -> dateModified
  PagedSortField.SIZE -> size
}
/** Comparator that matches the repository's SQL / merge order for [sort]. */
fun pagedItemComparator(sort: PagedSort): Comparator<MediaItems> =
MediaKeyset.comparator(
  sort,
  sortValue = { it.pagingSortValue(sort) },
  table = { it.pagingTable() },
  id = { it.pagingId() }
)
/** Cursor for the last item of [page] in the repository's merged order. */
fun lastPagedCursor(page: List<MediaItems>, sort: PagedSort): MediaCursor? =
MediaKeyset.lastCursor(
  page,
  sort,
  sortValue = { it.pagingSortValue(sort) },
  table = { it.pagingTable() },
  id = { it.pagingId() }
)
