package com.ccko.pikxplus.ux.photos

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ccko.pikxplus.shared.data.MediaItems
import com.ccko.pikxplus.shared.data.MSRepo
import com.ccko.pikxplus.shared.data.MediaBrowseFilter
import com.ccko.pikxplus.shared.data.MediaBrowseLoadPolicy
import com.ccko.pikxplus.shared.utils.Constants
import java.math.BigInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * ViewModel for PhotosFrg.
 * Handles batch loading, sorting, and filtering.
 *
 * Physical album sessions load all lightweight MediaItems metadata in one
 * background query. The synthetic All Media collection remains keyset-paged.
 * Filters are applied by MSRepo before counting and paging, then the loaded
 * subset is defensively filtered/sorted for UI-only metadata updates.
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

    private var currentSortMode = SortMode.DATE_DESC
    private var currentFilter: MediaBrowseFilter? = null
    private var loadGeneration: Long = 0L
    // Keyset paging: exclusive upper bound = oldest item already in _rawList
    private var loadedCount = 0
    private var beforeDateCursor: Long? = null
    private var beforeIdCursor: String? = null
    // private val batchSize = 0
    private val batchSize = Constants.BATCH_SIZE

    // ===== PUBLIC API =====
    /** Called by PhotosFragment when an album is selected. */
    fun setAlbumData(albumId: String?, albumName: String?, folderName: String?) {
        this.albumId = albumId
        this.albumName = albumName
        this.folderName = folderName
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
    /** Change sort mode and re-derive the list from _rawList. */
    fun setSortMode(sortMode: SortMode) {
        // Random always re-shuffles even when already selected
        if (currentSortMode == sortMode && sortMode != SortMode.RANDOM) return
        currentSortMode = sortMode
        emitDerived()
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
        val beforeDateModified: Long?,
        val beforeId: String?,
        val filter: MediaBrowseFilter?
    )

    fun getPagingSnapshot(): PagingSnapshot = PagingSnapshot(
        albumId = albumId,
        albumName = albumName,
        folderName = folderName,
        totalCount = _totalCount.value,
        hasMore = _hasMore.value,
        beforeDateModified = beforeDateCursor,
        beforeId = beforeIdCursor,
        filter = currentFilter
    )
    // ===== LOADING =====
    private fun loadMedia(reset: Boolean = false) {
        if (reset) {
            loadGeneration += 1L
            loadedCount = 0
            beforeDateCursor = null
            beforeIdCursor = null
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
        val eagerAlbumLoad = MediaBrowseLoadPolicy.shouldLoadEntireAlbum(requestAlbumId, requestFolderName)
        val requestBeforeDate = beforeDateCursor
        val requestBeforeId = beforeIdCursor

        viewModelScope.launch {
            try {
                if (reset) {
                    val count = repository.loadMediaCount(
                        requestAlbumId, requestAlbumName, requestFolderName, requestFilter
                    )
                    if (requestGeneration != loadGeneration) return@launch
                    _totalCount.value = count
                }

                // Physical albums load all lightweight media metadata immediately.
                // All Media stays paged. Thumbnail decoding remains on-demand in Glide.
                val newItems = repository.loadMediaForAlbum(
                    albumId = requestAlbumId,
                    albumName = requestAlbumName,
                    folderName = requestFolderName,
                    limit = if (eagerAlbumLoad) 0 else batchSize,
                    beforeDateModified = if (reset) null else requestBeforeDate,
                    beforeId = if (reset) null else requestBeforeId,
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
                            beforeDateCursor = null
                            beforeIdCursor = null
                            _hasMore.value = false
                        } else {
                            val oldest = unique.minWithOrNull(
                                compareBy<MediaItems> { it.dateModified }.thenBy { it.id }
                            )
                            beforeDateCursor = oldest?.dateModified
                            beforeIdCursor = oldest?.id
                            _hasMore.value = loadedCount < _totalCount.value &&
                                newItems.size >= batchSize / 2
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
    private fun sortMediaList(list: MutableList<MediaItems>) {
        when (currentSortMode) {
            SortMode.NAME_ASC  -> list.sortWith(NATURAL_NAME_COMPARATOR)
            SortMode.NAME_DESC -> list.sortWith(NATURAL_NAME_COMPARATOR.reversed())
            SortMode.DATE_DESC -> list.sortByDescending { it.dateModified }
            SortMode.DATE_ASC  -> list.sortBy { it.dateModified }
            SortMode.SIZE_DESC -> list.sortByDescending { it.size }
            SortMode.SIZE_ASC  -> list.sortBy { it.size }
            SortMode.RANDOM    -> list.shuffle(java.util.Random(System.nanoTime()))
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
    enum class SortMode {
        NAME_ASC, NAME_DESC,
        DATE_DESC, DATE_ASC,
        SIZE_DESC, SIZE_ASC,
        RANDOM
    }
    companion object {
        /** Natural sort: "IMG_1, IMG_2, IMG_10" instead of "IMG_1, IMG_10, IMG_2". */
        val NATURAL_NAME_COMPARATOR = Comparator<MediaItems> { a, b ->
            val s1 = a.name ?: return@Comparator -1
            val s2 = b.name ?: return@Comparator 1

            var i = 0; var j = 0
            val len1 = s1.length; val len2 = s2.length

            while (i < len1 && j < len2) {
                val c1 = s1[i]; val c2 = s2[j]

                if (c1.isDigit() && c2.isDigit()) {
                    // Skip leading zeros
                    while (i < len1 && s1[i] == '0') i++
                    while (j < len2 && s2[j] == '0') j++

                    val numStart1 = i; val numStart2 = j
                    while (i < len1 && s1[i].isDigit()) i++
                    while (j < len2 && s2[j].isDigit()) j++

                    val numStr1 = s1.substring(numStart1, i)
                    val numStr2 = s2.substring(numStart2, j)

                    val num1 = numStr1.ifEmpty { "0" }.toBigIntegerOrNull() ?: BigInteger.ZERO
                    val num2 = numStr2.ifEmpty { "0" }.toBigIntegerOrNull() ?: BigInteger.ZERO

                    val cmp = num1.compareTo(num2)
                    if (cmp != 0) return@Comparator cmp

                    // Equal numeric value: shorter string first (fewer leading zeros)
                    if (numStr1.length != numStr2.length) {
                        return@Comparator numStr2.length.compareTo(numStr1.length)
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
