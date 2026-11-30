@file:Suppress("kt.unusedParameter", "kt.usePropertyAccess")
package com.ccko.pikxplus.ux.photos
import android.graphics.Bitmap
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.RequestOptions
import com.ccko.pikxplus.R
import com.ccko.pikxplus.shared.data.MediaItems
import java.util.Locale
/**
 * RecyclerView Adapter for PhotosFragment.
 * View types:
 *   1 = Grid media item
 *   2 = List media item
 *   3 = Strip (viewer filmstrip)
 *   4 = Mosaic media item
 *   5 = Date separator header
 */
class PhotosAdpt(
  private val onMediaClick: (Int) -> Unit,
  private val detectWebP: (MediaItems) -> Unit = {},
  private val stripMode: Boolean = false
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
  companion object {
    private const val TAG = "PhotosAdapter"
    private const val TYPE_GRID = 1
    private const val TYPE_LIST = 2
    private const val TYPE_STRIP = 3
    private const val TYPE_MOSAIC = 4
    private const val TYPE_DATE_HEADER = 5
    /** Base span units for mosaic layout (GridLayoutManager spanCount). */
    const val MOSAIC_SPAN_UNITS = 6
  }
  sealed class Row {
    data class Media(val item: MediaItems, val mediaIndex: Int) : Row()
    data class DateHeader(val label: String) : Row()
  }
  private var mediaList: List<MediaItems> = emptyList()
  private var rows: List<Row> = emptyList()
  private var albumName: String? = null
  private var viewMode: PhotoViewMode = PhotoViewMode.GRID
  private var isGridView = true
  private var currentSpanCount = 6
  private var showDateSeparators = false
  private var currentViewingIndex = -1 // Index of the item currently open in ImgFrg (-1 = none)
  // Thumbnail quality from settings: "low"=30, "medium"=60, "high"=100
  private var thumbnailQuality = 60
  private val  staticOptions = RequestOptions().decode(Bitmap::class.java) // Forces static decoding
  // ===== PUBLIC API =====
  fun submitList(newList: List<MediaItems>, albumName: String? = null) {
    mediaList = newList
    rebuildRows()
    notifyDataSetChanged()
  }
  fun submitListAdpt(newList: List<MediaItems>, albumName: String? = null) {
    this.albumName = albumName
    submitList(newList)
  }
  fun setShowDateSeparators(enabled: Boolean) {
    if (showDateSeparators == enabled) return
    showDateSeparators = enabled
    rebuildRows()
    notifyDataSetChanged()
  }
  fun setViewMode(mode: PhotoViewMode, spanCount: Int = currentSpanCount) {
    val modeChanged = mode != viewMode
    viewMode = mode
    isGridView = mode.isGridLike
    // Grid and Mosaic share the same column density (2–6). Mosaic only changes cell aspect.
    currentSpanCount = when (mode) {
      PhotoViewMode.LIST -> 1
      PhotoViewMode.MOSAIC, PhotoViewMode.GRID -> spanCount.coerceIn(2, 6)
    }
    if (modeChanged) notifyDataSetChanged()
    else if (itemCount > 0) notifyItemRangeChanged(0, itemCount)
  }
  private fun rebuildRows() {
    if (!showDateSeparators || mediaList.isEmpty()) {
      rows = mediaList.mapIndexed { i, item -> Row.Media(item, i) }
      return
    }
    val built = mutableListOf<Row>()
    var lastLabel: String? = null
    mediaList.forEachIndexed { i, item ->
      val label = dateLabelFor(item.dateModified)
      if (label != lastLabel) {
        built.add(Row.DateHeader(label))
        lastLabel = label
      }
      built.add(Row.Media(item, i))
    }
    rows = built
  }
  private fun dateLabelFor(epochSeconds: Long): String {
    val cal = java.util.Calendar.getInstance().apply { timeInMillis = epochSeconds * 1000L }
    val today = java.util.Calendar.getInstance()
    val yesterday = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, -1) }
    return when {
      isSameDay(cal, today) -> "Today"
      isSameDay(cal, yesterday) -> "Yesterday"
      cal.get(java.util.Calendar.YEAR) == today.get(java.util.Calendar.YEAR) ->
      java.text.SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(cal.time)
      else ->
      java.text.SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(cal.time)
    }
  }
  private fun isSameDay(a: java.util.Calendar, b: java.util.Calendar): Boolean =
  a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) &&
  a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)
  /**
   * Span size for GridLayoutManager.
   * Grid + Mosaic: one column unit per media cell (same density).
   * Headers / list rows: full width.
   */
  fun spanSizeFor(position: Int, spanCount: Int): Int {
    if (position !in rows.indices) return 1
    return when (rows[position]) {
      is Row.DateHeader -> spanCount
      is Row.Media -> when (viewMode) {
        PhotoViewMode.LIST -> spanCount
        PhotoViewMode.GRID, PhotoViewMode.MOSAIC -> 1
      }
    }
  }
  /**
     * Called by PhotosFrg whenever ImgFrg reports its current swipe position.
     * Highlights that item in the grid/list without scrolling.
     */
  fun setCurrentViewingIndex(index: Int) {
    val old = currentViewingIndex
    currentViewingIndex = index
    // Only rebind the two affected positions to avoid full list refresh
    if (old >= 0)   notifyItemChanged(old)
    if (index >= 0) notifyItemChanged(index)
  }
  fun updateSpanCount(spanCount: Int, isGrid: Boolean) {
    if (isGrid) {
      setViewMode(if (viewMode == PhotoViewMode.MOSAIC) PhotoViewMode.MOSAIC else PhotoViewMode.GRID, spanCount)
    } else {
      setViewMode(PhotoViewMode.LIST, 1)
    }
  }
  fun getIsGridView(): Boolean = isGridView
  fun getViewMode(): PhotoViewMode = viewMode
  fun getMediaIndex(adapterPosition: Int): Int {
    val row = rows.getOrNull(adapterPosition) as? Row.Media ?: return -1
    return row.mediaIndex
  }
  /** Update the thumbnail quality (0-100) for future loads. */
  fun setThumbnailQuality(quality: Int) {
    thumbnailQuality = quality
    notifyItemRangeChanged(0, itemCount)
  }
  // ===== RECYCLER CORE =====
  override fun getItemCount(): Int = rows.size
  /**
     * Separate view types so RecyclerView keeps distinct recycled pools.
     */
  override fun getItemViewType(position: Int): Int {
    if (stripMode) return TYPE_STRIP
    return when (val row = rows.getOrNull(position)) {
      is Row.DateHeader -> TYPE_DATE_HEADER
      is Row.Media -> when (viewMode) {
        PhotoViewMode.LIST -> TYPE_LIST
        PhotoViewMode.MOSAIC -> TYPE_MOSAIC
        PhotoViewMode.GRID -> TYPE_GRID
      }
      null -> TYPE_GRID
    }
  }
  override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
    val inflater = LayoutInflater.from(parent.context)
    return try {
      when (viewType) {
        TYPE_GRID -> {
          val view = inflater.inflate(R.layout.item_photo_grid, parent, false)
          GridViewHolder(view)
        }
        TYPE_MOSAIC -> {
          val view = inflater.inflate(R.layout.item_photo_mosaic, parent, false)
          GridViewHolder(view)
        }
        TYPE_LIST -> {
          val view = inflater.inflate(R.layout.item_photo_list, parent, false)
          ListViewHolder(view)
        }
        TYPE_DATE_HEADER -> {
          val view = inflater.inflate(R.layout.item_date_header, parent, false)
          // Full-width under StaggeredGridLayoutManager (mosaic mode)
          (view.layoutParams as? androidx.recyclerview.widget.StaggeredGridLayoutManager.LayoutParams)
          ?.isFullSpan = true
          DateHeaderVH(view)
        }
        TYPE_STRIP -> {
          val view = inflater.inflate(R.layout.item_strip_thumb, parent, false)
          StripViewHolder(view)
        }
        else -> throw IllegalArgumentException("Unknown view type: $viewType")
      }
    } catch (e: Exception) {
      Log.e(TAG, "onCreateViewHolder failed for viewType=$viewType", e)
      throw e
    }
  }
  override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
    try {
      when (holder) {
        is DateHeaderVH -> {
          val row = rows.getOrNull(position) as? Row.DateHeader ?: return
          (holder.itemView.layoutParams as? androidx.recyclerview.widget.StaggeredGridLayoutManager.LayoutParams)
          ?.isFullSpan = true
          holder.bind(row.label)
        }
        is GridViewHolder -> {
          val row = rows.getOrNull(position) as? Row.Media ?: return
          holder.bind(row.item, row.mediaIndex, row.mediaIndex == currentViewingIndex)
        }
        is ListViewHolder -> {
          val row = rows.getOrNull(position) as? Row.Media ?: return
          holder.bind(row.item, row.mediaIndex, row.mediaIndex == currentViewingIndex)
        }
        is StripViewHolder -> {
          if (position in mediaList.indices) {
            holder.bind(mediaList[position], position == currentViewingIndex)
          }
        }
      }
    } catch (e: Exception) {
      Log.e(TAG, "onBindViewHolder failed at position=$position", e)
    }
  }
  inner class DateHeaderVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
    private val title: TextView = itemView as TextView
    fun bind(label: String) {
      title.text = label
    }
  }
  // ===== VIEW HOLDERS =====
  inner class GridViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
    private val thumbnail:        ImageView = itemView.findViewById(R.id.photoThumbnail)
    private val formatIcon:       ImageView = itemView.findViewById(R.id.formatIcon)
    private val videoDuration:    TextView = itemView.findViewById(R.id.videoDuration)
    private val container:        View = itemView.findViewById(R.id.photoContainer)
    // private val highlightOverlay: View?     = itemView.findViewById(R.id.highlightOverlay)
    init {
      container.setOnClickListener {
        val pos = bindingAdapterPosition
        if (pos != RecyclerView.NO_POSITION) {
          val mediaIdx = getMediaIndex(pos)
          if (mediaIdx >= 0) onMediaClick(mediaIdx)
        }
      }
    }
    fun bind(item: MediaItems, position: Int, isCurrentlyViewing: Boolean) {
      when {
        item.isVideo() -> {
          formatIcon.setImageResource(R.drawable.ic_play_circle)
          formatIcon.visibility = View.VISIBLE
        }
        item.isAnimated() -> {
          formatIcon.setImageResource(R.drawable.ic_gif)
          formatIcon.visibility = View.VISIBLE
        }
        else -> formatIcon.visibility = View.GONE
      }
      if (item.mimeType == "image/webp" && !item.isAnimated()) {
        if (bindingAdapterPosition != RecyclerView.NO_POSITION) detectWebP(item)
      }
      if (item.isVideo() && item.duration > 0) {
        videoDuration.visibility = View.VISIBLE
        videoDuration.text = item.getFormattedDuration()
      } else {
        videoDuration.visibility = View.GONE
      }
      // Mosaic: equal column width, height from image aspect ratio.
      // Grid: 1:1 is enforced by the layout's dimensionRatio.
      if (viewMode == PhotoViewMode.MOSAIC) {
        applyMosaicHeight(item)
      } else {
        // Clear any leftover mosaic height when recycling into grid
        val lp = itemView.layoutParams
        if (lp != null && lp.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
          lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
          itemView.layoutParams = lp
        }
      }
      val thumbSize = when {
        viewMode == PhotoViewMode.MOSAIC -> 120
        currentSpanCount <= 2 -> 240
        currentSpanCount <= 4 -> 120
        else -> 120
      }

      val thumbnailRequest = Glide.with(itemView.context).load(item.uri)
      if (item.isVideo()) thumbnailRequest.frame(0)
      thumbnailRequest
      // .dontAnimate()
      .apply(staticOptions)
      .override(thumbSize, thumbSize)
      .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
      .centerInside()
      .optionalFitCenter()
      // .sizeMultiplier(0.5f)
      .placeholder(R.drawable.thumbnail_placeholder)
      // .useAnimationPool(true)
      .encodeQuality(thumbnailQuality)
      .into(thumbnail)
    }
    /** Set mosaic cell height from media aspect, clamped for extreme ratios. */
    private fun applyMosaicHeight(item: MediaItems) {
      val parent = itemView.parent as? ViewGroup
      val span = currentSpanCount.coerceAtLeast(2)
      val available = parent?.width?.takeIf { it > 0 }
      ?: itemView.resources.displayMetrics.widthPixels
      val colW = (available / span).coerceAtLeast(1)
      val w = item.width.coerceAtLeast(1)
      val h = item.height.coerceAtLeast(1)
      var aspect = h.toFloat() / w.toFloat() // height / width
      // Avoid absurdly tall or flat tiles
      aspect = aspect.coerceIn(0.45f, 2.2f)
      val targetH = (colW * aspect).toInt().coerceAtLeast(colW / 3)
      val lp = itemView.layoutParams ?: return
      if (lp.height != targetH) {
        lp.height = targetH
        itemView.layoutParams = lp
      }
      // Thumbnail fills the cell
      val thumbLp = thumbnail.layoutParams
      if (thumbLp != null) {
        thumbLp.width = ViewGroup.LayoutParams.MATCH_PARENT
        thumbLp.height = targetH
        thumbnail.layoutParams = thumbLp
      }
    }
  }
  inner class ListViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
    private val thumbnail:        ImageView = itemView.findViewById(R.id.photoThumbnail)
    private val title:            TextView = itemView.findViewById(R.id.photoTitle)
    private val details:          TextView = itemView.findViewById(R.id.photoDetails)
    private val formatIcon:       ImageView = itemView.findViewById(R.id.formatIcon)
    private val container:        View = itemView.findViewById(R.id.photoContainer)
    // private val highlightOverlay: View?     = itemView.findViewById(R.id.highlightOverlay)
    init {
      container.setOnClickListener {
        val pos = bindingAdapterPosition
        if (pos != RecyclerView.NO_POSITION) {
          val mediaIdx = getMediaIndex(pos)
          if (mediaIdx >= 0) onMediaClick(mediaIdx)
        }
      }
    }
    fun bind(item: MediaItems, position: Int, isCurrentlyViewing: Boolean) {
      title.visibility = View.VISIBLE
      title.text = item.name
      details.visibility = View.VISIBLE
      details.text = buildDetailsText(item)
      when {
        item.isVideo() -> {
          formatIcon.setImageResource(R.drawable.ic_play_circle)
          formatIcon.visibility = View.VISIBLE
        }
        item.isAnimated() -> {
          formatIcon.setImageResource(R.drawable.ic_gif)
          formatIcon.visibility = View.VISIBLE
        }
        else -> {
          formatIcon.setImageResource(R.drawable.ic_photo)
          formatIcon.visibility = View.VISIBLE
        }
      }
      if (item.mimeType == "image/webp" && !item.isAnimated()) {
        if (bindingAdapterPosition != RecyclerView.NO_POSITION) {
          detectWebP(item)
        }
      }
      // Duration text is already in details text for list view
      itemView.findViewById<TextView?>(R.id.videoDuration)?.visibility = View.GONE
      // highlightOverlay?.visibility = if (isCurrentlyViewing) View.VISIBLE else View.GONE
      // Load thumbnail
      val thumbnailRequest = Glide.with(itemView.context).load(item.uri)
      if (item.isVideo()) thumbnailRequest.frame(0)
      thumbnailRequest
      // .dontAnimate()
      .apply(staticOptions)
      .override(120, 120)
      .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
      .optionalCenterCrop()
      .placeholder(R.drawable.thumbnail_placeholder)
      // .useAnimationPool(true)
      .encodeQuality(thumbnailQuality)
      .into(thumbnail)
    }
    private fun buildDetailsText(item: MediaItems): String {
      return if (item.isVideo()) {
        "${item.getFormattedDuration()} • ${formatSize(item.size)}"
      } else {
        "${item.getFormattedDimensions()} • ${formatSize(item.size)}"
      }
    }
    private fun formatSize(bytes: Long): String {
      return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024 -> "${bytes / 1024} KB"
        bytes < 1024L * 1024 * 1024 ->
        String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024))
        else ->
        String.format(Locale.getDefault(), "%.2f GB", bytes / (1024.0 * 1024 * 1024))
      }
    }
  }
  /**
   * ViewHolder for the horizontal filmstrip in ImgFrg (stripMode = true).
   * Lightweight - just thumbnail.
   */
  inner class StripViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
    private val thumbnail:      ImageView = itemView.findViewById(R.id.stripThumb)
    private val selectedBorder: View = itemView.findViewById(R.id.stripSelectedBorder)
    init {
      itemView.setOnClickListener {
        val pos = bindingAdapterPosition
        if (pos != RecyclerView.NO_POSITION) onMediaClick(pos)
      }
    }
    fun bind(item: MediaItems, isCurrentlyViewing: Boolean) {
      selectedBorder.visibility = if (isCurrentlyViewing) View.VISIBLE else View.GONE
      val thumbnailRequest = Glide.with(itemView.context).load(item.uri)
      if (item.isVideo()) thumbnailRequest.frame(0)
      thumbnailRequest
      // .dontAnimate()
      .apply(staticOptions)
      .override(120, 120)
      .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
      .optionalCenterCrop()
      .optionalFitCenter()
      .placeholder(R.drawable.thumbnail_placeholder)
      // .useAnimationPool(true)
      .encodeQuality(thumbnailQuality)
      .into(thumbnail)
    }
  }
}
