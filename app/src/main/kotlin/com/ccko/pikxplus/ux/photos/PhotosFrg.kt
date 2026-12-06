@file:Suppress("kt.usePropertyAccess")
package com.ccko.pikxplus.ux.photos
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.StaggeredGridLayoutManager
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy
import com.bumptech.glide.request.RequestOptions
import com.ccko.pikxplus.MainActivity
import com.ccko.pikxplus.R
import com.ccko.pikxplus.shared.SharedVM
import com.ccko.pikxplus.shared.data.MSRepo
import com.ccko.pikxplus.shared.data.MediaBrowseFilter
import com.ccko.pikxplus.shared.data.MediaItems
import com.ccko.pikxplus.shared.utils.FloatWin
import com.ccko.pikxplus.ux.photos.PhotosAdpt
import com.ccko.pikxplus.ux.photos.PhotosVM
import com.google.android.material.appbar.CollapsingToolbarLayout
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import me.zhanghai.android.fastscroll.DefaultAnimationHelper
import me.zhanghai.android.fastscroll.FastScrollerBuilder
/**
 * PhotosFrg — Displays grid/list of media from the selected album.
 * Key behaviours:
 *   - Always opens at the top of the list (position 0) on first load.
 *   - Tracks ImgFrg's current swipe position in real time via SharedVM
 *     and highlights that item in the grid — without scrolling.
 *   - Scrolls to the last-viewed item only when RETURNING from ImgFrg
 *     (i.e. when ImgFrg sends its fragment result on close).
 */
