package com.ccko.pikxplus.ux.photos
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ccko.pikxplus.shared.data.*
import com.ccko.pikxplus.shared.utils.Constants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
/**
 * ViewModel for PhotosFrg.
 * Handles batch loading, sorting, and filtering.
 *
 * Physical album sessions load all lightweight MediaItems metadata in one
 * background query. The synthetic All Media collection is keyset-paged while it is
 * ordered by Date or Size (both are MediaStore columns). Name and Random cannot be
 * paged, so choosing either one in All Media loads the whole collection once, which
 * makes the order global. Filters are applied by MSRepo before counting and paging,
 * then the loaded subset is defensively filtered/sorted for UI-only metadata updates.
 */
class PhotosVM(application: Application) : AndroidViewModel(application) {
  private val repository = MSRepo(application)
  // ===== STATE FLOWS =====
  private val _mediaList = MutableStateFlow<List<MediaItems>>(emptyList())
  val mediaList: StateFlow<List<MediaItems>> = _mediaList.asStateFlow()
  private val _isLoading = MutableStateFlow(false)
  val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()
  private val _isLoadingMore = MutableStateFlow(false)
  val isLoadingMore: StateFlow<Boolean> = _isLoadingMore.asStateFlow()
  private val _totalCount = MutableStateFlow(0)
  val totalCount: StateFlow<Int> = _totalCount.asStateFlow()
  private val _hasMore = MutableStateFlow(false)
  val hasMore: StateFlow<Boolean> = _hasMore.asStateFlow()
  // ===== INTERNAL STATE =====
  // All sort/filter operations produce a new derived list from _rawList.
  private val _rawList = mutableListOf<MediaItems>()
  private var albumId: String? = null
  private var albumName: String? = null
  private var folderName: String? = null
  /** The user's last chosen sort. Every mode is available in every collection. */
  private var requestedSortMode = SortMode.DATE_DESC
  /** The mode applied to the current collection. */
  private var currentSortMode = SortMode.DATE_DESC
  private var currentFilter: MediaBrowseFilter? = null
  private var loadGeneration: Long = 0L
  // Keyset paging: position of the last item delivered, in the active sort's merged order
  private var loadedCount = 0
  private var pageCursor: MediaCursor? = null
  // private val batchSize = 0
  private val batchSize = Constants.BATCH_SIZE
  // ===== PUBLIC API =====
  /** Called by PhotosFragment when an album is selected. */
  fun setAlbumData(albumId: String?, albumName: String?, folderName: String?) {
    this.albumId = albumId
    this.albumName = albumName
    this.folderName = folderName
    currentSortMode = requestedSortMode
    loadMedia(reset = true)
  }
  /** Load more items when user scrolls near the end. */
  fun loadMore() {
    if (!_isLoading.value && !_isLoadingMore.value && _hasMore.value) {
      loadMedia(reset = false)
    }
  }
  /** Reload from the beginning (e.g. after deletion). */
  fun refresh() {
    loadMedia(reset = true)
  }
  fun markItemAnimated(itemId: String, dateModified: Long) {
    // Find in _rawList and update type
    val idx = _rawList.indexOfFirst { it.id == itemId }
    if (idx >= 0) {
      val old = _rawList[idx]
      if (old.type != MediaItems.MediaType.ANIMATED) {
        _rawList[idx] = old.copy(type = MediaItems.MediaType.ANIMATED)
        emitDerived()
      }
    }
  }
  fun markItemsAnimated(ids: Set<String>) {
    var anyChanged = false
    for (id in ids) {
      val idx = _rawList.indexOfFirst { it.id == id }
      if (idx >= 0 && _rawList[idx].type != MediaItems.MediaType.ANIMATED) {
        _rawList[idx] = _rawList[idx].copy(type = MediaItems.MediaType.ANIMATED)
        anyChanged = true
      }
    }
    if (anyChanged) emitDerived() // ← only ONE emission regardless of N
  }
  /**
   * Every sort mode works in every collection, so this is always true. It is kept so
   * callers that still ask do not need to change. In All Media, Name and Random are
   * made global by loading the whole collection (see [loadsEntireCollection]).
   */
  @Suppress("UNUSED_PARAMETER")
  fun isSortSupported(mode: SortMode): Boolean = true
  /** True for the synthetic All Media collection, which is too large to always load whole. */
  private fun isPagedCollection(): Boolean =
  !MediaBrowseLoadPolicy.shouldLoadEntireAlbum(albumId, folderName)
  /**
   * Whether [mode] needs every row of the current collection in memory: physical
   * albums always, and All Media whenever the order has no MediaStore column to
   * page by (Name, Random).
   */
  private fun loadsEntireCollection(mode: SortMode): Boolean =
  !isPagedCollection() || mode.pagedSort == null
  /**
   * Change sort mode. Returns true when it was applied. Switching between orders that
   * need a different load (paged Date/Size vs. whole-collection Name/Random, or a
   * different paged column or direction) restarts loading from the beginning, so the
   * loaded window always matches the order shown. Random re-shuffles on every tap.
   */
  fun setSortMode(sortMode: SortMode): Boolean {
    requestedSortMode = sortMode
    if (currentSortMode == sortMode && sortMode != SortMode.RANDOM) return true
    val previousMode = currentSortMode
    currentSortMode = sortMode
    if (sortMode == SortMode.RANDOM) randomOrder = null
    val wholeBefore = loadsEntireCollection(previousMode)
    val wholeNow = loadsEntireCollection(sortMode)
    val needsReload = isPagedCollection() &&
    (wholeBefore != wholeNow || (!wholeNow && sortMode.pagedSort != previousMode.pagedSort))
    if (needsReload) {
      loadMedia(reset = true)
    } else {
      emitDerived()
    }
    return true
  }
  /** Apply or clear a filter. Re-derives from _rawList — no data loss. */
  fun setFilter(filter: MediaBrowseFilter?) {
    if (currentFilter == filter) return
    currentFilter = filter
    // Filtering must happen in MediaStore before paging/counting, not only
    // against the subset of rows currently loaded into Photos.
    loadMedia(reset = true)
  }
  /** Patch display name in the loaded list without a full MediaStore rescan. */
  fun patchItemName(id: String, newName: String) {
    val idx = _rawList.indexOfFirst { it.id == id }
    if (idx < 0) return
    if (_rawList[idx].name == newName) return
    _rawList[idx] = _rawList[idx].copy(name = newName)
    emitDerived()
  }
  // ===== GETTERS =====
  fun getCurrentAlbumName(): String? = albumName
  fun getCurrentMediaList(): List<MediaItems> = _mediaList.value
  fun getCurrentSortMode(): SortMode = currentSortMode
  /**
     * Snapshot for the image viewer so it can continue keyset paging without
     * requiring the grid to have loaded every item first (Stage C).
     */
  data class PagingSnapshot(
    val albumId: String?,
    val albumName: String?,
    val folderName: String?,
    val totalCount: Int,
    val hasMore: Boolean,
    /** Last item delivered to the grid, in [sort] order. The viewer continues after it. */
    val cursor: MediaCursor?,
    val sort: PagedSort,
    val filter: MediaBrowseFilter?
  )
  fun getPagingSnapshot(): PagingSnapshot = PagingSnapshot(
    albumId = albumId,
    albumName = albumName,
    folderName = folderName,
    totalCount = _totalCount.value,
    hasMore = _hasMore.value,
    cursor = pageCursor,
    sort = currentSortMode.pagedSort ?: PagedSort.DEFAULT,
    filter = currentFilter
  )
  // ===== LOADING =====
  private fun loadMedia(reset: Boolean = false) {
    if (reset) {
      loadGeneration += 1L
      loadedCount = 0
      pageCursor = null
      _rawList.clear()
      _mediaList.value = emptyList()
      _hasMore.value = true
      _isLoading.value = true
      _isLoadingMore.value = false
    } else {
      _isLoadingMore.value = true
    }
    val requestGeneration = loadGeneration
    val requestAlbumId = albumId
    val requestAlbumName = albumName
    val requestFolderName = folderName
    val requestFilter = currentFilter
    // Physical albums, and All Media ordered by Name/Random, load everything at once.
    val eagerAlbumLoad =
    MediaBrowseLoadPolicy.shouldLoadEntireAlbum(requestAlbumId, requestFolderName) ||
    currentSortMode.pagedSort == null
    val requestCursor = pageCursor
    val requestSort = currentSortMode.pagedSort ?: PagedSort.DEFAULT
    viewModelScope.launch {
      try {
        if (reset) {
          val count = repository.loadMediaCount(
            requestAlbumId, requestAlbumName, requestFolderName, requestFilter
          )
          if (requestGeneration != loadGeneration) return@launch
          _totalCount.value = count
        }
        // Whole-collection loads read lightweight metadata only; thumbnail decoding
        // remains on-demand in Glide. All Media ordered by Date/Size stays paged.
        val newItems = repository.loadMediaForAlbum(
          albumId = requestAlbumId,
          albumName = requestAlbumName,
          folderName = requestFolderName,
          limit = if (eagerAlbumLoad) 0 else batchSize,
          sort = requestSort,
          cursor = if (reset) null else requestCursor,
          filter = requestFilter
        )
        if (requestGeneration != loadGeneration) return@launch
        if (newItems.isEmpty()) {
          _hasMore.value = false
          if (eagerAlbumLoad) loadedCount = 0
          emitDerived()
        } else {
          val existing = _rawList.asSequence().map { it.stableKey }.toHashSet()
          val unique = newItems.filter { it.stableKey !in existing }
          if (unique.isEmpty()) {
            _hasMore.value = false
          } else {
            _rawList.addAll(unique)
            loadedCount = _rawList.size
            if (eagerAlbumLoad) {
              pageCursor = null
              _hasMore.value = false
            } else {
              // Advance past the whole page the repository returned (not only the
              // de-duplicated subset) so a repeated row can never stall paging.
              pageCursor = lastPagedCursor(newItems, requestSort)
              // The repository returns exactly `batchSize` rows while more remain.
              _hasMore.value = newItems.size >= batchSize
            }
            if (loadedCount > _totalCount.value) _totalCount.value = loadedCount
            emitDerived()
          }
        }
      } catch (e: Exception) {
        // Loading state is cleared below. A dedicated error StateFlow can
        // be added separately without misreporting a failed query as success.
      } finally {
        if (requestGeneration == loadGeneration) {
          _isLoading.value = false
          _isLoadingMore.value = false
        }
      }
    }
  }
  /**
     * Derives and emits the final list from the repository-filtered _rawList.
     * The in-memory filter remains a defensive layer for lazy type updates
     * (for example, when a viewer later identifies an animated image).
     */
  private fun emitDerived() {
    val filtered = applyFilter(_rawList)
    val sorted = filtered.toMutableList().also { sortMediaList(it) }
    _mediaList.value = sorted
  }
  // ===== SORT =====
  private var randomOrder: List<String>? = null  // stableKeys in shuffled order
  private fun sortMediaList(list: MutableList<MediaItems>) {
    val paged = currentSortMode.pagedSort
    if (paged != null) {
      // Same comparator as the repository's SQL/merge order, including tie-breaks.
      list.sortWith(pagedItemComparator(paged))
      return
    }
    when (currentSortMode) {
      SortMode.NAME_ASC -> list.sortWith(NATURAL_NAME_COMPARATOR)
      SortMode.NAME_DESC -> list.sortWith(NATURAL_NAME_COMPARATOR.reversed())
      SortMode.RANDOM -> {
        // Rebuild the shuffled order only when the underlying set changes
        val currentKeys = list.map { it.stableKey }.toSet()
        val cached = randomOrder
        if (cached == null || cached.toSet() != currentKeys) {
          randomOrder = list.map { it.stableKey }.shuffled()
        }
        val order = randomOrder!!.withIndex().associate { (i, k) -> k to i }
        list.sortBy { order[it.stableKey] ?: Int.MAX_VALUE }
      }
      else -> Unit
    }
  }
  // ===== FILTER =====
  /**
     * The repository applies the active media kind and display-name query
     * before paging/counting. This in-memory pass keeps the view consistent
     * when lazy media-type detection changes an already loaded item.
     */
  private fun applyFilter(list: List<MediaItems>): List<MediaItems> {
    val filter = currentFilter ?: return list
    val query = filter.nameQuery.trim()
    val hasQuery = query.isNotEmpty()
    val queryLower = if (hasQuery) query.lowercase() else ""
    return list.filter { item ->
      val typeOk = when (filter.type) {
        MediaBrowseFilter.Type.ALL -> true
        MediaBrowseFilter.Type.PHOTOS -> !item.isVideo() && !item.isAnimated()
        MediaBrowseFilter.Type.VIDEOS -> item.isVideo()
        MediaBrowseFilter.Type.ANIMATED -> item.isAnimated()
      }
      if (!typeOk) return@filter false
      if (!hasQuery) return@filter true
      item.name.lowercase().contains(queryLower)
    }
  }
  // ===== COMPARATORS =====
  /**
   * [pagedSort] is non-null for orders MediaStore can page with a keyset cursor
   * (Date, Size). Name and Random have none, so in All Media they load the whole
   * collection instead of pages.
   */
  enum class SortMode(val pagedSort: PagedSort?) {
    NAME_ASC(null), NAME_DESC(null),
    DATE_DESC(PagedSort(PagedSortField.DATE_MODIFIED, descending = true)),
    DATE_ASC(PagedSort(PagedSortField.DATE_MODIFIED, descending = false)),
    SIZE_DESC(PagedSort(PagedSortField.SIZE, descending = true)),
    SIZE_ASC(PagedSort(PagedSortField.SIZE, descending = false)),
    RANDOM(null)
  }
  companion object {
    /**
     * Natural sort: "IMG_1, IMG_2, IMG_10" instead of "IMG_1, IMG_10, IMG_2".
     *
     * Allocation-free: digit runs are compared by length (after leading zeros) and then
     * digit by digit, which is the same order as comparing their numeric values. This
     * matters because Name in All Media now sorts every item on each re-emission.
     */
    val NATURAL_NAME_COMPARATOR = Comparator<MediaItems> { a, b ->
      val s1 = a.name
      val s2 = b.name
      var i = 0; var j = 0
      val len1 = s1.length; val len2 = s2.length
      while (i < len1 && j < len2) {
        val c1 = s1[i]; val c2 = s2[j]
        if (c1.isDigit() && c2.isDigit()) {
          // Skip leading zeros
          while (i < len1 && s1[i] == '0') i++
          while (j < len2 && s2[j] == '0') j++
          val start1 = i; val start2 = j
          while (i < len1 && s1[i].isDigit()) i++
          while (j < len2 && s2[j].isDigit()) j++
          val run1 = i - start1
          val run2 = j - start2
          // A longer run (without leading zeros) is the larger number
          if (run1 != run2) return@Comparator run1.compareTo(run2)
          for (k in 0 until run1) {
            val cmp = s1[start1 + k].compareTo(s2[start2 + k])
            if (cmp != 0) return@Comparator cmp
          }
        } else {
          val cmp = c1.lowercaseChar().compareTo(c2.lowercaseChar())
          if (cmp != 0) return@Comparator cmp
          i++; j++
        }
      }
      len1.compareTo(len2)
    }
  }
}
