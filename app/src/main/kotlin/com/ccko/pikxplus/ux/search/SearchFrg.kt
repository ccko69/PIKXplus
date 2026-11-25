package com.ccko.pikxplus.ux.search
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import com.ccko.pikxplus.MainActivity
import com.ccko.pikxplus.R
import com.ccko.pikxplus.shared.MainFrgAdpt
import com.ccko.pikxplus.shared.data.MediaBrowseFilter
import com.ccko.pikxplus.shared.SharedVM
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
/**
 * Search Fragment — filter control hub for PhotosFrg.
 *
 * Stage B rules:
 *  - Chips filter by media type only (images / videos / animated). They do **not**
 *    write extension tokens into the search box.
 *  - The search box matches letters in the **item name** only.
 *  - Text is applied on IME Search / Enter (not on every keystroke).
 *  - Chips and Reset apply immediately and then switch to the Photos tab.
 *  - Typing alone never navigates away from Search.
 */
@Suppress("kt.usePropertyAccess")
class SearchFrg : Fragment() {
  companion object {
    private const val TAG = "SearchFragment"
    private const val PREF_KEY_SEARCH_FILTER = "search_filter_type"
    private const val PREF_KEY_SEARCH_QUERY = "search_query"
  }
  private lateinit var filterChipGroup: ChipGroup
  private lateinit var chipImages: Chip
  private lateinit var chipVideos: Chip
  private lateinit var chipGifs: Chip
  private lateinit var searchInput: EditText
  private lateinit var btnReset: Button
  private lateinit var sharedViewModel: SharedVM
  private var currentFilterType: FilterType? = null
  /** Suppress chip listener while restoring UI so we don't double-emit. */
  private var suppressChipCallback = false
  private enum class FilterType { IMAGES, VIDEOS, GIFS }
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    (activity as? AppCompatActivity)?.supportActionBar?.hide()
    restoreFilterState()
  }
  override fun onCreateView(
    inflater: LayoutInflater,
    container: ViewGroup?,
    savedInstanceState: Bundle?
  ): View {
    val view = inflater.inflate(R.layout.frg_search, container, false)
    filterChipGroup = view.findViewById(R.id.filterChipGroup)
    chipImages = view.findViewById(R.id.chipImages)
    chipVideos = view.findViewById(R.id.chipVideos)
    chipGifs = view.findViewById(R.id.chipGifs)
    searchInput = view.findViewById(R.id.searchInput)
    btnReset = view.findViewById(R.id.btnReset)
    return view
  }
  override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
    super.onViewCreated(view, savedInstanceState)
    sharedViewModel = ViewModelProvider(requireActivity())[SharedVM::class.java]
    setupChipGroup()
    setupSearchInput()
    setupResetButton()
    restoreUiState()
    // Keep Photos in sync with saved filter, but do not force a tab switch on open.
    if (currentFilterType != null || searchInput.text.isNotBlank()) {
      emitFilter(navigate = false)
    }
  }
  // ===== SETUP =====
  private fun setupChipGroup() {
    filterChipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
      if (suppressChipCallback) return@setOnCheckedStateChangeListener
      currentFilterType = if (checkedIds.isEmpty()) {
        null
      } else {
        when (checkedIds.first()) {
          R.id.chipImages -> FilterType.IMAGES
          R.id.chipVideos -> FilterType.VIDEOS
          R.id.chipGifs -> FilterType.GIFS
          else -> null
        }
      }
      // Chips only set type — never overwrite the name query box.
      emitFilter(navigate = true)
    }
  }
  
  private fun setupSearchInput() {
    searchInput.imeOptions = EditorInfo.IME_ACTION_SEARCH
    searchInput.setOnEditorActionListener { _, actionId, event ->
      val isSearch = actionId == EditorInfo.IME_ACTION_SEARCH ||
      actionId == EditorInfo.IME_ACTION_DONE ||
      actionId == EditorInfo.IME_ACTION_GO
      val isEnterKey = event != null &&
      event.keyCode == android.view.KeyEvent.KEYCODE_ENTER &&
      event.action == android.view.KeyEvent.ACTION_DOWN
      if (isSearch || isEnterKey) {
        hideKeyboard()
        emitFilter(navigate = true)
        true
      } else {
        false
      }
    }
    // Intentionally no doAfterTextChanged — typing must not switch tabs or filter.
  }
  private fun setupResetButton() {
    btnReset.setOnClickListener {
      suppressChipCallback = true
      filterChipGroup.clearCheck()
      suppressChipCallback = false
      currentFilterType = null
      searchInput.text?.clear()
      clearSavedFilterState()
      sharedViewModel.setFilter(null)
      // Stay on Search after reset; user can switch tabs themselves.
    }
  }
  // ===== FILTER EMISSION =====
  /** @param navigate when true, switch to Photos after applying (chip / Enter only). */
  private fun emitFilter(navigate: Boolean) {
    val query = searchInput.text?.toString()?.trim().orEmpty()
    val filter = buildFilter(currentFilterType, query)
    sharedViewModel.setFilter(filter)
    saveFilterState(currentFilterType, query)
    if (navigate && filter != null) {
      navigateToPhotosFragment()
    }
  }
  private fun buildFilter(type: FilterType?, query: String): MediaBrowseFilter? {
    if (type == null && query.isBlank()) return null
    val filterType = when (type) {
      FilterType.IMAGES -> MediaBrowseFilter.Type.PHOTOS
      FilterType.VIDEOS -> MediaBrowseFilter.Type.VIDEOS
      FilterType.GIFS -> MediaBrowseFilter.Type.ANIMATED
      null -> MediaBrowseFilter.Type.ALL
    }
    return MediaBrowseFilter(type = filterType, nameQuery = query)
  }
  private fun navigateToPhotosFragment() {
    (activity as? MainActivity)?.navigateToTab(MainFrgAdpt.POSITION_PHOTOS)
  }
  private fun hideKeyboard() {
    val imm = context?.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
    as? InputMethodManager
    imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
    searchInput.clearFocus()
  }
  // ===== PREFERENCES =====
  private fun restoreFilterState() {
    try {
      MainActivity.prefs.let { prefs ->
        val savedType = prefs.getString(PREF_KEY_SEARCH_FILTER, null)
        if (!savedType.isNullOrBlank()) {
          currentFilterType = try {
            FilterType.valueOf(savedType)
          } catch (_: IllegalArgumentException) {
            null
          }
        }
      }
    } catch (_: Exception) { /* ignore */ }
  }
  private fun restoreUiState() {
    suppressChipCallback = true
    when (currentFilterType) {
      FilterType.IMAGES -> chipImages.isChecked = true
      FilterType.VIDEOS -> chipVideos.isChecked = true
      FilterType.GIFS -> chipGifs.isChecked = true
      null -> filterChipGroup.clearCheck()
    }
    suppressChipCallback = false
    val saved = MainActivity.prefs.getString(PREF_KEY_SEARCH_QUERY, "")
    if (!saved.isNullOrBlank() && searchInput.text.isNullOrBlank()) {
      searchInput.setText(saved)
      searchInput.setSelection(saved.length)
    }
  }
  private fun saveFilterState(type: FilterType?, query: String) {
    try {
      MainActivity.prefs.edit()
      .putString(PREF_KEY_SEARCH_FILTER, type?.name)
      .putString(PREF_KEY_SEARCH_QUERY, query)
      .apply()
    } catch (_: Exception) { /* ignore */ }
  }
  private fun clearSavedFilterState() {
    try {
      MainActivity.prefs.edit()
      .remove(PREF_KEY_SEARCH_FILTER)
      .remove(PREF_KEY_SEARCH_QUERY)
      .apply()
    } catch (_: Exception) { /* ignore */ }
  }
}
