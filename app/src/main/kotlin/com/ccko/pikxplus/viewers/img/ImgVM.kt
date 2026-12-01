package com.ccko.pikxplus.viewers.img

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ccko.pikxplus.MainActivity
import com.ccko.pikxplus.shared.data.MSRepo
import com.ccko.pikxplus.shared.data.MediaBrowseFilter
import com.ccko.pikxplus.shared.data.MediaCursor
import com.ccko.pikxplus.shared.data.MediaItems
import com.ccko.pikxplus.shared.data.PagedSort
import com.ccko.pikxplus.shared.data.lastPagedCursor
import com.ccko.pikxplus.shared.utils.Constants
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * ViewModel for ImgFrg.
 *
 * Stage C: the viewer owns a keyset paging session for the current album so the
 * user can swipe through the full folder even when Photos only loaded the first
 * [Constants.BATCH_SIZE] items. Background prefetch keeps filling the list while
 * the viewer is open; [ensurePagesAround] also loads eagerly near the end.
 */
class ImgVM(application: Application) : AndroidViewModel(application) {

  private val repository = MSRepo(application)

  private val _mediaList = MutableStateFlow<List<MediaItems>>(emptyList())
  val mediaList: StateFlow<List<MediaItems>> = _mediaList.asStateFlow()

  private val _currentIndex = MutableStateFlow(0)
  val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

  private val _isVideoMode = MutableStateFlow(false)
  val isVideoMode: StateFlow<Boolean> = _isVideoMode.asStateFlow()

  private val _isLoading = MutableStateFlow(false)
  val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

  /** Album size from MediaStore (not limited to currently loaded pages). */
  private val _totalCount = MutableStateFlow(0)
  val totalCount: StateFlow<Int> = _totalCount.asStateFlow()

  private val _hasMore = MutableStateFlow(false)
  val hasMore: StateFlow<Boolean> = _hasMore.asStateFlow()

  private var albumId: String? = null
  private var albumName: String? = null
  private var folderName: String? = null
  private var browseFilter: MediaBrowseFilter? = null
  private var pageCursor: MediaCursor? = null
  private var pageSort: PagedSort = PagedSort.DEFAULT

  private val pageMutex = Mutex()
  private var prefetchJob: Job? = null
  private val batchSize = Constants.BATCH_SIZE.coerceAtLeast(50)

  companion object {
    private const val PREF_KEY_LAST_URI = "viewer_last_image"
    private const val PREF_KEY_LAST_INDEX = "viewer_last_index"
    /** Start loading the next page when within this many items of the end. */
    private const val PREFETCH_THRESHOLD = 12
  }

  /**
   * Full session used when opening the viewer from Photos.
   * Prefer this over [setMediaList] so paging can continue.
   */
  fun setMediaSession(
    media: List<MediaItems>,
    initialIndex: Int = 0,
    albumId: String? = null,
    albumName: String? = null,
    folderName: String? = null,
    totalCount: Int = media.size,
    hasMore: Boolean = false,
    cursor: MediaCursor? = null,
    sort: PagedSort = PagedSort.DEFAULT,
    filter: MediaBrowseFilter? = null
  ) {
    prefetchJob?.cancel()
    this.albumId = albumId
    this.albumName = albumName
    this.folderName = folderName
    this.browseFilter = filter
    pageCursor = cursor
    pageSort = sort
    _totalCount.value = totalCount.coerceAtLeast(media.size)
    _hasMore.value = hasMore && media.size < _totalCount.value
    _mediaList.value = media
    _currentIndex.value = initialIndex.coerceIn(0, (media.size - 1).coerceAtLeast(0))
    startBackgroundPrefetch()
  }

  /** Backward-compatible entry: list only, no further paging. */
  fun setMediaList(media: List<MediaItems>, initialIndex: Int = 0) {
    setMediaSession(
      media = media,
      initialIndex = initialIndex,
      totalCount = media.size,
      hasMore = false
    )
  }

  fun navigateToIndex(index: Int) {
    if (index in _mediaList.value.indices) {
      _currentIndex.value = index
      saveState()
      ensurePagesAround(index)
    }
  }

  fun navigateNext() {
    if (_currentIndex.value < _mediaList.value.size - 1) {
      _currentIndex.value++
      saveState()
      ensurePagesAround(_currentIndex.value)
    } else if (_hasMore.value) {
      // At end of loaded pages — pull the next batch then advance
      viewModelScope.launch {
        val grew = loadNextPage()
        if (grew && _currentIndex.value < _mediaList.value.size - 1) {
          _currentIndex.value++
          saveState()
        }
      }
    }
  }

  fun navigatePrevious() {
    if (_currentIndex.value > 0) {
      _currentIndex.value--
      saveState()
    }
  }

  fun setVideoMode(isVideo: Boolean) {
    _isVideoMode.value = isVideo
  }

