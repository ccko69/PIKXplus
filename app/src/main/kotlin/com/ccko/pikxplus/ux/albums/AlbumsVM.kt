package com.ccko.pikxplus.ux.albums

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ccko.pikxplus.shared.data.AlbumInfo
import com.ccko.pikxplus.shared.data.MSRepo
import com.ccko.pikxplus.shared.utils.Constants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * ViewModel for AlbumsFragment. Handles album loading logic using Coroutines and Repository.
 */
 
class AlbumsVM(application: Application) : AndroidViewModel(application) {
  private val repository = MSRepo(application)
  private val prefs = application.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)

  private val _albums = MutableStateFlow<List<AlbumInfo>>(emptyList())
  val albums: StateFlow<List<AlbumInfo>> = _albums.asStateFlow()
  private val _isLoading = MutableStateFlow(false)
  val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()
  private val _error = MutableStateFlow<String?>(null)
  val error: StateFlow<String?> = _error.asStateFlow()
  private val _isRefreshingPhotos = MutableStateFlow(false)
  val isRefreshingPhotos: StateFlow<Boolean> = _isRefreshingPhotos.asStateFlow()
  /** Sectioned list: bookmarks first, then regular albums. Hidden albums excluded by default. */
  private val _sectionedAlbums = MutableStateFlow<List<AlbumsAdpt.Item>>(emptyList())
  val sectionedAlbums: StateFlow<List<AlbumsAdpt.Item>> = _sectionedAlbums.asStateFlow()
  /**
   * When true, the sectioned list keeps hidden albums in the output so they can
   * be un-hidden from the UI. Triggered while the fragment is in selection mode.
   */
  var updateIncludeHidden: Boolean = false
    private set

  init {
    // Rebuild sectioned list whenever raw albums change.
    viewModelScope.launch {
      _albums.collect { rebuildSectioned(it) }
    }
  }

  /**
   * Rebuild section buckets. Always writes a new list instance so collectors
   * see the update even when album contents are unchanged (e.g. includeHidden flip).
   */
  private fun rebuildSectioned(all: List<AlbumInfo> = _albums.value) {
    val hidden = if (updateIncludeHidden) all.filter { it.isHidden } else emptyList()
    val bookmarked = orderBookmarks(all.filter { it.isBookmarked && !it.isHidden })
    val regular = all.filter { !it.isBookmarked && !it.isHidden }
    val items = buildList {
      if (bookmarked.isNotEmpty()) {
        add(AlbumsAdpt.Item.Header("Bookmarks"))
        bookmarked.forEach { add(AlbumsAdpt.Item.Album(it)) }
      }
      if (regular.isNotEmpty()) {
        add(AlbumsAdpt.Item.Header("Albums"))
        regular.forEach { add(AlbumsAdpt.Item.Album(it)) }
      }
      if (hidden.isNotEmpty()) {
        add(AlbumsAdpt.Item.Header("Hidden"))
        hidden.forEach { add(AlbumsAdpt.Item.Album(it)) }
      }
    }
    _sectionedAlbums.value = items
  }

  fun setIncludeHidden(value: Boolean) {
    if (updateIncludeHidden == value) {
      // Still rebuild so a stale Hidden section cannot linger after Done.
      rebuildSectioned()
      return
    }
    updateIncludeHidden = value
    rebuildSectioned()
  }
  fun loadAlbums() {
    viewModelScope.launch {
      _isLoading.value = true
      _error.value = null
      try {
        val bookmarked = getBookmarkedIds()
        val hidden = getHiddenIds()
        val loadedAlbums = repository.loadAlbums().map { album ->
          // Match stable id OR legacy raw bucket id so existing bookmarks survive
          // the Phase 1 identity migration (bucketId → volume|path).
          val isBm = album.id in bookmarked ||
              legacyBucketMatch(album.id, bookmarked)
          val isHid = album.id in hidden ||
              legacyBucketMatch(album.id, hidden)
          album.copy(isBookmarked = isBm, isHidden = isHid)
        }
        // One-time soft migration: rewrite prefs to stable ids when we can
        migratePrefsIfNeeded(loadedAlbums, bookmarked, hidden)
        _albums.value = loadedAlbums
      } catch (e: Exception) {
        _albums.value = emptyList()
        _error.value = "Failed to load albums"
      } finally {
        _isLoading.value = false
      }
    }
  }

  /** True if [stableId] is "bucket:X" and X is present in [legacySet], or vice-versa. */
  private fun legacyBucketMatch(stableId: String, legacySet: Set<String>): Boolean {
    if (stableId.startsWith("bucket:")) {
      return stableId.removePrefix("bucket:") in legacySet
    }
    // Prefs still hold raw MediaStore bucket ids from pre-V2
    return legacySet.any { it == stableId || "bucket:$it" == stableId }
  }

  private fun migratePrefsIfNeeded(
    albums: List<AlbumInfo>,
    bookmarked: Set<String>,
    hidden: Set<String>
  ) {
    if (bookmarked.isEmpty() && hidden.isEmpty()) return
    // Only migrate when prefs still look like raw ids (no '|' and no "bucket:" prefix)
    val needsMigration = (bookmarked + hidden).any { !it.contains("|") && !it.startsWith("bucket:") }
    if (!needsMigration) return

    val idByLegacy = albums.associateBy(
      // For albums that fell back to bucket: form, map the raw id → stable id
      { if (it.id.startsWith("bucket:")) it.id.removePrefix("bucket:") else it.id },
      { it.id }
    )
    // Also try matching by name for path-based stable ids when relative path is present
    // (best-effort; path-based keys can't be recovered from raw bucket id alone)

    fun rewrite(set: Set<String>): Set<String> =
      set.map { old -> idByLegacy[old] ?: old }.toSet()

    val newBookmarked = rewrite(bookmarked)
    val newHidden = rewrite(hidden)
    if (newBookmarked != bookmarked || newHidden != hidden) {
      prefs.edit()
        .putStringSet("album_bookmarked", newBookmarked)
        .putStringSet("album_hidden", newHidden)
        .apply()
    }
  }
  /** Refreshes both Albums and notifies Photos to reload. */
  fun refreshAll() {
    loadAlbums()
    _isRefreshingPhotos.value = true
    _isRefreshingPhotos.value = false
  }
  fun toggleBookmark(albumId: String) {
    val current = getBookmarkedIds().toMutableSet()
    if (!current.add(albumId)) current.remove(albumId)
    prefs.edit().putStringSet("album_bookmarked", current).apply()
    loadAlbums()
  }
  fun toggleHidden(albumId: String) {
    val current = getHiddenIds().toMutableSet()
    if (!current.add(albumId)) current.remove(albumId)
    prefs.edit().putStringSet("album_hidden", current).apply()
    loadAlbums()
  }
  /**
   * Apply a batch bookmark change in a single prefs write, then reload once.
   * Used by the multi-select toolbar in AlbumsFrg.
   */
  fun setBookmarked(albumIds: Set<String>, bookmarked: Boolean) {
    if (albumIds.isEmpty()) return
    val current = getBookmarkedIds().toMutableSet()
    if (bookmarked) current.addAll(albumIds) else current.removeAll(albumIds)
    prefs.edit().putStringSet("album_bookmarked", current).apply()
    loadAlbums()
  }
  /**
   * Apply a batch hidden change in a single prefs write, then reload once.
   */
  fun setHidden(albumIds: Set<String>, hidden: Boolean) {
    if (albumIds.isEmpty()) return
    val current = getHiddenIds().toMutableSet()
    if (hidden) current.addAll(albumIds) else current.removeAll(albumIds)
    prefs.edit().putStringSet("album_hidden", current).apply()
    loadAlbums()
  }
  private fun getBookmarkedIds(): Set<String> =
          prefs.getStringSet("album_bookmarked", emptySet()) ?: emptySet()
  private fun getHiddenIds(): Set<String> =
          prefs.getStringSet("album_hidden", emptySet()) ?: emptySet()

  /** Ordered bookmark ids (Phase 2 rearrange). Missing ids fall to the end. */
  private fun getBookmarkOrder(): List<String> {
    val raw = prefs.getString("album_bookmark_order", null) ?: return emptyList()
    return raw.split('\u0001').filter { it.isNotBlank() }
  }

  private fun orderBookmarks(bookmarked: List<AlbumInfo>): List<AlbumInfo> {
    val order = getBookmarkOrder()
    if (order.isEmpty()) return bookmarked
    val byId = bookmarked.associateBy { it.id }
    val ordered = order.mapNotNull { byId[it] }
    val rest = bookmarked.filter { it.id !in order.toSet() }
    return ordered + rest
  }

  /**
   * Persist a new bookmark order. [orderedIds] should contain only bookmarked
   * album stable ids. Triggers a section rebuild.
   */
  fun setBookmarkOrder(orderedIds: List<String>) {
    prefs.edit().putString("album_bookmark_order", orderedIds.joinToString("\u0001")).apply()
    _albums.value = _albums.value.toList()
  }

  /** Move a bookmarked album from [fromIndex] to [toIndex] within the Bookmarks section. */
  fun moveBookmark(fromIndex: Int, toIndex: Int) {
    val current = orderBookmarks(_albums.value.filter { it.isBookmarked && !it.isHidden })
      .map { it.id }
      .toMutableList()
    if (fromIndex !in current.indices || toIndex !in current.indices) return
    val item = current.removeAt(fromIndex)
    current.add(toIndex, item)
    setBookmarkOrder(current)
  }
}
