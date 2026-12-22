package com.ccko.pikxplus.ux.albums
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.*
import android.view.animation.AccelerateInterpolator
import android.widget.ProgressBar
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.ccko.pikxplus.MainActivity
import com.ccko.pikxplus.R
import com.ccko.pikxplus.shared.utils.FloatWin
import kotlinx.coroutines.launch
class AlbumsFrg : Fragment() {
  companion object {
    private const val TAG = "AlbumsFrg"
  }
  // private var _binding: FrgAlbumsBinding? = null
  //  private val binding get() = _binding!!
  private var viewModel: AlbumsVM? = null
  private var adapter: AlbumsAdpt? = null
  private var listener: OnAlbumSelectedListener? = null
  // Top bar state
  private var selectionMode: AlbumsAdpt.SelectionMode = AlbumsAdpt.SelectionMode.NONE
  /** Classic is the default; every mode remembers its own column count. */
  private var albumViewMode: AlbumViewMode = AlbumViewMode.CLASSIC
  private var albumSpan: Int = AlbumViewMode.CLASSIC.defaultSpan
  private var moreWindow: FloatWin? = null
  private var displaySheet: AlbumDisplaySheet? = null
  private var bookmarkTouchHelper: ItemTouchHelper? = null
  private var pendingBookmarkOrder: MutableList<String>? = null
  // Compatibility data class – used to bridge with MainActivity's listener.
  data class Album(
    val id: String,
    val name: String,
    val count: Int,
    val thumbnailUri: Uri?,
    val relativePath: String?
  )
  interface OnAlbumSelectedListener {
    fun onAlbumSelected(album: Album)
  }
  override fun onAttach(context: Context) {
    super.onAttach(context)
    listener = try {
      context as OnAlbumSelectedListener
    } catch (e: ClassCastException) {
      throw ClassCastException("${context.javaClass.name} must implement OnAlbumSelectedListener")
    }
  }
  override fun onCreateView(
    inflater: LayoutInflater,
    container: ViewGroup?,
    savedInstanceState: Bundle?
  ): View {
    // _binding = FrgAlbumsBinding.inflate(inflater, container, false)
    return inflater.inflate(R.layout.frg_albums, container, false)
  }
  override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
    super.onViewCreated(view, savedInstanceState)
    setupTopBar()
    initializeViewModel()
    setupRecyclerView()
    setupSwipeRefresh()
    observeViewModel()
    loadAlbums()
  }
  // ===== TOP BAR =====
  private fun setupTopBar() {
    val root = requireView()
    root.findViewById<View>(R.id.btnAlbumsMore).setOnClickListener { showMoreMenu(it) }
    root.findViewById<View>(R.id.btnAlbumsSelectAll).setOnClickListener {
      // In SELECT mode this means "Select All" — bulk-bookmark every visible album.
      selectAllAlbums()
    }
    root.findViewById<View>(R.id.btnAlbumsDone).setOnClickListener {
      when (selectionMode) {
        AlbumsAdpt.SelectionMode.SELECT -> exitSelectionMode()
        AlbumsAdpt.SelectionMode.REARRANGE -> exitRearrangeMode()
        AlbumsAdpt.SelectionMode.NONE -> Unit
      }
    }
    updateTopBar()
  }
  /** Normal: More. Selecting: Select All + Done. Rearranging: Done. */
  private fun updateTopBar() {
    val root = view ?: return
    val normal = selectionMode == AlbumsAdpt.SelectionMode.NONE
    root.findViewById<View>(R.id.btnAlbumsMore).visibility = if (normal) View.VISIBLE else View.GONE
    root.findViewById<View>(R.id.btnAlbumsDone).visibility = if (normal) View.GONE else View.VISIBLE
    root.findViewById<View>(R.id.btnAlbumsSelectAll).visibility =
      if (selectionMode == AlbumsAdpt.SelectionMode.SELECT) View.VISIBLE else View.GONE
  }
  /** The "More" menu: a FloatWin anchored under the button, styled like the viewer's. */
  private fun showMoreMenu(anchor: View) {
    val ctx = context ?: return
    moreWindow?.dismiss()
    val win = FloatWin(ctx, anchor)
    moreWindow = win
    // Place it right under the button, aligned to the screen's right edge.
    val location = IntArray(2)
    anchor.getLocationOnScreen(location)
    val screenWidth = resources.displayMetrics.widthPixels
    val xOffset = (screenWidth - (location[0] + anchor.width)).coerceAtLeast(0) + win.dpToPx(8)
    val yOffset = location[1] + anchor.height
    win.show(
      R.layout.float_albums_more,
      ViewGroup.LayoutParams.WRAP_CONTENT,
      ViewGroup.LayoutParams.WRAP_CONTENT,
      yOffset,
      xOffset,
      Gravity.TOP or Gravity.END,
      { content ->
        content.findViewById<View>(R.id.btn_albums_bookmark).setOnClickListener {
          win.dismiss()
          if (selectionMode == AlbumsAdpt.SelectionMode.NONE) enterSelectionMode()
        }
        content.findViewById<View>(R.id.btn_albums_manage).setOnClickListener {
          win.dismiss()
          if (selectionMode == AlbumsAdpt.SelectionMode.NONE) enterSelectionMode()
        }
        content.findViewById<View>(R.id.btn_albums_view_mode).setOnClickListener {
          win.dismiss()
          showDisplaySheet()
        }
      },
      autoHide = true,
      focusable = false,
      animConfig = FloatWin.AnimationConfig(
        duration = 350,
        interpolator = AccelerateInterpolator(),
        type = FloatWin.AnimationType.SLIDE_LEFT
      )
    )
  }
  private fun showDisplaySheet() {
    val ctx = context ?: return
    displaySheet?.dismiss()
    displaySheet = AlbumDisplaySheet(
      context = ctx,
      initialMode = albumViewMode,
      spanFor = { mode -> loadSpan(mode) },
      onChanged = { mode, span -> setViewMode(mode, span) }
    ).also { it.show() }
  }
  /** In SELECT mode, bulk-bookmark every currently-visible album in one prefs write. */
  private fun selectAllAlbums() {
    val ids = adapter?.currentItems()
    ?.filterIsInstance<AlbumsAdpt.Item.Album>()
    ?.map { it.albumInfo.id }
    ?.toSet()
    .orEmpty()
    viewModel?.setBookmarked(ids, true)
  }
  /** Exposed to the adapter for fade animations when a per-item toggle changes state. */
  private fun fadeIndicator(view: View) {
    view.animate().cancel()
    view.alpha = 0.35f
    view.animate()
    .alpha(1f)
    .setDuration(120L)
    .start()
  }
  private fun enterSelectionMode() {
    selectionMode = AlbumsAdpt.SelectionMode.SELECT
    adapter?.setSelectionMode(selectionMode)
    viewModel?.setIncludeHidden(true)
    updateTopBar()
  }
  private fun exitSelectionMode() {
    selectionMode = AlbumsAdpt.SelectionMode.NONE
    adapter?.setSelectionMode(selectionMode)
    viewModel?.setIncludeHidden(false)
    updateTopBar()
  }
  // ===== VIEW MODE =====
  /** Applies a mode + column count chosen in the sheet, persists both, and updates the list. */
  private fun setViewMode(mode: AlbumViewMode, span: Int) {
    albumViewMode = mode
    albumSpan = mode.clampSpan(span)
    persistAlbumViewMode()
    applyAlbumViewMode()
  }
  private fun loadSpan(mode: AlbumViewMode): Int =
    mode.clampSpan(MainActivity.prefs.getInt(AlbumViewMode.spanPrefKey(mode), mode.defaultSpan))
  private fun restoreAlbumViewMode() {
    val prefs = MainActivity.prefs
    val saved = AlbumViewMode.parse(prefs.getString(AlbumViewMode.PREF_KEY, null))
    if (saved != null) {
      albumViewMode = saved
      albumSpan = loadSpan(saved)
      return
    }
    // First run after the Classic/Grid/List update: carry the old choice over.
    val legacy = AlbumViewMode.fromLegacy(prefs.getString(AlbumViewMode.LEGACY_PREF_KEY, null))
    albumViewMode = legacy?.first ?: AlbumViewMode.CLASSIC
    albumSpan = albumViewMode.clampSpan(legacy?.second ?: albumViewMode.defaultSpan)
  }
  private fun persistAlbumViewMode() {
    MainActivity.prefs.edit()
      ?.putString(AlbumViewMode.PREF_KEY, albumViewMode.name)
      ?.putInt(AlbumViewMode.spanPrefKey(albumViewMode), albumSpan)
      ?.apply()
  }
  /** Columns actually shown: wide screens get twice the chosen count (except List). */
  private fun effectiveSpan(): Int =
    if (albumViewMode != AlbumViewMode.LIST && isTabletOrLandscape()) albumSpan * 2 else albumSpan
  private fun applyAlbumViewMode() {
    val ryclAlbums = view?.findViewById<RecyclerView>(R.id.ryclAlbums) ?: return
    val span = effectiveSpan()
    val existing = ryclAlbums.layoutManager as? GridLayoutManager
    if (existing == null) {
      val glm = GridLayoutManager(context, span)
      adapter?.installSpanSizeLookup(glm)
      ryclAlbums.layoutManager = glm
    } else if (existing.spanCount != span) {
      existing.spanCount = span
    }
    // Item type, text sizes and thumbnail sizes all depend on the mode and span.
    adapter?.notifyDataSetChanged()
  }
  private fun isTabletOrLandscape(): Boolean {
    val metrics = resources.displayMetrics
    val widthDp = metrics.widthPixels / metrics.density
    return widthDp >= 600f ||
    resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
  }
  override fun onDestroyView() {
    super.onDestroyView()
    moreWindow?.dismiss()
    moreWindow = null
    displaySheet?.dismiss()
    displaySheet = null
    bookmarkTouchHelper?.attachToRecyclerView(null)
    // _binding = null
    adapter = null
  }
  private fun initializeViewModel() {
    val activity = activity ?: return
    viewModel = ViewModelProvider(activity)[AlbumsVM::class.java]
  }
  private fun setupRecyclerView() {
    val ryclAlbums = requireView().findViewById<RecyclerView>(R.id.ryclAlbums)
    restoreAlbumViewMode()
    val newAdapter = AlbumsAdpt(
      onAlbumClick = { albumInfo ->
        listener?.onAlbumSelected(
          Album(
            id = albumInfo.id,
            name = albumInfo.name,
            count = albumInfo.totalCount,
            thumbnailUri = albumInfo.thumbnailUri,
            relativePath = albumInfo.relativePath
          )
        )
      },
      onAlbumLongClick = { _ ->
        // Long press enters selection mode (per user request), it does NOT bookmark.
        enterSelectionMode()
      },
      viewMode = { albumViewMode },
      spanCount = { effectiveSpan() }
    )
    // Per-item callbacks for the unified SELECT mode.
    newAdapter.onBookmarkToggle = { albumInfo ->
      viewModel?.toggleBookmark(albumInfo.id)
    }
    newAdapter.onHiddenToggle = { albumInfo ->
      viewModel?.toggleHidden(albumInfo.id)
    }
    newAdapter.onIndicatorToggled = { view -> fadeIndicator(view) }
    newAdapter.onRearrangeClick = {
      if (selectionMode == AlbumsAdpt.SelectionMode.REARRANGE) {
        exitRearrangeMode()
      } else {
        enterRearrangeMode()
      }
    }
    adapter = newAdapter
    ryclAlbums.adapter = adapter
    attachBookmarkDragHelper(ryclAlbums)
    applyAlbumViewMode()
  }
  private fun enterRearrangeMode() {
    if (selectionMode == AlbumsAdpt.SelectionMode.SELECT) exitSelectionMode()
    selectionMode = AlbumsAdpt.SelectionMode.REARRANGE
    adapter?.setSelectionMode(selectionMode)
    pendingBookmarkOrder = adapter?.bookmarkAlbumPositions()
    ?.mapNotNull { adapter?.albumIdAt(it) }
    ?.toMutableList()
    updateTopBar()
    Toast.makeText(context, "Drag bookmarks to reorder", Toast.LENGTH_SHORT).show()
  }
  private fun exitRearrangeMode() {
    pendingBookmarkOrder?.let { order ->
      if (order.isNotEmpty()) viewModel?.setBookmarkOrder(order)
    }
    pendingBookmarkOrder = null
    selectionMode = AlbumsAdpt.SelectionMode.NONE
    adapter?.setSelectionMode(selectionMode)
    updateTopBar()
  }
  private fun attachBookmarkDragHelper(rv: RecyclerView) {
    bookmarkTouchHelper?.attachToRecyclerView(null)
    val callback = object : ItemTouchHelper.SimpleCallback(
      ItemTouchHelper.UP or ItemTouchHelper.DOWN or
      ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT,
      0
    ) {
      override fun isLongPressDragEnabled(): Boolean =
      selectionMode == AlbumsAdpt.SelectionMode.REARRANGE
      override fun getMovementFlags(
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder
      ): Int {
        if (selectionMode != AlbumsAdpt.SelectionMode.REARRANGE) return 0
        val pos = viewHolder.bindingAdapterPosition
        val ad = adapter ?: return 0
        if (pos !in ad.bookmarkAlbumPositions()) return 0
        val drag = ItemTouchHelper.UP or ItemTouchHelper.DOWN or
        ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
        return makeMovementFlags(drag, 0)
      }
      override fun onMove(
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
        target: RecyclerView.ViewHolder
      ): Boolean {
        val from = viewHolder.bindingAdapterPosition
        val to = target.bindingAdapterPosition
        val ad = adapter ?: return false
        if (from !in ad.bookmarkAlbumPositions() || to !in ad.bookmarkAlbumPositions()) {
          return false
        }
        if (!ad.swapItems(from, to)) return false
        // Keep pending order in sync with visual order
        val order = ad.bookmarkAlbumPositions().mapNotNull { ad.albumIdAt(it) }
        pendingBookmarkOrder = order.toMutableList()
        return true
      }
      override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit
      override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
        super.clearView(recyclerView, viewHolder)
        // Persist when the user drops an item
        pendingBookmarkOrder?.let { if (it.isNotEmpty()) viewModel?.setBookmarkOrder(it) }
      }
    }
    bookmarkTouchHelper = ItemTouchHelper(callback).also { it.attachToRecyclerView(rv) }
  }
  private fun setupSwipeRefresh() {
    val swipeRefreshAlbums = requireView().findViewById<SwipeRefreshLayout>(R.id.swipeRefreshAlbums)
    swipeRefreshAlbums.setOnRefreshListener {
      refreshAllFragments()
    }
    // Optional: set color scheme to match app theme
    swipeRefreshAlbums.setColorSchemeResources(
      R.color.clr_Prim,
      R.color.clr_Prim
    )
    // Disable SwipeRefreshLayout when toolbar is expanded/collapsed
    swipeRefreshAlbums.setEnabled(true)
  }
  private fun observeViewModel() {
    val vm = viewModel ?: return
    val swipeRefreshAlbums = requireView().findViewById<SwipeRefreshLayout>(R.id.swipeRefreshAlbums)
    viewLifecycleOwner.lifecycleScope.launch {
      viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
        launch {
          vm.sectionedAlbums.collect { items ->
            adapter?.submitList(items)
          }
        }
        launch {
          vm.error.collect { error ->
            error?.let {
              Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            }
          }
        }
        launch {
          vm.isLoading.collect { loading ->
            swipeRefreshAlbums.isRefreshing = loading
            // Show/hide horizontal progress bar under toolbar
            val progressBarAlbums = view?.findViewById<ProgressBar>(R.id.progressBarAlbums)
            progressBarAlbums?.visibility = if (loading) View.VISIBLE else View.GONE
          }
        }
      }
    }
  }
  /**
   * Refresh both Albums and Photos fragments (Task 4).
   * Also kicks MediaScanner on common media roots so files added externally
   * (File Manager, another gallery, etc.) become visible in MediaStore queries.
   */
  fun refreshAllFragments() {
    triggerMediaScanOnCommonRoots()
    viewModel?.refreshAll()
    (activity as? MainActivity)?.let { act ->
      act.refreshPhotosFragment()
    }
  }
  /**
   * Walk a small set of well-known media roots and ask MediaScanner to re-index
   * them. This is what makes the refresh pick up files added by other apps.
   * Safe to call repeatedly; failures are logged but never thrown.
   */
  private fun triggerMediaScanOnCommonRoots() {
    val roots = listOf(
      Environment.DIRECTORY_DCIM,
      Environment.DIRECTORY_PICTURES,
      Environment.DIRECTORY_MOVIES,
      Environment.DIRECTORY_DOWNLOADS,
    )
    val paths = roots.mapNotNull { dir ->
      val f = Environment.getExternalStorageDirectory()
      if (f.exists()) f.getAbsolutePath() else null
    }
    if (paths.isEmpty()) return
    try {
      MediaScannerConnection.scanFile(
        context?.applicationContext,
        paths.toTypedArray(),
        // Mime hints MUST line up 1:1 with `paths` order:
        // DCIM -> image/*, Pictures -> image/*, Movies -> video/*, Downloads -> null.
        arrayOf("image/*", "image/*", "video/*", null),
        null
      )
    } catch (e: Exception) {
      // MediaScanner can occasionally fail on permission-less contexts; the
      // MediaStore query itself will still run, so this is non-fatal.
      android.util.Log.w("AlbumsFrg", "MediaScanner scan failed", e)
    }
  }
  fun loadAlbums() {
    viewModel?.loadAlbums()
  }
}
