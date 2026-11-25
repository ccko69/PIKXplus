package com.ccko.pikxplus.ux.photos
/**
 * Photos presentation modes (Phase 2).
 * [MOSAIC] is a real aspect-ratio masonry span, not a relabeled grid.
 */
enum class PhotoViewMode {
    GRID,
    MOSAIC,
    LIST;
    val isGridLike: Boolean get() = this != LIST
    companion object {
        const val PREF_KEY_MODE = "photos_view_mode"
        const val PREF_KEY_SPAN = "photos_grid_span"
        const val PREF_KEY_DATE_SEPARATORS = "photos_date_separators"

        fun fromPrefs(raw: String?): PhotoViewMode =
            entries.firstOrNull { it.name == raw } ?: GRID
    }
}
