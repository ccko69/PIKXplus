package com.ccko.pikxplus.viewers.vid
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.ccko.pikxplus.R
import com.ccko.pikxplus.shared.data.MediaItems
import com.ccko.pikxplus.viewers.BaseViewerActivity
import com.ccko.pikxplus.viewers.ViewerIntents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
/**
 * Dedicated video viewer host (Phase 3).
 * Same recents / external-folder rules as [com.ccko.pikxplus.viewers.img.ImageViewerActivity].
 * Reuses [VidFrg] controls.
 */
class VideoViewerActivity : BaseViewerActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // Viewers can start without MainActivity — prefs must still be ready
    com.ccko.pikxplus.MainActivity.initPrefs(this)
    setContentView(R.layout.activity_video_viewer)
    applyImmersive()
    if (savedInstanceState == null) {
      val isExternalView = intent?.action == Intent.ACTION_VIEW
      if (isExternalView) VideoSessionHandoff.clear()
      val inAppSession = if (isExternalView) null else VideoSessionHandoff.take()
      when {
        intent?.action == Intent.ACTION_VIEW && intent.data != null -> {
          openFromExternalUri(intent.data!!)
        }
        inAppSession != null -> {
          hostFragment(inAppSession.media, inAppSession.initialIndex)
        }
        intent.hasExtra("media_items") -> {
          // Backward compatibility for older in-app callers. New code uses the
          // in-process handoff to avoid Binder transaction size limits.
          @Suppress("DEPRECATION")
          val list = intent.getParcelableArrayListExtra<MediaItems>("media_items").orEmpty()
          val index = intent.getIntExtra(ViewerIntents.EXTRA_START_INDEX, 0)
          hostFragment(list, index)
        }
        else -> {
          val start = intent.getIntExtra(ViewerIntents.EXTRA_START_INDEX, 0)
          hostFragment(emptyList(), start)
        }
      }
    }
  }
  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    val data = intent.data
    if (intent.action == Intent.ACTION_VIEW && data != null) {
      VideoSessionHandoff.clear()
      openFromExternalUri(data)
    }
  }
  private fun openFromExternalUri(uri: Uri) {
    try {
      contentResolver.takePersistableUriPermission(
        uri,
        Intent.FLAG_GRANT_READ_URI_PERMISSION
      )
    } catch (_: SecurityException) { /* ignore */ }
    // Single-item open only (folder sibling scan deferred)
    lifecycleScope.launch {
      val item = withContext(Dispatchers.IO) {
        MediaItems.fromUri(uri, contentResolver)
      }
      if (item == null) {
        Toast.makeText(this@VideoViewerActivity, "Cannot open video", Toast.LENGTH_SHORT).show()
        finish()
        return@launch
      }
      hostFragment(listOf(item), 0)
    }
  }
  private fun hostFragment(items: List<MediaItems>, startIndex: Int) {
    val existing = supportFragmentManager.findFragmentByTag(TAG_VID)
    if (existing != null) return
    val frg = VidFrg().apply {
      arguments = Bundle().apply {
        if (items.isNotEmpty()) {
          putParcelableArrayList("media_items", ArrayList(items))
        }
        putInt("current_index", startIndex)
      }
    }
    supportFragmentManager.beginTransaction()
    .replace(R.id.viewer_host, frg, TAG_VID)
    .commit()
  }
  @Suppress("DEPRECATION")
  private fun applyImmersive() {
    WindowCompat.setDecorFitsSystemWindows(window, false)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      window.attributes = window.attributes.apply {
        layoutInDisplayCutoutMode =
        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
      }
    }
    window.statusBarColor = Color.TRANSPARENT
    window.navigationBarColor = Color.TRANSPARENT
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    controller.hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
    controller.systemBarsBehavior =
    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
  }
  companion object {
    private const val TAG_VID = "video_viewer_frg"
  }
}
