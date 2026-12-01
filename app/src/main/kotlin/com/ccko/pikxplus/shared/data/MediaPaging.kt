package com.ccko.pikxplus.shared.data
/**
 * Sort fields that can be keyset-paged straight from MediaStore columns.
 *
 * Natural-name order and Random cannot be expressed as a stable SQL cursor, so they are
 * only available for physical albums, which are loaded completely (see
 * [MediaBrowseLoadPolicy.shouldLoadEntireAlbum]). Library-wide paged collections such as
 * All Media must use one of these fields so every page, the Photos grid and the image
 * viewer agree on one global order.
 */
enum class PagedSortField { DATE_MODIFIED, SIZE }
data class PagedSort(
  val field: PagedSortField = PagedSortField.DATE_MODIFIED,
  val descending: Boolean = true
) {
  companion object {
    val DEFAULT = PagedSort()
  }
}
/**
 * Images and videos live in separate MediaStore tables and their `_ID` values can
 * collide. The table is therefore part of the cursor identity; without it an item that
 * shares both timestamp and `_ID` with its neighbour from the other table could be
 * skipped at a page boundary.
 */
object MediaTable {
  const val IMAGE = 0
  const val VIDEO = 1
}
/** Position of the last item already delivered, in merged (cross-table) order. */
data class MediaCursor(val sortValue: Long, val table: Int, val id: Long)
/** A SQL predicate fragment plus its positional arguments. */
data class KeysetClause(val sql: String, val args: List<String>)
/**
 * Merged order for a paged collection:
 *   1. sort value, in the requested direction
 *   2. table (images before videos) — arbitrary but fixed tie-break
 *   3. `_ID`, in the requested direction
 */
object MediaKeyset {
  /** `ORDER BY` for one table's query; matches [comparator] restricted to that table. */
  fun orderBy(sort: PagedSort, valueColumn: String, idColumn: String): String {
    val dir = if (sort.descending) "DESC" else "ASC"
    return "$valueColumn $dir, $idColumn $dir"
  }
  /**
   * Predicate selecting the rows of [table] that come strictly after [cursor] in merged
   * order. Ties on the sort value are resolved by table, then by id.
   */
  fun afterCursor(
    sort: PagedSort,
    cursor: MediaCursor,
    table: Int,
    valueColumn: String,
    idColumn: String
  ): KeysetClause {
    val strict = if (sort.descending) "<" else ">"
    val inclusive = if (sort.descending) "<=" else ">="
    val value = cursor.sortValue.toString()
    return when {
      // This table sorts after the cursor's table on equal values: ties are still unseen.
      table > cursor.table -> KeysetClause("$valueColumn $inclusive ?", listOf(value))
      // Same table: ties are resolved by id.
      table == cursor.table -> KeysetClause(
        "($valueColumn $strict ? OR ($valueColumn = ? AND $idColumn $strict ?))",
        listOf(value, value, cursor.id.toString())
      )
      // This table sorts before the cursor's table: ties were already delivered.
      else -> KeysetClause("$valueColumn $strict ?", listOf(value))
    }
  }
  /** In-memory comparator equal to the SQL order, used to merge image and video pages. */
  fun <T> comparator(
    sort: PagedSort,
    sortValue: (T) -> Long,
    table: (T) -> Int,
    id: (T) -> Long
  ): Comparator<T> = Comparator { a, b ->
    var result = sortValue(a).compareTo(sortValue(b))
    if (sort.descending) result = -result
    if (result != 0) return@Comparator result
    result = table(a).compareTo(table(b))
    if (result != 0) return@Comparator result
    result = id(a).compareTo(id(b))
    if (sort.descending) -result else result
  }
  /** The cursor describing the last element of [page] in merged order, or null if empty. */
  fun <T> lastCursor(
    page: List<T>,
    sort: PagedSort,
    sortValue: (T) -> Long,
    table: (T) -> Int,
    id: (T) -> Long
  ): MediaCursor? {
    val last = page.maxWithOrNull(comparator(sort, sortValue, table, id)) ?: return null
    return MediaCursor(sortValue(last), table(last), id(last))
  }
}
