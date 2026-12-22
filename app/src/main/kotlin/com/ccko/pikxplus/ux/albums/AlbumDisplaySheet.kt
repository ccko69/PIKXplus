package com.ccko.pikxplus.ux.albums
import android.content.Context
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.ccko.pikxplus.R
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
/**
 * "Album display" bottom sheet: pick Classic / Grid / List and, for the first two, the
 * number of columns with a - / + stepper on the selected row. Every change is reported
 * immediately through [onChanged] so the list updates behind the sheet.
 */
class AlbumDisplaySheet(
  private val context: Context,
  initialMode: AlbumViewMode,
  spanFor: (AlbumViewMode) -> Int,
  private val onChanged: (AlbumViewMode, Int) -> Unit
) {
  private class Row(
    val row: View,
    val stepper: View?,
    val minus: ImageButton?,
    val count: TextView?,
    val plus: ImageButton?
  )
  private var mode = initialMode
  private val spans = AlbumViewMode.entries
  .associateWith { it.clampSpan(spanFor(it)) }
  .toMutableMap()
  private val rows = mutableMapOf<AlbumViewMode, Row>()
  private var dialog: BottomSheetDialog? = null
  fun show() {
    dismiss()
    val sheet = BottomSheetDialog(context)
    val content = LayoutInflater.from(context).inflate(R.layout.sheet_album_display, null)
    rows[AlbumViewMode.CLASSIC] = Row(
      content.findViewById(R.id.rowClassic),
      content.findViewById(R.id.stepperClassic),
      content.findViewById(R.id.btnClassicMinus),
      content.findViewById(R.id.txtClassicSpan),
      content.findViewById(R.id.btnClassicPlus)
    )
    rows[AlbumViewMode.GRID] = Row(
      content.findViewById(R.id.rowGrid),
      content.findViewById(R.id.stepperGrid),
      content.findViewById(R.id.btnGridMinus),
      content.findViewById(R.id.txtGridSpan),
      content.findViewById(R.id.btnGridPlus)
    )
    rows[AlbumViewMode.LIST] = Row(content.findViewById(R.id.rowList), null, null, null, null)
    for ((m, r) in rows) {
      r.row.setOnClickListener { select(m) }
      r.minus?.setOnClickListener { step(m, -1) }
      r.plus?.setOnClickListener { step(m, +1) }
    }
    refresh()
    sheet.setContentView(content)
    sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
    sheet.setOnDismissListener { dialog = null }
    dialog = sheet
    sheet.show()
  }
  fun dismiss() {
    dialog?.dismiss()
    dialog = null
  }
  private fun select(newMode: AlbumViewMode) {
    if (newMode == mode) return
    mode = newMode
    onChanged(mode, spans.getValue(mode))
    refresh()
  }
  private fun step(target: AlbumViewMode, delta: Int) {
    val current = spans.getValue(target)
    val next = target.clampSpan(current + delta)
    if (next == current) return
    spans[target] = next
    onChanged(target, next)
    refresh()
  }
  private fun refresh() {
    val highlight = ColorUtils.setAlphaComponent(ContextCompat.getColor(context, R.color.clr_Prim), 0x44)
    for ((m, r) in rows) {
      val selected = m == mode
      if (selected) r.row.setBackgroundColor(highlight) else r.row.background = selectableBackground()
      val span = spans.getValue(m)
      r.stepper?.visibility = if (selected && m.hasSpanControl) View.VISIBLE else View.GONE
      r.count?.text = span.toString()
      setEnabled(r.minus, span > m.minSpan)
      setEnabled(r.plus, span < m.maxSpan)
    }
  }
  private fun setEnabled(button: ImageButton?, enabled: Boolean) {
    button ?: return
    button.isEnabled = enabled
    button.alpha = if (enabled) 1f else 0.3f
  }
  private fun selectableBackground(): Drawable? {
    val attrs = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
    return try {
      attrs.getDrawable(0)
    } finally {
      attrs.recycle()
    }
  }
}