  fun getCurrentMedia(): MediaItems? {
    return _mediaList.value.getOrNull(_currentIndex.value)
  }

  fun deleteCurrentItem(): Boolean {
    val index = _currentIndex.value
    if (index !in _mediaList.value.indices) return false
    val newList = _mediaList.value.toMutableList()
    newList.removeAt(index)
    _mediaList.value = newList
    if (_totalCount.value > 0) _totalCount.value = (_totalCount.value - 1).coerceAtLeast(0)
    val newIndex = when {
      newList.isEmpty() -> 0
      index >= newList.size -> newList.size - 1
      else -> index
    }
    // Force emission even when the numeric index is unchanged (next item slides in)
    if (_currentIndex.value == newIndex) {
      _currentIndex.value = -1
    }
    _currentIndex.value = newIndex
    return true
  }

  /**
   * Update the current item's display name (and optional URI after SAF rename)
   * in the in-memory session so the viewer chrome updates without a full rescan.
   */
  fun renameCurrentItem(newName: String, newUri: android.net.Uri? = null): Boolean {
    val index = _currentIndex.value
    if (index !in _mediaList.value.indices) return false
    val list = _mediaList.value.toMutableList()
    val old = list[index]
    list[index] = old.copy(
      name = newName,
      uri = newUri ?: old.uri
    )
    _mediaList.value = list
    return true
  }

  fun hasNext(): Boolean =
    _currentIndex.value < _mediaList.value.size - 1 || _hasMore.value

  fun hasPrevious(): Boolean = _currentIndex.value > 0

  /** Call from ImgFrg on every page selection. */
  fun ensurePagesAround(index: Int) {
    val size = _mediaList.value.size
    if (!_hasMore.value || size == 0) return
    if (index >= size - PREFETCH_THRESHOLD) {
      viewModelScope.launch { loadNextPage() }
    }
  }

  private fun startBackgroundPrefetch() {
    prefetchJob?.cancel()
    if (!_hasMore.value) return
    prefetchJob = viewModelScope.launch {
      // Continuously fill remaining pages while the viewer session is alive.
      while (_hasMore.value) {
        val grew = loadNextPage()
        if (!grew) break
      }
    }
  }
  private suspend fun loadNextPage(): Boolean = pageMutex.withLock {
    if (!_hasMore.value) return false
    _isLoading.value = true
    try {
      val newItems = repository.loadMediaForAlbum(
        albumId = albumId,
        albumName = albumName,
        folderName = folderName,
        limit = batchSize,
        sort = pageSort,
        cursor = pageCursor,
        filter = browseFilter
      )
      if (newItems.isEmpty()) {
        _hasMore.value = false
        return false
      }
      val existing = _mediaList.value.asSequence().map { it.stableKey }.toHashSet()
      val unique = newItems.filter { it.stableKey !in existing }
      if (unique.isEmpty()) {
        _hasMore.value = false
        return false
      }
      val merged = _mediaList.value + unique
      _mediaList.value = merged
      // Advance past the whole returned page, in the same order the grid used.
      pageCursor = lastPagedCursor(newItems, pageSort)
      _hasMore.value = newItems.size >= batchSize
      // Keep totalCount as the max of MediaStore count and loaded size
      if (merged.size > _totalCount.value) _totalCount.value = merged.size
      return true
    } catch (_: Exception) {
      return false
    } finally {
      _isLoading.value = false
    }
  }
  fun saveState() {
    val currentMedia = getCurrentMedia() ?: return
    try {
      MainActivity.prefsOr(getApplication())
        .edit()
        .putString(PREF_KEY_LAST_URI, currentMedia.uri.toString())
        .putInt(PREF_KEY_LAST_INDEX, _currentIndex.value)
        .apply()
    } catch (_: Exception) { /* ignore */ }
  }
  fun restoreState(): Pair<String?, Int> {
    val prefs = MainActivity.prefsOr(getApplication())
    val savedUri = prefs.getString(PREF_KEY_LAST_URI, null)
    val savedIndex = prefs.getInt(PREF_KEY_LAST_INDEX, -1)
    return savedUri to savedIndex
  }
  fun clearState() {
    try {
      MainActivity.prefsOr(getApplication())
        .edit()
        .remove(PREF_KEY_LAST_URI)
        .remove(PREF_KEY_LAST_INDEX)
        .apply()
    } catch (_: Exception) { /* ignore */ }
  }
  /** Stop background fill when the viewer closes. */
  fun stopPrefetch() {
    prefetchJob?.cancel()
    prefetchJob = null
  }
  fun preloadNearbyImages() {
    // Coil + offscreenPageLimit handles decode prefetch; page fill is ensurePagesAround.
  }
  override fun onCleared() {
    stopPrefetch()
    super.onCleared()
  }
}
