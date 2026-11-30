@file:Suppress("kt.usePropertyAccess")

package com.ccko.pikxplus.ux.albums
import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.RequestOptions
import com.ccko.pikxplus.R
import com.ccko.pikxplus.shared.data.AlbumInfo
class AlbumsAdpt(
  private val onAlbumClick: (AlbumInfo) -> Unit,
  private val onAlbumLongClick: ((AlbumInfo) -> Unit)? = null,
  private val isGridMode: () -> Boolean = { false },
  private val viewMode: () -> AlbumViewMode = { AlbumViewMode.LIST }
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
  sealed class Item {
    data class Header(val title: String) : Item()
    data class Album(val albumInfo: AlbumInfo) : Item()
  }
  /**
   * Selection mode for the toolbar.
   * - [NONE]: normal browsing. Tapping an album opens it; long-press toggles bookmark.
   * - [SELECT]: per-item toggle UI. Both bookmark and visibility icons are always
   *   visible on every album and tappable. Hidden albums remain visible so they
   *   can be un-hidden. Tapping the album body itself is a no-op.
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
  fun setSelectionMode(mode: SelectionMode) {
    if (selectionMode == mode) return
    selectionMode = mode
    notifyDataSetChanged()
  }
  fun getSelectionMode(): SelectionMode = selectionMode
  fun submitList(newItems: List<Item>) {
    items.clear()
    items.addAll(newItems)
    notifyDataSetChanged()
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
  override fun getItemViewType(position: Int): Int =
  when (items[position]) {
    is Item.Header -> TYPE_HEADER
    is Item.Album -> if (viewMode().isGridLike) TYPE_ALBUM_GRID else TYPE_ALBUM
  }
  /** Header spans the full row in grid mode; items always span 1. */
  fun spanSize(position: Int, spanCount: Int): Int =
  if (viewMode().isGridLike && getItemViewType(position) == TYPE_HEADER) spanCount else 1
  override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
    val inflater = LayoutInflater.from(parent.context)
    return when (viewType) {
      TYPE_HEADER -> {
        val view = inflater.inflate(R.layout.item_album_header, parent, false)
        HeaderVH(view)
      }
      TYPE_ALBUM_GRID -> {
        val view = inflater.inflate(R.layout.item_album_grid, parent, false)
        AlbumVH(view)
      }
      else -> {
        val view = inflater.inflate(R.layout.item_album, parent, false)
        AlbumVH(view)
      }
    }
  }
  override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
    when (val item = items[position]) {
      is Item.Header -> (holder as HeaderVH).bind(item)
      is Item.Album -> (holder as AlbumVH).bind(item.albumInfo)
    }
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
  inner class AlbumVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
    private val albumName: TextView = itemView.findViewById(R.id.albumName)
    private val bookmarkIndicator: ImageView = itemView.findViewById(R.id.bookmarkIndicator)
    private val visibilityIndicator: ImageView = itemView.findViewById(R.id.visibilityIndicator)
    private val photoCount: TextView = itemView.findViewById(R.id.photoCount)
    private val photoIcon: ImageView = itemView.findViewById(R.id.photoIcon)
    private val photoCountContainer: View = itemView.findViewById(R.id.photoCountContainer)
    private val videoCount: TextView = itemView.findViewById(R.id.videoCount)
    private val videoIcon: ImageView = itemView.findViewById(R.id.videoIcon)
    private val videoCountContainer: View = itemView.findViewById(R.id.videoCountContainer)
    private val storageIcon: ImageView = itemView.findViewById(R.id.storageIcon)
    private val albumThumbnail: ImageView = itemView.findViewById(R.id.albumThumbnail)
    private val albumContainer: View = itemView.findViewById(R.id.albumContainer)
    private var currentAlbum: AlbumInfo? = null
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
    // @Suppress("DEPRECATION")
    fun bind(album: AlbumInfo) {
        currentAlbum = album
        val inSelect = selectionMode == SelectionMode.SELECT
        val isGrid = isGridMode()
        albumName.text = album.name

        // Bookmark: in SELECT show on every card (center, red if on / white if off).
        // Outside SELECT only bookmarked albums keep the corner badge.
        if (inSelect) {
            bookmarkIndicator.visibility = View.VISIBLE
            visibilityIndicator.visibility = View.VISIBLE
            positionIndicator(bookmarkIndicator, center = true, end = true)
            positionIndicator(visibilityIndicator, center = true, start = true)
            // positionIndicator(visibilityIndicator, center = false, end = true)
            val prim = itemView.context.getColor(R.color.clr_Prim)
            val white = itemView.context.getColor(R.color.white)
            bookmarkIndicator.setColorFilter(if (album.isBookmarked) prim else white)
            bookmarkIndicator.setTranslationY(0.5f); bookmarkIndicator.setTranslationX(-2f)
            bookmarkIndicator.setScaleY(1.3f);       bookmarkIndicator.setScaleX(1.3f)
            // bookmarkIndicator.setMinimumHeight(48); bookmarkIndicator.setMinimumWidth(48)
            // bookmarkIndicator.setPadding(0, 30, 60, 0)
            visibilityIndicator.setColorFilter(if (album.isHidden) prim else white)
            visibilityIndicator.setTranslationY(0.5f); visibilityIndicator.setTranslationX(2f)
            visibilityIndicator.setScaleY(1.3f);       visibilityIndicator.setScaleX(1.3f)
            // visibilityIndicator.setMinimumHeight(48); visibilityIndicator.setMinimumWidth(48)
            // visibilityIndicator.setPadding(60, 30, 0, 0)
            
        } else {
            bookmarkIndicator.visibility = if (album.isBookmarked) View.VISIBLE else View.GONE
            visibilityIndicator.visibility = if (album.isHidden) View.VISIBLE else View.GONE
            // positionIndicator(bookmarkIndicator, center = false, end = true)
            // positionIndicator(bookmarkIndicator, center = false, start = true)
            // positionIndicator(visibilityIndicator, center = false, end = true)
            positionIndicator(visibilityIndicator, center = true)
            bookmarkIndicator.setColorFilter(itemView.context.getColor(R.color.clr_Prim))
            visibilityIndicator.setColorFilter(itemView.context.getColor(R.color.white))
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
        // --- CLEANED UP VISIBILITY LOGIC ---
        val hasPhotos = album.photoCount > 0
        photoCount.text = album.photoCount.toString()
        setViewsVisibility(hasPhotos, photoCount, photoIcon, photoCountContainer)
        val hasVideos = album.videoCount > 0
        videoCount.text = album.videoCount.toString()
        setViewsVisibility(hasVideos, videoCount, videoIcon, videoCountContainer)
        // --- MODE SPECIFIC UI ---
        val staticOptions = RequestOptions().decode(Bitmap::class.java) // Forces static decoding
        if (isGrid) {
            albumName.textSize = 12f
            albumName.maxLines = 1
            photoCount.textSize = 10f
            videoCount.textSize = 10f
            storageIcon.visibility = View.GONE
            Glide.with(albumThumbnail.context)
                .load(album.thumbnailUri)
                .apply(staticOptions)
                .override(240, 240)
                .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
                .centerCrop()
                .optionalCenterInside()
                .optionalFitCenter()
                .encodeQuality(60)
                .into(albumThumbnail)
            
            val lp = albumContainer.layoutParams
            lp.width = lp.height 
            albumContainer.layoutParams = lp
        } else {
            storageIcon.visibility = View.VISIBLE
            storageIcon.setImageResource(if (album.isOnSdCard) R.drawable.ic_sd_card else R.drawable.ic_internal_storage)
            Glide.with(albumThumbnail.context)
                .load(album.thumbnailUri)
                .apply(staticOptions)
                .override(240, 240)
                .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
                .centerCrop()
                .optionalFitCenter()
                .encodeQuality(60)
                .into(albumThumbnail)
            
            val lp = albumContainer.layoutParams
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT
            albumContainer.layoutParams = lp
        }
    }

    /**
     * Move an indicator to the center of the card (selection mode) or a corner
     * (normal mode). Works for both ConstraintLayout grid items and Frame/Relative
     * list items via layout gravity fallback.
     */
    private fun positionIndicator(
      view: ImageView,
      center: Boolean,
      start: Boolean = false,
      end: Boolean = false
    ) {
      val lp = view.layoutParams
      if (lp is androidx.constraintlayout.widget.ConstraintLayout.LayoutParams) {
        if (center) {
          lp.topToTop = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
          lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
          lp.startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
          lp.endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
          lp.horizontalBias = 0.5f
          lp.verticalBias = 0.5f
        } else {
          lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
          lp.topToTop = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
          if (start) {
            lp.startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
            lp.endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
          }
          if (end) {
            lp.endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
            lp.startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
          }
          lp.horizontalBias = if (end) 1f else 0f
          lp.verticalBias = 0f
        }
        view.layoutParams = lp
      } else if (lp is FrameLayout.LayoutParams) {
        lp.gravity = when {
          center -> android.view.Gravity.CENTER
          end -> android.view.Gravity.TOP or android.view.Gravity.END
          else -> android.view.Gravity.TOP or android.view.Gravity.START
          // end -> android.view.Gravity.TOP or android.view.Gravity.END
          // else -> android.view.Gravity.TOP or android.view.Gravity.START
          
        }
        view.layoutParams = lp
      }
    }
  }


    // Helper function placed inside the Adapter class
    private fun setViewsVisibility(isVisible: Boolean, vararg views: View) {
        val visibility = if (isVisible) View.VISIBLE else View.GONE
        views.forEach { it.visibility = visibility }
    }


  /** Install a SpanSizeLookup so headers span the full row in grid mode. */
  fun installSpanSizeLookup(layoutManager: GridLayoutManager) {
    layoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
      override fun getSpanSize(position: Int): Int =
      this@AlbumsAdpt.spanSize(position, layoutManager.spanCount)
    }
  }
  companion object {
    private const val TYPE_HEADER = 0
    private const val TYPE_ALBUM = 1
    private const val TYPE_ALBUM_GRID = 2
  }
}
