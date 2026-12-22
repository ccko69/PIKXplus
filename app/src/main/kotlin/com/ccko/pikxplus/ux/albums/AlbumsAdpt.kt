@file:Suppress("kt.usePropertyAccess")
package com.ccko.pikxplus.ux.albums
import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.RequestOptions
import com.ccko.pikxplus.R
import com.ccko.pikxplus.shared.data.AlbumInfo
/**
 * Albums list adapter. One ViewHolder class serves the three card layouts (Classic, Grid,
 * List); they share the same view ids. Nothing is resized while binding: sizes come from
 * the layouts, thumbnails are requested at a fixed size per mode, and the only layout
 * change (the selection-mode indicator row) happens once when selection mode toggles.
 */
class AlbumsAdpt(
  private val onAlbumClick: (AlbumInfo) -> Unit,
  private val onAlbumLongClick: ((AlbumInfo) -> Unit)? = null,
  private val viewMode: () -> AlbumViewMode = { AlbumViewMode.CLASSIC },
  /** Columns currently shown; used to size thumbnails and text. */
  private val spanCount: () -> Int = { 1 }
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
  sealed class Item {
    data class Header(val title: String) : Item()
    data class Album(val albumInfo: AlbumInfo) : Item()
  }
  /**
   * Selection mode for the top bar.
   * - [NONE]: normal browsing. Tapping an album opens it; long-press enters [SELECT].
   * - [SELECT]: per-item toggle UI. Both bookmark and visibility icons are visible on every
   *   album (top-right, side by side) and tappable. Hidden albums remain visible so they
   *   can be un-hidden. Tapping the album body itself is a no-op.
   * - [REARRANGE]: bookmarked albums can be dragged.
   */
  enum class SelectionMode { NONE, SELECT, REARRANGE }
  // External state owned by AlbumsFrg.
  private var selectionMode: SelectionMode = SelectionMode.NONE
  // Per-item callbacks used in SELECT mode. Optional so the adapter still works
  // when the caller doesn't care about per-item toggles.
  var onBookmarkToggle: ((AlbumInfo) -> Unit)? = null
  var onHiddenToggle: ((AlbumInfo) -> Unit)? = null
  /** Optional visual feedback hook (e.g. a 120ms alpha fade) on the toggled icon. */
  var onIndicatorToggled: ((View) -> Unit)? = null
  /** Trailing "Rearrange" on the Bookmarks header. */
  var onRearrangeClick: (() -> Unit)? = null
  private val items = mutableListOf<Item>()
  init {
    // Stable ids keep thumbnails from flashing when the whole list is rebound.
    setHasStableIds(true)
  }
  fun setSelectionMode(mode: SelectionMode) {
    if (selectionMode == mode) return
    selectionMode = mode
    notifyDataSetChanged()
  }
  fun getSelectionMode(): SelectionMode = selectionMode
  /**
   * Replaces the list and dispatches fine-grained changes. Albums are copied first because
   * [AlbumInfo] has mutable fields: comparing a mutated instance with itself would hide a
   * bookmark/visibility change from DiffUtil.
   */
  fun submitList(newItems: List<Item>) {
    val fresh = newItems.map { if (it is Item.Album) Item.Album(it.albumInfo.copy()) else it }
    val old = items.toList()
    val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
      override fun getOldListSize(): Int = old.size
      override fun getNewListSize(): Int = fresh.size
      override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean =
        stableIdOf(old[oldPos]) == stableIdOf(fresh[newPos])
      override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean =
        old[oldPos] == fresh[newPos]
    })
    items.clear()
    items.addAll(fresh)
    diff.dispatchUpdatesTo(this)
  }
  /** Read-only snapshot of the current item list. Useful for bulk operations. */
  fun currentItems(): List<Item> = items.toList()
  /** Adapter positions of bookmarked albums only (for ItemTouchHelper). */
  fun bookmarkAlbumPositions(): List<Int> =
    items.mapIndexedNotNull { index, item ->
      if (item is Item.Album && item.albumInfo.isBookmarked && !item.albumInfo.isHidden) index else null
    }
  fun albumIdAt(position: Int): String? =
    (items.getOrNull(position) as? Item.Album)?.albumInfo?.id
  /** Swap two album rows in the local list (call before VM reorder). */
  fun swapItems(from: Int, to: Int): Boolean {
    if (from !in items.indices || to !in items.indices) return false
    if (items[from] !is Item.Album || items[to] !is Item.Album) return false
    val tmp = items[from]
    items[from] = items[to]
    items[to] = tmp
    notifyItemMoved(from, to)
    return true
  }
  override fun getItemId(position: Int): Long = stableIdOf(items[position])
  private fun stableIdOf(item: Item): Long = when (item) {
    is Item.Header -> 0x4000_0000_0000_0000L xor item.title.hashCode().toLong()
    is Item.Album -> item.albumInfo.id.hashCode().toLong()
  }
  override fun getItemViewType(position: Int): Int =
    when (items[position]) {
      is Item.Header -> TYPE_HEADER
      is Item.Album -> when (viewMode()) {
        AlbumViewMode.CLASSIC -> TYPE_CLASSIC
        AlbumViewMode.GRID -> TYPE_GRID
        AlbumViewMode.LIST -> TYPE_LIST
      }
    }
  /** Headers span the full row; albums always span 1. */
  fun spanSize(position: Int, spanCount: Int): Int =
    if (getItemViewType(position) == TYPE_HEADER) spanCount else 1
  override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
    val inflater = LayoutInflater.from(parent.context)
    return when (viewType) {
      TYPE_HEADER -> HeaderVH(inflater.inflate(R.layout.item_album_header, parent, false))
      TYPE_GRID -> AlbumVH(inflater.inflate(R.layout.item_album_grid, parent, false), AlbumViewMode.GRID)
      TYPE_LIST -> AlbumVH(inflater.inflate(R.layout.item_album_list, parent, false), AlbumViewMode.LIST)
      else -> AlbumVH(inflater.inflate(R.layout.item_album, parent, false), AlbumViewMode.CLASSIC)
    }
  }
  override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
    when (val item = items[position]) {
      is Item.Header -> (holder as HeaderVH).bind(item)
      is Item.Album -> (holder as AlbumVH).bind(item.albumInfo)
    }
  }
  override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
    super.onViewRecycled(holder)
    // Stop a pending load so a recycled card never shows another album's thumbnail.
    if (holder is AlbumVH) holder.clearThumbnail()
  }
  override fun getItemCount(): Int = items.size
  inner class HeaderVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
    private val title: TextView = itemView.findViewById(R.id.albumHeaderTitle)
    private val action: ImageView? = itemView.findViewById(R.id.albumHeaderAction)
    fun bind(item: Item.Header) {
      title.text = item.title
      val isBookmarks = item.title.equals("Bookmarks", ignoreCase = true)
      action?.let { btn ->
        when {
          selectionMode == SelectionMode.REARRANGE && isBookmarks -> {
            btn.visibility = View.VISIBLE
            btn.setImageResource(R.drawable.ic_check)
            btn.contentDescription = itemView.context.getString(R.string.done)
            btn.setOnClickListener { onRearrangeClick?.invoke() }
          }
          isBookmarks && selectionMode == SelectionMode.NONE -> {
            btn.visibility = View.VISIBLE
            btn.setImageResource(R.drawable.ic_reorder)
            btn.contentDescription = "Rearrange bookmarks"
            btn.setOnClickListener { onRearrangeClick?.invoke() }
          }
          else -> {
            btn.visibility = View.GONE
            btn.setOnClickListener(null)
          }
        }
      }
    }
  }
  inner class AlbumVH(itemView: View, private val mode: AlbumViewMode) : RecyclerView.ViewHolder(itemView) {
    private val albumName:  TextView = itemView.findViewById(R.id.albumName)
    private val photoCount: TextView = itemView.findViewById(R.id.photoCount)
    private val videoCount: TextView = itemView.findViewById(R.id.videoCount)
    private val bookmarkIndicator:   ImageView = itemView.findViewById(R.id.bookmarkIndicator)
    private val visibilityIndicator: ImageView = itemView.findViewById(R.id.visibilityIndicator)
    private val photoIcon: ImageView = itemView.findViewById(R.id.photoIcon)
    private val videoIcon: ImageView = itemView.findViewById(R.id.videoIcon)
    private val storageIcon:    ImageView = itemView.findViewById(R.id.storageIcon)
    private val albumThumbnail: ImageView = itemView.findViewById(R.id.albumThumbnail)
    private val photoCountContainer: View = itemView.findViewById(R.id.photoCountContainer)
    private val videoCountContainer: View = itemView.findViewById(R.id.videoCountContainer)
    private val albumContainer:      View = itemView.findViewById(R.id.albumContainer)
    // Only present in List mode
    private val pathText: TextView? = itemView.findViewById(R.id.albumPath)
    private val textColumn: View? = itemView.findViewById(R.id.albumTextColumn)
    private var currentAlbum: AlbumInfo? = null
    // The view in this layout that would run underneath the selection-mode indicators
    // (top-right) and therefore has to stop short of them.
    private val avoidView: View? = when (mode) {
      AlbumViewMode.CLASSIC -> albumName
      AlbumViewMode.LIST -> textColumn
      AlbumViewMode.GRID -> null
    }
    // Layouts as inflated, kept so normal mode can be restored exactly.
    private val bookmarkNormal = copyParams(bookmarkIndicator)
    private val visibilityNormal = copyParams(visibilityIndicator)
    private val avoidNormal = avoidView?.let { copyParams(it) }
    // null = not applied yet; only changes when selection mode toggles.
    private var indicatorsInSelectLayout: Boolean? = null
    init {
      // Move click listeners to init to prevent memory allocation on every scroll
      albumContainer.setOnClickListener {
        if (selectionMode == SelectionMode.NONE) {
          currentAlbum?.let { onAlbumClick(it) }
        }
      }
      albumContainer.setOnLongClickListener {
        if (selectionMode == SelectionMode.NONE) {
          currentAlbum?.let { onAlbumLongClick?.invoke(it) }
        }
        true
      }
    }
    fun bind(album: AlbumInfo) {
      currentAlbum = album
      val inSelect = selectionMode == SelectionMode.SELECT
      applyIndicatorLayout(inSelect)
      albumName.text = album.name
      // Bookmark / visibility indicators.
      // SELECT: both are shown on every card (red if on / white if off) and tappable.
      // Otherwise only bookmarked albums keep the badge, and hidden albums the eye.
      val prim = itemView.context.getColor(R.color.clr_Prim)
      val white = itemView.context.getColor(R.color.white)
      if (inSelect) {
        bookmarkIndicator.visibility = View.VISIBLE
        visibilityIndicator.visibility = View.VISIBLE
        bookmarkIndicator.setColorFilter(if (album.isBookmarked) prim else white)
        visibilityIndicator.setColorFilter(if (album.isHidden) prim else white)
      } else {
        bookmarkIndicator.visibility = if (album.isBookmarked) View.VISIBLE else View.GONE
        visibilityIndicator.visibility = if (album.isHidden) View.VISIBLE else View.GONE
        bookmarkIndicator.setColorFilter(prim)
        visibilityIndicator.setColorFilter(white)
      }
      bookmarkIndicator.isSelected = album.isBookmarked
      visibilityIndicator.isSelected = album.isHidden
      bookmarkIndicator.isClickable = inSelect
      visibilityIndicator.isClickable = inSelect
      bookmarkIndicator.setOnClickListener {
        if (inSelect) {
          onBookmarkToggle?.invoke(album)
          onIndicatorToggled?.invoke(bookmarkIndicator)
        }
      }
      visibilityIndicator.setOnClickListener {
        if (inSelect) {
          onHiddenToggle?.invoke(album)
          onIndicatorToggled?.invoke(visibilityIndicator)
        }
      }
      val hasPhotos = album.photoCount > 0
      photoCount.text = album.photoCount.toString()
      setViewsVisibility(hasPhotos, photoCount, photoIcon, photoCountContainer)
      val hasVideos = album.videoCount > 0
      videoCount.text = album.videoCount.toString()
      setViewsVisibility(hasVideos, videoCount, videoIcon, videoCountContainer)
      when (mode) {
        AlbumViewMode.CLASSIC -> {
          // More columns means narrower cards, so the text steps down with them.
          val span = spanCount()
          albumName.textSize = when { span <= 1 -> 16f; span == 2 -> 14f; else -> 12f }
          val countSize = if (span >= 3) 10f else 12f
          photoCount.textSize = countSize
          videoCount.textSize = countSize
          showStorageIcon(album)
        }
        AlbumViewMode.GRID -> {
          // Grid cards never show the storage icon (hidden in the layout).
        }
        AlbumViewMode.LIST -> {
          pathText?.text = album.relativePath?.trim('/').orEmpty()
          showStorageIcon(album)
        }
      }
      loadThumbnail(album)
    }
    private fun showStorageIcon(album: AlbumInfo) {
      storageIcon.visibility = View.VISIBLE
      storageIcon.setImageResource(
        if (album.isOnSdCard) R.drawable.ic_sd_card else R.drawable.ic_internal_storage
      )
    }
    fun clearThumbnail() {
      try {
        Glide.with(albumThumbnail).clear(albumThumbnail)
      } catch (_: IllegalArgumentException) {
        // The host activity is already destroyed; there is nothing left to cancel.
      }
    }
    private fun loadThumbnail(album: AlbumInfo) {
      val (w, h) = thumbnailSize()
      Glide.with(albumThumbnail)
        .load(album.thumbnailUri)
        .apply(STATIC_ONLY)
        .override(w, h)
        .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
        .centerCrop()
        .placeholder(R.color.surface_bg)
        .dontAnimate()
        .encodeQuality(60)
        .into(albumThumbnail)
    }
    /**
     * Request size per mode, bucketed so changing the column count mostly reuses cached
     * thumbnails instead of decoding a new size every time.
     */
    private fun thumbnailSize(): Pair<Int, Int> {
      val dm = itemView.resources.displayMetrics
      val columnWidth = dm.widthPixels / spanCount().coerceAtLeast(1)
      return when (mode) {
        AlbumViewMode.CLASSIC -> bucket(columnWidth) to (80 * dm.density).toInt()
        AlbumViewMode.GRID -> bucket(columnWidth).let { it to it }
        AlbumViewMode.LIST -> (72 * dm.density).toInt().let { it to it }
      }
    }
    private fun bucket(px: Int): Int = (((px + 119) / 120) * 120).coerceIn(120, 720)
    /**
     * Selection mode moves the two indicators out of the card's centre into one row at the
     * top-right, bookmark in the corner with the visibility eye to its left, and shortens
     * the title so it does not run underneath them. This only touches layout params when
     * the state actually changes, never on an ordinary rebind.
     */
    private fun applyIndicatorLayout(inSelect: Boolean) {
      if (indicatorsInSelectLayout == inSelect) return
      val firstBind = indicatorsInSelectLayout == null
      indicatorsInSelectLayout = inSelect
      // A fresh card is already laid out as inflated (normal mode); nothing to do.
      if (firstBind && !inSelect) return
      val bookmarkBase = bookmarkNormal ?: return
      val visibilityBase = visibilityNormal ?: return
      val unset = ConstraintLayout.LayoutParams.UNSET
      val parentId = ConstraintLayout.LayoutParams.PARENT_ID
      val margin = dp(4)
      bookmarkIndicator.layoutParams = ConstraintLayout.LayoutParams(bookmarkBase).apply {
        if (inSelect) {
          topToTop = parentId; topToBottom = unset
          bottomToBottom = unset; bottomToTop = unset
          startToStart = unset; startToEnd = unset
          endToStart = unset; endToEnd = parentId
          topMargin = margin; bottomMargin = 0
          marginStart = 0; marginEnd = margin
        }
      }
      visibilityIndicator.layoutParams = ConstraintLayout.LayoutParams(visibilityBase).apply {
        if (inSelect) {
          topToTop = parentId; topToBottom = unset
          bottomToBottom = unset; bottomToTop = unset
          startToStart = unset; startToEnd = unset
          endToEnd = unset; endToStart = bookmarkIndicator.id
          topMargin = margin; bottomMargin = 0
          marginStart = 0; marginEnd = 0
        }
      }
      val avoid = avoidView
      val avoidBase = avoidNormal
      if (avoid != null && avoidBase != null) {
        avoid.layoutParams = ConstraintLayout.LayoutParams(avoidBase).apply {
          if (inSelect) {
            endToEnd = unset
            endToStart = visibilityIndicator.id
            marginEnd = margin
          }
        }
      }
    }
    private fun copyParams(view: View): ConstraintLayout.LayoutParams? =
      (view.layoutParams as? ConstraintLayout.LayoutParams)?.let { ConstraintLayout.LayoutParams(it) }
    private fun dp(value: Int): Int =
      (value * itemView.resources.displayMetrics.density + 0.5f).toInt()
  }
  // Helper function placed inside the Adapter class
  private fun setViewsVisibility(isVisible: Boolean, vararg views: View) {
    val visibility = if (isVisible) View.VISIBLE else View.GONE
    views.forEach { it.visibility = visibility }
  }
  /** Install a SpanSizeLookup so headers span the full row. */
  fun installSpanSizeLookup(layoutManager: GridLayoutManager) {
    layoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
      override fun getSpanSize(position: Int): Int =
        this@AlbumsAdpt.spanSize(position, layoutManager.spanCount)
    }
  }
  companion object {
    private const val TYPE_HEADER = 0
    private const val TYPE_CLASSIC = 1
    private const val TYPE_GRID = 2
    private const val TYPE_LIST = 3
    /** Forces static decoding so animated images never play inside a thumbnail. */
    private val STATIC_ONLY = RequestOptions().decode(Bitmap::class.java)
  }
}
