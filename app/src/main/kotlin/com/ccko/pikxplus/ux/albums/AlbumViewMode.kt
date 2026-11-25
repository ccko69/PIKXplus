package com.ccko.pikxplus.ux.albums
/**
 * Album list presentation modes (Phase 2).
 * Default is [GRID] — large two-column visual cards.
 */
enum class AlbumViewMode {
    /** Large visual cards, typically 2 columns on phone. */
    GRID,
    /** Denser cards, typically 3 columns on phone. */
    COMPACT,
    /** Horizontal rows with thumbnail + metadata. */
    LIST;
    val isGridLike: Boolean get() = this != LIST
    fun spanCountFor(isTabletOrLandscape: Boolean): Int = when (this) {
        GRID -> if (isTabletOrLandscape) 3 else 2
        COMPACT -> if (isTabletOrLandscape) 6 else 4
        LIST -> 1
    }
    companion object {
        const val PREF_KEY = "albums_view_mode"
        fun fromPrefs(raw: String?): AlbumViewMode =
            entries.firstOrNull { it.name == raw } ?: GRID
    }
}