class PhotosFrg : Fragment() {
  companion object {
    private const val TAG = "PhotosFragment"
    private const val PREF_LAST_ALBUM_ID = "last_album_id"
    private const val PREF_LAST_ALBUM_NAME = "last_album_name"
    private const val PREF_LAST_ALBUM_REL = "last_album_relative_path"
    private const val PREF_KEY_SORT_MODE = "photos_sort_mode"
    private const val PREF_KEY_VIEW_MODE = "photos_grid_span"
    /** Dimmed look for sort options the current collection cannot honour. */
    private const val DISABLED_SORT_ALPHA = 0.4f
  }
  // ===== VIEWS =====
  private lateinit var recyclerView:    RecyclerView
  // ===== VIEW MODELS =====
  private lateinit var photosViewModel: PhotosVM
  private lateinit var sharedViewModel: SharedVM
  // ===== ADAPTER =====
  private lateinit var adapter:         PhotosAdpt
  // ===== HEADER =====
  private lateinit var toolbar:           Toolbar
  private lateinit var collapsingToolbar: CollapsingToolbarLayout
  private lateinit var headerImage:       ImageView
  private lateinit var sortButton:        ImageButton
  private lateinit var viewModeButton:    ImageButton
  private lateinit var btnScrollTop:      ImageButton
  // ===== STATE =====
  private var albumId:    String? = null
  private var albumName:  String? = null
  private var folderName: String? = null
  private var floatingWindow: FloatWin? = null
  private var filterSnackbar: Snackbar? = null
  private var activeFilter: MediaBrowseFilter? = null
  private var parallaxEnabled = false
  private var sensorManager: SensorManager? = null
  private var accelerometer: Sensor? = null
  private var headerImgW = 0
  private var headerImgH = 0
  private var lowPassX = 0f
  private var lowPassY = 0f
  /**
   * Parallax under centerCrop: the image always fully covers the header.
   * Translation is only allowed on axes with overflow (half of scaledSize - viewSize).
   * Example: 1000×500 into a square header → scaled to fill height → horizontal overflow only → X travel, Y locked at 0.
   * Example: 500×1000 into a square header → vertical overflow only → Y travel, X locked at 0.
   * Clamping guarantees edges never pull inward past the view bounds.
   */
  private val parallaxListener = object : SensorEventListener {
    override fun onSensorChanged(event: SensorEvent?) {
      if (!parallaxEnabled || event == null) return
      val vw = headerImage.width.toFloat()
      val vh = headerImage.height.toFloat()
      if (vw <= 0f || vh <= 0f || headerImgW <= 0 || headerImgH <= 0) return
      val alpha = 0.12f
      lowPassX += alpha * (event.values[0] - lowPassX)
      lowPassY += alpha * (event.values[1] - lowPassY)
      val slop = 0.5f
      // val slop = 0.2f
      val tiltX = if (kotlin.math.abs(lowPassX) < slop) 0f else lowPassX
      val tiltY = if (kotlin.math.abs(lowPassY) < slop) 0f else lowPassY
      val imgAr = headerImgW.toFloat() / headerImgH.toFloat()
      val viewAr = vw / vh
      // centerCrop scale: cover the view, overflow the long side
      val scaledW: Float
      val scaledH: Float
      if (imgAr > viewAr) {
        scaledH = vh
        scaledW = vh * imgAr
      } else if (imgAr < viewAr) {
        scaledW = vw
        scaledH = vw / imgAr
      } else {
        scaledW = vw
        scaledH = vh
      }
      val maxShiftX = ((scaledW - vw) / 2f).coerceAtLeast(0f)
      val maxShiftY = ((scaledH - vh) / 2f).coerceAtLeast(0f)
      val maxTilt = 4.0f
      // Lock the non-overflow axis so sides never creep inward
      val tx = if (maxShiftX > 0.5f) {
        (-(tiltX / maxTilt) * maxShiftX).coerceIn(-maxShiftX, maxShiftX)
      } else 0f
      val ty = if (maxShiftY > 0.5f) {
        ((tiltY / maxTilt) * maxShiftY).coerceIn(-maxShiftY, maxShiftY)
      } else 0f
      headerImage.translationX = tx
      headerImage.translationY = ty
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
  }
  private val nextBatch = 200
  private var currentSpanCount = 3
  private var isGridView = true
  private var photoViewMode: PhotoViewMode = PhotoViewMode.GRID
  private var showDateSeparators = false
  /** When true, sort/view prefs are stored under the current album id. */
  private var scopeToAlbumOnly = false
  // private val webpCachePrefKey = "webpanimcache" // base key
  private val detectionInProgress = mutableSetOf<String>()
  private val webpCache by lazy { requireContext().getSharedPreferences("webp_cache", 0) }
  private val msRepo by lazy { MSRepo(requireContext()) }
  // private val webpSemaphore = java.util.concurrent.Semaphore(1) // allow 3 concurrent detections
  private val webpSemaphore = kotlinx.coroutines.sync.Semaphore(3)
  private var hasScrolledToTopOnce = false
  /** Scroll position to restore after returning from the viewer. */
  private var savedScrollIndex = -1
  private var savedScrollOffset = 0
  private var lastViewedMediaIndex = -1
  private var pendingRestoreAfterViewer = false
  // ===== LIFECYCLE =====
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // (activity as? AppCompatActivity)?.supportActionBar?.hide()
    arguments?.let {
      albumId = it.getString("album_id")
      albumName = it.getString("album_name")
      folderName = it.getString("folder_name")
    }
    // Restore grid span from prefs early (before RecyclerView is created)
    restoreGridSpan()
    // Restore album if no args were passed
    if (albumId.isNullOrEmpty() && albumName.isNullOrEmpty()) {
      restoreLastAlbum()
    }
  }
  override fun onCreateView(
    inflater: LayoutInflater,
    container: ViewGroup?,
    savedInstanceState: Bundle?
  ): View {
    val view = inflater.inflate(R.layout.frg_photos, container, false)
    recyclerView = view.findViewById(R.id.recyclerViewPhotos)
    toolbar = view.findViewById(R.id.toolbar)
    collapsingToolbar = view.findViewById(R.id.collapsingToolbar)
    collapsingToolbar.title = albumName ?: "Photos"  // Set initial title
    return view
  }
  override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
    super.onViewCreated(view, savedInstanceState)
    headerImage = view.findViewById(R.id.headerImage)
    sortButton = view.findViewById(R.id.sortButton)
    viewModeButton = view.findViewById(R.id.viewModeButton)
    btnScrollTop = view.findViewById(R.id.btnScrollTop)
    photosViewModel = ViewModelProvider(requireActivity())[PhotosVM::class.java]
    sharedViewModel = ViewModelProvider(requireActivity())[SharedVM::class.java]
    setupRecyclerView()
    setupAdapter()
    setupFastScroller()
    setupScrollTopButton()
    observeViewModel()
    observeSharedViewModel()
    observeSettings()
    restoreSortMode()
    // Restore sort mode AFTER ViewModel is initialized
    val hasAlbum = !albumId.isNullOrEmpty() || !folderName.isNullOrEmpty()
    if (hasAlbum) {
      photosViewModel.setAlbumData(albumId, albumName, folderName)
    } else {
      Toast.makeText(context, "No album selected", Toast.LENGTH_SHORT).show()
    }
    sortButton.setOnClickListener { showSortPopup(sortButton) }
    viewModeButton.setOnClickListener { showViewModePopup(viewModeButton) }
  }
  override fun onResume() {
    super.onResume()
    setupParallax()
    // Re-show the filter snackbar when returning to Photos with an active filter
    activeFilter?.let { showFilterSnackbar(it) }
    ?: sharedViewModel.filter.value?.let { showFilterSnackbar(it) }
  }
  private fun setupParallax() {
    // Reset filter variables to prevent a jarring snap on Resume
    lowPassX = 0f
    lowPassY = 0f
    sensorManager = requireContext().getSystemService(Context.SENSOR_SERVICE) as SensorManager
    accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    if (accelerometer == null) {
      // Log.e("PIKX+", "Accelerometer sensor NOT found on this device!")
    } else {
      sensorManager?.registerListener(parallaxListener, accelerometer, SensorManager.SENSOR_DELAY_GAME)
    }
  }
  override fun onPause() {
    super.onPause()
    sensorManager?.unregisterListener(parallaxListener)
    floatingWindow?.dismiss()
    // Dismiss only the visual bar; keep [activeFilter] so onResume can restore it
    filterSnackbar?.dismiss()
    filterSnackbar = null
  }
  override fun onDestroyView() {
    super.onDestroyView()
    filterSnackbar?.dismiss()
    filterSnackbar = null
    floatingWindow = null
  }
  // ===== SETUP =====
  private fun setupRecyclerView() {
    recyclerView.layoutManager = buildLayoutManager()
    recyclerView.setHasFixedSize(false)
    recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
        override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
          val lastVisible = when (val lm = rv.layoutManager) {
            is GridLayoutManager -> lm.findLastVisibleItemPosition()
            is StaggeredGridLayoutManager -> {
              val into = IntArray(lm.spanCount)
              lm.findLastVisibleItemPositions(into).maxOrNull() ?: 0
            }
            else -> return
          }
          if (lastVisible >= (rv.adapter?.itemCount ?: 0) - nextBatch) {
            photosViewModel.loadMore()
          }
          updateScrollTopVisibility(rv)
        }
    })
    recyclerView.scrollToPosition(0)
  }
  private fun buildLayoutManager(): RecyclerView.LayoutManager {
    val span = currentSpanCount.coerceIn(2, 6)
    return when (photoViewMode) {
      PhotoViewMode.LIST -> GridLayoutManager(context, 1)
      PhotoViewMode.MOSAIC ->
      // Staggered columns pack variable-height cells with less empty band space
      StaggeredGridLayoutManager(span, StaggeredGridLayoutManager.VERTICAL)
      PhotoViewMode.GRID -> GridLayoutManager(context, span).also { lm ->
        lm.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
          override fun getSpanSize(position: Int): Int =
          adapter?.spanSizeFor(position, lm.spanCount) ?: 1
        }
      }
    }
  }
  private fun setupAdapter() {
    adapter = PhotosAdpt(
      onMediaClick = { position -> openImgFrg(position) },
      detectWebP = { item -> detectWebPForItem(item) }
    )
    recyclerView.adapter = adapter
    applyPhotoViewMode()
  }
  /** Attaches the draggable fast-scroll thumb (me.zhanghai.android.fastscroll). */
  private fun setupFastScroller() {
    if (!this::recyclerView.isInitialized) return
    // Works for GridLayoutManager and StaggeredGridLayoutManager (both report scroll range)
    recyclerView.isVerticalScrollBarEnabled = false
    val density = resources.displayMetrics.density
    val trackDrawable = GradientDrawable().apply {
      shape = GradientDrawable.RECTANGLE
      cornerRadius = 8f * density
      setColor(Color.argb(80, 180, 180, 180))
      setSize((7 * density).toInt(), 1)
      // setColor(Color.TRANSPARENT) // Track — transparent
      // setSize(0, 1)               // 0 width = invisible; height just needs to be >= 0
    }
    val animHelper = object : DefaultAnimationHelper(recyclerView) {
      override fun isScrollbarAutoHideEnabled() = true
      override fun getScrollbarAutoHideDelayMillis() = 7000  // Auto-hide delay - ms
    }
    // Thumb
    // Option A: load from a PNG drawable (BitmapDrawable always has positive intrinsic size)
    // val thumbDrawable = ContextCompat.getDrawable(requireContext(), R.drawable.seekbar_thumb)!!
    // Option B: programmatic shape (width/height controlled by setSize in pixels)
    val thumbDrawable = GradientDrawable().apply {
      ContextCompat.getDrawable(requireContext(), R.drawable.seekbar_thumb)!!
      shape = GradientDrawable.RECTANGLE
      cornerRadius = 4f * density
      setColor(Color.argb(160, 96, 0, 32))   // adjust alpha (0–255) for transparency
      setSize((20 * density).toInt(), (44 * density).toInt())  // 5dp wide, 44dp tall
    }
    FastScrollerBuilder(recyclerView)
    .useDefaultStyle()
    .setPadding(0, 8, 12, 8)
    .setTrackDrawable(trackDrawable)
    .setThumbDrawable(thumbDrawable)
    .apply {animHelper}
    // .setAnimationHelper(animHelper)
    .build()
  }
  /** Wires the scroll-to-top button's click behavior. Visibility is handled in updateScrollTopVisibility(). */
  private fun setupScrollTopButton() {
    btnScrollTop.setOnClickListener {
      val firstVisible = when (val lm = recyclerView.layoutManager) {
        is GridLayoutManager -> lm.findFirstVisibleItemPosition()
        is StaggeredGridLayoutManager -> {
          val into = IntArray(lm.spanCount)
          lm.findFirstVisibleItemPositions(into).minOrNull() ?: 0
        }
        else -> 0
      }
      if (firstVisible > 40) {
        // Long lists: jump close instantly, then smooth-scroll the last bit.
        recyclerView.scrollToPosition(40)
        recyclerView.post { recyclerView.smoothScrollToPosition(0) }
      } else {
        recyclerView.smoothScrollToPosition(0)
      }
    }
  }
  /** Shows the button once scrolled past roughly one screen; hides near the top. */
  private fun updateScrollTopVisibility(rv: RecyclerView) {
    // StaggeredGrid often reports 0 for computeVerticalScrollOffset — use position too
    val offset = rv.computeVerticalScrollOffset()
    val firstVisible = when (val lm = rv.layoutManager) {
      is GridLayoutManager -> lm.findFirstVisibleItemPosition()
      is StaggeredGridLayoutManager -> {
        val into = IntArray(lm.spanCount.coerceAtLeast(1))
        lm.findFirstVisibleItemPositions(into).filter { it >= 0 }.minOrNull() ?: 0
      }
      else -> 0
    }
    val scrolledPastThreshold = offset > rv.height || firstVisible > (currentSpanCount.coerceAtLeast(2) * 2)
    if (scrolledPastThreshold && btnScrollTop.visibility != View.VISIBLE) {
      btnScrollTop.visibility = View.VISIBLE
      btnScrollTop.alpha = 0f
      btnScrollTop.animate().alpha(1f).setDuration(200).start()
      relayoutFilterSnackbar()
    } else if (!scrolledPastThreshold && btnScrollTop.visibility != View.GONE) {
      btnScrollTop.animate().alpha(0f).setDuration(200)
      .withEndAction {
        btnScrollTop.visibility = View.GONE
        relayoutFilterSnackbar()
      }
      .start()
    }
  }
  private fun initHeader(name: String?, mediaList: List<MediaItems>) {
    collapsingToolbar.title = name ?: "Album"
    // Reset parallax state so a new cover doesn't inherit the previous offset
    headerImage.translationX = 0f
    headerImage.translationY = 0f
    lowPassX = 0f
    lowPassY = 0f
    if (mediaList.isNotEmpty()) {
      val firstItem = mediaList.first()
      headerImgW = firstItem.width.coerceAtLeast(1)
      headerImgH = firstItem.height.coerceAtLeast(1)
      val staticOptions = RequestOptions().decode(Bitmap::class.java) // Forces static decoding
      val headerRequest = Glide.with(headerImage.context).load(firstItem.uri)
      if (firstItem.isVideo()) headerRequest.frame(0)
      headerRequest
      .apply(staticOptions)
      .override(headerImage.width.coerceAtLeast(800), headerImage.height.coerceAtLeast(800))
      .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
      .downsample(DownsampleStrategy.FIT_CENTER)
      .encodeQuality(60)
      .into(headerImage)
    } else {
      headerImage.setImageResource(R.drawable.ic_broken_image)
      headerImgW = 0
      headerImgH = 0
    }
  }
  // ===== OBSERVERS =====
  private fun observeViewModel() {
    // Observe media list
    lifecycleScope.launch {
      photosViewModel.mediaList.collectLatest { mediaList ->
        val headerName = photosViewModel.getCurrentAlbumName() ?: albumName
        // Defer adapter updates to avoid IllegalStateException during layout/scroll
        if (!recyclerView.isComputingLayout) {
          adapter.submitListAdpt(mediaList)
          batchResolveCachedWebPs(mediaList)
          initHeader(headerName, mediaList)
        } else {
          recyclerView.post {
            adapter.submitListAdpt(mediaList)
            batchResolveCachedWebPs(mediaList)
            initHeader(headerName, mediaList)
          }
        }
        if (!hasScrolledToTopOnce && mediaList.isNotEmpty()) {
          recyclerView.scrollToPosition(0)
          hasScrolledToTopOnce = true
        }
      }
    }
    lifecycleScope.launch {
      photosViewModel.isLoading.collectLatest { isLoading ->
        // Optional: Show/hide progress bar, e.g., via a ProgressBar in XML
        // recyclerView.visibility = if (isLoading) View.INVISIBLE else View.VISIBLE
      }
    }
  }
  private fun observeSettings() {
    val repo = (activity as? MainActivity)?.settingsRepo ?: return
    lifecycleScope.launch {
      launch {
        repo.genKeepScreenOn.collectLatest { enabled ->
          android.util.Log.d("PIKX+", "KeepScreenOn flow emitted: $enabled")
        }
      }
      launch {
        repo.imgThumbQuality.collectLatest { qualityStr ->
          val quality = when (qualityStr) {
            "low" -> 30
            "high" -> 100
            else -> 60 // "medium"
          }
          adapter.setThumbnailQuality(quality)
        }
      }
      launch {
        repo.imgHeaderEnabled.collectLatest { enabled ->
          sortButton.visibility = if (enabled) View.VISIBLE else View.GONE
          viewModeButton.visibility = if (enabled) View.VISIBLE else View.GONE
          if (!enabled) {
            headerImage.translationX = 0f
            headerImage.translationY = 0f
          }
        }
      }
      launch {
        repo.imgParallaxEnabled.collectLatest { enabled ->
          Log.d("PIKX+", "Parallax enabled flow emission: $enabled")
          parallaxEnabled = enabled
          if (!enabled) {
            headerImage.translationX = 0f
            headerImage.translationY = 0f
          }
        }
      }
    }
  }
  private fun batchResolveCachedWebPs(list: List<MediaItems>) {
    val webpItems = list.filter { it.mimeType == "image/webp" && !it.isAnimated() }
    if (webpItems.isEmpty()) return
    lifecycleScope.launch(Dispatchers.IO) {
      val animatedIds = webpItems
      .filter { item ->
        val key = "${item.id}:${item.dateModified}"
        webpCache.contains(key) && webpCache.getBoolean(key, false)
      }
      .map { it.id }
      .toSet()
      if (animatedIds.isNotEmpty()) {
        withContext(Dispatchers.Main) {
          photosViewModel.markItemsAnimated(animatedIds)
        }
      }
    }
  }
  private fun observeSharedViewModel() {
    // Filter from SearchFrg
    lifecycleScope.launch {
      sharedViewModel.filter.collectLatest { filter ->
        activeFilter = filter
        photosViewModel.setFilter(filter)
        if (filter != null && isResumed) {
          showFilterSnackbar(filter)
        } else {
          filterSnackbar?.dismiss()
          filterSnackbar = null
        }
      }
    }
    // Deletion notification from ImgFrg
    lifecycleScope.launch {
      sharedViewModel.deletedPosition.collectLatest { position ->
        position?.let {
          sharedViewModel.clearDeletedPosition()
          photosViewModel.refresh()
        }
      }
    }
    // Rename from viewer: patch grid name immediately
    lifecycleScope.launch {
      sharedViewModel.itemRenamed.collectLatest { patch ->
        patch?.let {
          photosViewModel.patchItemName(it.id, it.newName)
          sharedViewModel.clearItemRenamed()
        }
      }
    }
    // Copy/move completed in viewer — reload current album page
    lifecycleScope.launch {
      sharedViewModel.libraryEpoch.collectLatest { epoch ->
        if (epoch > 0) photosViewModel.refresh()
      }
    }
    // Track ImgFrg's current swipe index in real time.
    // Highlights the corresponding thumbnail in the grid — without scrolling.
    // ImgFrg must call sharedViewModel.setCurrentViewingIndex(index) on each swipe.
    lifecycleScope.launch {
      sharedViewModel.currentViewingIndex.collectLatest { index ->
        if (index >= 0) lastViewedMediaIndex = index
        adapter.setCurrentViewingIndex(index)
        // When the viewer closes (index → -1), restore grid scroll near the left item.
        if (index < 0 && pendingRestoreAfterViewer) {
          pendingRestoreAfterViewer = false
          restoreScrollAfterViewer()
        }
      }
    }
    lifecycleScope.launch {
      sharedViewModel.isViewerActive.collectLatest { active ->
        if (!active && pendingRestoreAfterViewer) {
          pendingRestoreAfterViewer = false
          restoreScrollAfterViewer()
        }
      }
    }
  }
  private fun captureScrollForViewer(openedMediaIndex: Int) {
    val lm = recyclerView.layoutManager as? GridLayoutManager ?: return
    savedScrollIndex = lm.findFirstVisibleItemPosition()
    val first = recyclerView.findViewHolderForAdapterPosition(savedScrollIndex)?.itemView
    savedScrollOffset = first?.top ?: 0
    lastViewedMediaIndex = openedMediaIndex
    pendingRestoreAfterViewer = true
  }
  private fun restoreScrollAfterViewer() {
    val targetMedia = lastViewedMediaIndex
    recyclerView.post {
      val lm = recyclerView.layoutManager as? GridLayoutManager ?: return@post
      if (targetMedia >= 0) {
        // Map media index → adapter position (accounts for date headers)
        val adapterPos = (0 until (adapter?.itemCount ?: 0)).firstOrNull {
          adapter?.getMediaIndex(it) == targetMedia
        } ?: savedScrollIndex
        if (adapterPos >= 0) {
          lm.scrollToPositionWithOffset(adapterPos, 0)
          return@post
        }
      }
      if (savedScrollIndex >= 0) {
        lm.scrollToPositionWithOffset(savedScrollIndex, savedScrollOffset)
      }
    }
  }
  // ===== DATA =====
  /** Called externally (e.g. from MainActivity) to reload. */
  fun loadAlbumPhotos() {
    hasScrolledToTopOnce = false
    sharedViewModel.clearDeletedPosition()
    photosViewModel.refresh()
  }
  /** Called from AlbumsFrg when a new album is selected. */
  fun setAlbumData(albumId: String?, albumName: String?, folderName: String?) {
    this.albumId = albumId
    this.albumName = albumName
    this.folderName = folderName
    hasScrolledToTopOnce = false
    // Reload sort/view prefs that may be album-scoped
    scopeToAlbumOnly = false
    restoreSortMode()
    restoreGridSpan()
    if (::adapter.isInitialized) applyPhotoViewMode()
    photosViewModel.setAlbumData(albumId, albumName, folderName)
  }
  // ===== VIEWER =====
  private fun openImgFrg(position: Int) {
    val mediaList = photosViewModel.getCurrentMediaList()
    if (mediaList.isEmpty() || position !in mediaList.indices) return
    captureScrollForViewer(position)
    // Phase 3: dedicated ImageViewerActivity (excludeFromRecents).
    val snap = photosViewModel.getPagingSnapshot()
    com.ccko.pikxplus.viewers.img.ImgSessionHandoff.place(
      media = mediaList,
      initialIndex = position,
      albumId = snap.albumId,
      albumName = snap.albumName,
      folderName = snap.folderName,
      totalCount = snap.totalCount,
      hasMore = snap.hasMore,
      cursor = snap.cursor,
      sort = snap.sort,
      filter = snap.filter
    )
    com.ccko.pikxplus.viewers.ViewerIntents.openImageSession(requireContext(), position)
  }
  // ===== SORT POPUP =====
  private fun showSortPopup(anchor: View) {
    val ctx = context ?: return
    floatingWindow = FloatWin(ctx, anchor)
    val widthPx = (240 * resources.displayMetrics.density).toInt()
    floatingWindow?.show(
      R.layout.float_photos_so,
      widthPx,
      ViewGroup.LayoutParams.WRAP_CONTENT,
      0,
      20,
      Gravity.START,
      { content ->
        setupSortRowLogic(content, R.id.btnSo_name, R.id.arrow_name,
          PhotosVM.SortMode.NAME_ASC, PhotosVM.SortMode.NAME_DESC)
        setupSortRowLogic(content, R.id.btnSo_date, R.id.arrow_date,
          PhotosVM.SortMode.DATE_DESC, PhotosVM.SortMode.DATE_ASC)
        setupSortRowLogic(content, R.id.btnSo_size, R.id.arrow_size,
          PhotosVM.SortMode.SIZE_DESC, PhotosVM.SortMode.SIZE_ASC)
        setupRandomSortRow(content)
        wireScopeCheckbox(content)
      },
      false,
      focusable = false,
      FloatWin.AnimationConfig(
        duration = 600,
        interpolator = AccelerateInterpolator(),
        type = FloatWin.AnimationType.SLIDE_DOWN
      )
    )
  }
  private fun setupRandomSortRow(content: View) {
    val row = content.findViewById<View>(R.id.btnSo_random) ?: return
    val check = content.findViewById<ImageView>(R.id.check_random)
    val active = photosViewModel.getCurrentSortMode() == PhotosVM.SortMode.RANDOM
    check?.alpha = if (active) 1f else 0f
    // val supported = photosViewModel.isSortSupported(PhotosVM.SortMode.RANDOM)
    // row.alpha = if (supported) 1f else DISABLED_SORT_ALPHA
    row.setOnClickListener {
      /*if (!supported) {
        showSortUnavailableHint()
        return@setOnClickListener
      }*/
      if (!photosViewModel.setSortMode(PhotosVM.SortMode.RANDOM)) return@setOnClickListener
      // photosViewModel.setSortMode(PhotosVM.SortMode.RANDOM)
      saveSortMode(PhotosVM.SortMode.RANDOM)
      hasScrolledToTopOnce = false
      floatingWindow?.updateContent { newContent ->
        setupSortRowLogic(newContent, R.id.btnSo_name, R.id.arrow_name,
          PhotosVM.SortMode.NAME_ASC, PhotosVM.SortMode.NAME_DESC)
        setupSortRowLogic(newContent, R.id.btnSo_date, R.id.arrow_date,
          PhotosVM.SortMode.DATE_DESC, PhotosVM.SortMode.DATE_ASC)
        setupSortRowLogic(newContent, R.id.btnSo_size, R.id.arrow_size,
          PhotosVM.SortMode.SIZE_DESC, PhotosVM.SortMode.SIZE_ASC)
        setupRandomSortRow(newContent)
        updateAllArrows(newContent)
      }
    }
  }
  private fun updateAllArrows(content: View) {
    val currentMode = photosViewModel.getCurrentSortMode()
    val arrows = listOf(
      Pair(R.id.arrow_name, currentMode == PhotosVM.SortMode.NAME_ASC || currentMode == PhotosVM.SortMode.NAME_DESC),
      Pair(R.id.arrow_date, currentMode == PhotosVM.SortMode.DATE_ASC || currentMode == PhotosVM.SortMode.DATE_DESC),
      Pair(R.id.arrow_size, currentMode == PhotosVM.SortMode.SIZE_ASC || currentMode == PhotosVM.SortMode.SIZE_DESC)
    )
    content.findViewById<ImageView>(R.id.check_random)?.alpha =
    if (currentMode == PhotosVM.SortMode.RANDOM) 1f else 0f
    arrows.forEach { (id, isVisible) ->
      val arrow = content.findViewById<ImageView>(id)
      arrow.alpha = if (isVisible) 1.0f else 0f
    }
  }
  private fun setupSortRowLogic(
    content:  View,
    rowId:    Int,
    arrowId:  Int,
    ascMode:  PhotosVM.SortMode,
    descMode: PhotosVM.SortMode
  ) {
    val row = content.findViewById<View>(rowId)
    val arrow = content.findViewById<ImageView>(arrowId)
    val currentMode = photosViewModel.getCurrentSortMode()
    val isCurrent = currentMode == ascMode || currentMode == descMode
    arrow.rotation = if (currentMode == ascMode) 0f else 180f
    arrow.alpha = if (isCurrent) 1.0f else 0f
    // val supported = photosViewModel.isSortSupported(ascMode)
    // row.alpha = if (supported) 1f else DISABLED_SORT_ALPHA
    row.setOnClickListener {
      /* if (!supported) {
        showSortUnavailableHint()
        return@setOnClickListener
      } */
      val newMode = if (photosViewModel.getCurrentSortMode() == ascMode) descMode else ascMode
      // photosViewModel.setSortMode(newMode)
      if (!photosViewModel.setSortMode(newMode)) return@setOnClickListener
      saveSortMode(newMode)
      hasScrolledToTopOnce = false
      // Refresh popup UI in-place
      floatingWindow?.updateContent { newContent ->
        setupSortRowLogic(newContent, rowId, arrowId, ascMode, descMode)
        updateAllArrows(newContent)
      }
    }
  }
  /** Name and Random need a fully loaded collection; All Media is paged. */
  private fun showSortUnavailableHint() {
    val ctx = context ?: return
    android.widget.Toast.makeText(
      ctx, "Only available inside an album", android.widget.Toast.LENGTH_SHORT
    ).show()
  }
  // ===== VIEW MODE POPUP =====
  private fun showViewModePopup(anchor: View) {
    val ctx = context ?: return
    floatingWindow = FloatWin(ctx, anchor)
    val widthPx = (260 * resources.displayMetrics.density).toInt()
    floatingWindow?.show(
      R.layout.float_photos_vm,
      widthPx,
      ViewGroup.LayoutParams.WRAP_CONTENT,
      0,
      20,
      Gravity.END,
      { content ->
        val countTxt = content.findViewById<TextView>(R.id.txt_grid_count)
        countTxt.text = currentSpanCount.coerceIn(2, 6).toString()
        // Whole Grid row selects GRID mode; +/- adjust density
        content.findViewById<View>(R.id.row_grid)?.setOnClickListener {
          photoViewMode = PhotoViewMode.GRID
          if (currentSpanCount < 2) currentSpanCount = 3
          applyPhotoViewMode()
        }
        content.findViewById<View>(R.id.btn_grid_plus).setOnClickListener {
          photoViewMode = PhotoViewMode.GRID
          if (currentSpanCount < 6) currentSpanCount++
          applyPhotoViewMode()
          countTxt.text = currentSpanCount.toString()
        }
        content.findViewById<View>(R.id.btn_grid_minus).setOnClickListener {
          photoViewMode = PhotoViewMode.GRID
          if (currentSpanCount > 2) currentSpanCount--
          applyPhotoViewMode()
          countTxt.text = currentSpanCount.toString()
        }
        // Mosaic: same density control as Grid (span 2–6), aspect-based cell height
        val mosaicCount = content.findViewById<TextView>(R.id.txt_mosaic_count)
        mosaicCount?.text = currentSpanCount.coerceIn(2, 6).toString()
        content.findViewById<View>(R.id.row_mosaic)?.apply {
          alpha = 1f
          setOnClickListener {
            photoViewMode = PhotoViewMode.MOSAIC
            applyPhotoViewMode()
          }
        }
        content.findViewById<View>(R.id.btn_mosaic_plus)?.setOnClickListener {
          photoViewMode = PhotoViewMode.MOSAIC
          if (currentSpanCount < 6) currentSpanCount++
          applyPhotoViewMode()
          mosaicCount?.text = currentSpanCount.toString()
          // countTxt.text = currentSpanCount.toString()
        }
        content.findViewById<View>(R.id.btn_mosaic_minus)?.setOnClickListener {
          photoViewMode = PhotoViewMode.MOSAIC
          if (currentSpanCount > 2) currentSpanCount--
          applyPhotoViewMode()
          mosaicCount?.text = currentSpanCount.toString()
          // countTxt.text = currentSpanCount.toString()
        }
        content.findViewById<View>(R.id.btn_view_list).setOnClickListener {
          photoViewMode = PhotoViewMode.LIST
          applyPhotoViewMode()
          floatingWindow?.dismiss()
        }
        // Optional date separators toggle
        content.findViewById<View>(R.id.row_date_separators)?.let { row ->
          row.visibility = View.VISIBLE
          val check = content.findViewById<android.widget.CheckBox>(R.id.chk_date_separators)
          check?.isChecked = showDateSeparators
          row.setOnClickListener {
            showDateSeparators = !showDateSeparators
            check?.isChecked = showDateSeparators
            MainActivity.prefs?.edit()
            ?.putBoolean(PhotoViewMode.PREF_KEY_DATE_SEPARATORS, showDateSeparators)
            ?.apply()
            applyPhotoViewMode()
          }
        }
        wireScopeCheckbox(content)
      },
      false,
      focusable = false,
      FloatWin.AnimationConfig(
        duration = 600,
        interpolator = AccelerateInterpolator(),
        type = FloatWin.AnimationType.SLIDE_DOWN
      )
    )
  }
  // ===== GRID / MOSAIC / LIST =====
  private fun applyPhotoViewMode() {
    isGridView = photoViewMode.isGridLike
    // Rebuild LM when switching Grid ↔ Mosaic (different layout manager types)
    val needRebuild = when (photoViewMode) {
      PhotoViewMode.MOSAIC -> recyclerView.layoutManager !is StaggeredGridLayoutManager
      PhotoViewMode.GRID, PhotoViewMode.LIST -> recyclerView.layoutManager !is GridLayoutManager
    }
    if (needRebuild) {
      recyclerView.layoutManager = buildLayoutManager()
    } else {
      when (val lm = recyclerView.layoutManager) {
        is GridLayoutManager -> {
          val span = if (photoViewMode == PhotoViewMode.LIST) 1
          else currentSpanCount.coerceIn(2, 6)
          lm.spanCount = span
          lm.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int =
            adapter?.spanSizeFor(position, span) ?: 1
          }
        }
        is StaggeredGridLayoutManager -> {
          lm.spanCount = currentSpanCount.coerceIn(2, 6)
        }
      }
    }
    adapter?.setViewMode(photoViewMode, currentSpanCount)
    adapter?.setShowDateSeparators(
      showDateSeparators && photoViewMode != PhotoViewMode.LIST
    )
    saveGridSpan()
    // Fast scroller is bound to the current LayoutManager; rebuild after Grid↔Mosaic swaps
    if (this::recyclerView.isInitialized) {
      setupFastScroller()
    }
  }
  private fun updateGridSpan(span: Int) {
    if (span <= 1) {
      photoViewMode = PhotoViewMode.LIST
      currentSpanCount = 1
    } else {
      if (photoViewMode == PhotoViewMode.LIST) photoViewMode = PhotoViewMode.GRID
      currentSpanCount = span.coerceIn(2, 6)
    }
    applyPhotoViewMode()
  }
  // ===== SNACKBAR =====
  private fun showFilterSnackbar(filter: MediaBrowseFilter?) {
    if (filter == null) {
      filterSnackbar?.dismiss()
      filterSnackbar = null
      activeFilter = null
      return
    }
    // ALL with empty query still clears chrome
    if (filter.type == MediaBrowseFilter.Type.ALL && filter.nameQuery.isBlank()) {
      filterSnackbar?.dismiss()
      filterSnackbar = null
      activeFilter = null
      return
    }
    activeFilter = filter
    val typeLabel = when (filter.type) {
      MediaBrowseFilter.Type.PHOTOS -> "Photos"
      MediaBrowseFilter.Type.VIDEOS -> "Videos"
      MediaBrowseFilter.Type.ANIMATED -> "GIFs"
      MediaBrowseFilter.Type.ALL -> "All"
    }
    val msg = buildString {
      append("Showing: $typeLabel")
      if (filter.nameQuery.isNotBlank()) append(" · \"${filter.nameQuery}\"")
    }
    filterSnackbar?.dismiss()
    val anchor = requireView().findViewById<View>(R.id.photosFragmentRoot)
    ?: recyclerView
    val bar = Snackbar.make(anchor, msg, Snackbar.LENGTH_INDEFINITE)
    .setAction("Clear") {
      activeFilter = null
      sharedViewModel.setFilter(null)
      photosViewModel.setFilter(null)
      filterSnackbar = null
    }
    .setActionTextColor(ContextCompat.getColor(requireContext(), R.color.clr_Prim))
    // Sit above the scroll-to-top button when it is visible
    if (btnScrollTop.visibility == View.VISIBLE) {
      bar.setAnchorView(btnScrollTop)
    }
    filterSnackbar = bar
    bar.show()
  }
  /** Keep the snackbar clear of [btnScrollTop] as it shows/hides. */
  private fun relayoutFilterSnackbar() {
    val bar = filterSnackbar ?: return
    if (!bar.isShownOrQueued) return
    if (btnScrollTop.visibility == View.VISIBLE) {
      bar.setAnchorView(btnScrollTop)
    } else {
      try {
        bar.anchorView = null
      } catch (_: Exception) { /* older material may NPE */ }
    }
  }
  // ===== PREFERENCES =====
  private fun detectWebPForItem(item: MediaItems) {
    if (item.mimeType != "image/webp") return
    if (item.isAnimated()) return
    val cacheKey = "${item.id}:${item.dateModified}"
    if (webpCache.contains(cacheKey)) {
      if (webpCache.getBoolean(cacheKey, false)) {
        photosViewModel.markItemAnimated(item.id, item.dateModified)
      }
      return // ← exits for static WebP too
    }
    // if (webpCache.getBoolean(cacheKey, false)) { // If cached animated, update VM and return
    // photosViewModel.markItemAnimated(item.id, item.dateModified)
    // return
    // }
    synchronized(detectionInProgress) { // Avoid duplicate in-flight detection
      if (detectionInProgress.contains(cacheKey)) return
      detectionInProgress.add(cacheKey)
    }
    // Launch detection tied to view lifecycle
    viewLifecycleOwner.lifecycleScope.launch {
      try {
        webpSemaphore.acquire()
        // withContext(Dispatchers.IO) { // limit concurrency to avoid I/O spikes
        // webpSemaphore.acquire()
        // }
        val type = withContext(Dispatchers.IO) {
          try {
            msRepo.detectAnimationType(item.uri, item.mimeType)
          } catch (e: Exception) {
            MediaItems.MediaType.IMAGE
          }
        }
        val isAnimated = type == MediaItems.MediaType.ANIMATED
        webpCache.edit().putBoolean(cacheKey, isAnimated).apply()
        if (isAnimated) {
          photosViewModel.markItemAnimated(item.id, item.dateModified)
        }
        /* if (type == MediaItems.MediaType.ANIMATED) {
                    photosViewModel.markItemAnimated(item.id, item.dateModified)
                    try {
                        webpCache.edit().putBoolean(cacheKey, true).apply()
                    } catch (_: Exception) {  }
                }  */
      } finally {
        synchronized(detectionInProgress) { detectionInProgress.remove(cacheKey) }
        // withContext(Dispatchers.IO) { webpSemaphore.release() } // release semaphore on IO thread
        webpSemaphore.release()
      }
    }
  }
  // the parsed SortMode passed directly to the ViewModel after it's initialized.
  /**
   * "For this album only" scope checkbox shared by sort and view-mode sheets.
   * Hidden when browsing All Media (no album id).
   */
  private fun wireScopeCheckbox(content: View) {
    val row = content.findViewById<View>(R.id.row_scope_album) ?: return
    val check = content.findViewById<android.widget.CheckBox>(R.id.chk_scope_album)
    val hasAlbum = !albumId.isNullOrBlank() && albumId != "all_media"
    if (!hasAlbum) {
      row.visibility = View.GONE
      return
    }
    row.visibility = View.VISIBLE
    check?.isChecked = scopeToAlbumOnly
    row.setOnClickListener {
      scopeToAlbumOnly = !scopeToAlbumOnly
      check?.isChecked = scopeToAlbumOnly
      // Re-save current settings under the new scope
      saveSortMode(photosViewModel.getCurrentSortMode())
      saveGridSpan()
    }
  }
  private fun sortPrefKey(): String {
    val id = albumId
    return if (scopeToAlbumOnly && !id.isNullOrBlank()) "${PREF_KEY_SORT_MODE}_$id"
    else PREF_KEY_SORT_MODE
  }
  private fun restoreSortMode() {
    try {
      val prefs = MainActivity.prefs ?: return
      val scoped = albumId?.takeIf { it.isNotBlank() }?.let {
        prefs.getString("${PREF_KEY_SORT_MODE}_$it", null)
      }
      if (scoped != null) scopeToAlbumOnly = true
      val saved = scoped ?: prefs.getString(PREF_KEY_SORT_MODE, null)
      saved?.let {
        photosViewModel.setSortMode(PhotosVM.SortMode.valueOf(it))
      }
    } catch (e: Exception) { /* Ignore invalid/missing pref — default sort stays */ }
  }
  private fun saveSortMode(mode: PhotosVM.SortMode) {
    try {
      MainActivity.prefs?.edit()?.putString(sortPrefKey(), mode.name)?.apply()
    } catch (e: Exception) { /* ignore */ }
  }
  private fun restoreGridSpan() {
    try {
      val prefs = MainActivity.prefs ?: return
      val id = albumId
      val scopedMode = id?.takeIf { it.isNotBlank() }?.let {
        prefs.getString("${PhotoViewMode.PREF_KEY_MODE}_$it", null)
      }
      val scopedSpan = id?.takeIf { it.isNotBlank() }?.let {
        prefs.getInt("${PREF_KEY_VIEW_MODE}_$it", 0)
      } ?: 0
      if (scopedMode != null || scopedSpan > 0) scopeToAlbumOnly = true
      val savedSpan = if (scopedSpan > 0) scopedSpan else prefs.getInt(PREF_KEY_VIEW_MODE, 0)
      if (savedSpan > 0) currentSpanCount = savedSpan
      photoViewMode = PhotoViewMode.fromPrefs(
        scopedMode ?: prefs.getString(PhotoViewMode.PREF_KEY_MODE, null)
      )
      if (photoViewMode == PhotoViewMode.LIST) currentSpanCount = 1
      else if (currentSpanCount < 2) currentSpanCount = 3
      showDateSeparators = prefs.getBoolean(PhotoViewMode.PREF_KEY_DATE_SEPARATORS, false)
      isGridView = photoViewMode.isGridLike
    } catch (e: Exception) { /* ignore */ }
  }
  private fun saveGridSpan() {
    try {
      val id = albumId
      val modeKey = if (scopeToAlbumOnly && !id.isNullOrBlank())
      "${PhotoViewMode.PREF_KEY_MODE}_$id" else PhotoViewMode.PREF_KEY_MODE
      val spanKey = if (scopeToAlbumOnly && !id.isNullOrBlank())
      "${PREF_KEY_VIEW_MODE}_$id" else PREF_KEY_VIEW_MODE
      MainActivity.prefs?.edit()
      ?.putInt(spanKey, currentSpanCount)
      ?.putString(modeKey, photoViewMode.name)
      ?.putBoolean(PhotoViewMode.PREF_KEY_DATE_SEPARATORS, showDateSeparators)
      ?.apply()
    } catch (e: Exception) { /* ignore */ }
  }
  private fun restoreLastAlbum() {
    try {
      MainActivity.prefs.let { prefs ->
        val savedId = prefs.getString(PREF_LAST_ALBUM_ID, null)
        val savedName = prefs.getString(PREF_LAST_ALBUM_NAME, null)
        val savedRel = prefs.getString(PREF_LAST_ALBUM_REL, null)
        if (!savedId.isNullOrEmpty())   albumId = savedId
        if (!savedName.isNullOrEmpty())  albumName = savedName
        if (!savedRel.isNullOrEmpty())   folderName = savedRel
      }
    } catch (e: Exception) { /* ignore */ }
  }
}
