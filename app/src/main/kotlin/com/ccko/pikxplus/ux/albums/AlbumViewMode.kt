package com.ccko.pikxplus.ux.albums
/**
 * Album list presentation modes. Every mode has its own user-adjustable span count.
 *
 *  - [CLASSIC]: wide cards (item_album.xml), 1 to 3 per row.
 *  - [GRID]:    square cards (item_album_grid.xml), 2 to 4 per row.
 *  - [LIST]:    small thumbnail with more info (item_album_list.xml), always one per row.
 */
enum class AlbumViewMode(val minSpan: Int, val maxSpan: Int, val defaultSpan: Int) {
  CLASSIC(minSpan = 1, maxSpan = 3, defaultSpan = 1),
  GRID(minSpan = 2, maxSpan = 4, defaultSpan = 2),
  LIST(minSpan = 1, maxSpan = 1, defaultSpan = 1);
  /** True when the user can change the number of columns (the +/- stepper is shown). */
  val hasSpanControl: Boolean get() = maxSpan > minSpan
  fun clampSpan(span: Int): Int = span.coerceIn(minSpan, maxSpan)
  companion object {
    const val PREF_KEY = "albums_view_mode_v2"
    /** Key used before Classic/Grid/List existed (values GRID, COMPACT, LIST). */
    const val LEGACY_PREF_KEY = "albums_view_mode"
    /** Each mode remembers its own span count. */
    fun spanPrefKey(mode: AlbumViewMode): String = "albums_span_${mode.name.lowercase()}"
    fun parse(raw: String?): AlbumViewMode? = entries.firstOrNull { it.name == raw }
    /**
     * Maps a pre-Classic saved value to the closest new mode and span:
     * LIST (wide rows) is Classic; GRID (2 columns) and COMPACT (4 columns) are Grid.
     */
    fun fromLegacy(raw: String?): Pair<AlbumViewMode, Int>? = when (raw) {
      "LIST" -> CLASSIC to 1
      "GRID" -> GRID to 2
      "COMPACT" -> GRID to 4
      else -> null
    }
  }
}
