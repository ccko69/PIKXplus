package com.ccko.pikxplus.viewers.img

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
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.ccko.pikxplus.R
import com.ccko.pikxplus.viewers.BaseViewerActivity
import com.ccko.pikxplus.viewers.ViewerIntents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Dedicated image viewer host (Phase 3).
 *
 * - [android:excludeFromRecents] + FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS → no Recents tile
 * - In-app: [ImgVM] session is prepared by the caller before start
 * - External ACTION_VIEW: resolve URI, load folder siblings in background, swipe works
 *
 * Reuses [ImgFrg] / [ImgVM] rather than reimplementing controls.
 */
class ImageViewerActivity : BaseViewerActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // Viewers can start without MainActivity — prefs must still be ready
    com.ccko.pikxplus.MainActivity.initPrefs(this)
    setContentView(R.layout.activity_image_viewer)
    applyImmersive()

    if (savedInstanceState == null) {
      if (intent?.action == Intent.ACTION_VIEW) ImgSessionHandoff.clear()
      when {
        intent?.action == Intent.ACTION_VIEW && intent.data != null -> {
          openFromExternalUri(intent.data!!)
        }
        else -> {
          // In-app handoff from PhotosFrg (avoids binder limit on large lists)
          val handoff = ImgSessionHandoff.take()
          val imgVM = ViewModelProvider(this)[ImgVM::class.java]
          if (handoff != null) {
            imgVM.setMediaSession(
              media = handoff.media,
              initialIndex = handoff.initialIndex,
              albumId = handoff.albumId,
              albumName = handoff.albumName,
              folderName = handoff.folderName,
              totalCount = handoff.totalCount,
              hasMore = handoff.hasMore,
              beforeDateModified = handoff.beforeDateModified,
              beforeId = handoff.beforeId,
              filter = handoff.filter
            )
            hostFragment(handoff.initialIndex)
          } else {
            val start = intent.getIntExtra(ViewerIntents.EXTRA_START_INDEX, 0)
            hostFragment(start)
          }
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    val data = intent.data
    if (intent.action == Intent.ACTION_VIEW && data != null) {
      ImgSessionHandoff.clear()
      openFromExternalUri(data)
    }
  }

  private fun openFromExternalUri(uri: Uri) {
    // Best-effort persistable grant for long-lived access
    try {
      contentResolver.takePersistableUriPermission(
        uri,
        Intent.FLAG_GRANT_READ_URI_PERMISSION
      )
    } catch (_: SecurityException) { /* not persistable — fine */ }

    // Single-item open only (folder sibling scan deferred — was failing on many providers)
    val imgVM = ViewModelProvider(this)[ImgVM::class.java]
    lifecycleScope.launch {
      val item = withContext(Dispatchers.IO) {
        com.ccko.pikxplus.shared.data.MediaItems.fromUri(uri, contentResolver)
      }
      if (item == null) {
        Toast.makeText(this@ImageViewerActivity, "Cannot open image", Toast.LENGTH_SHORT).show()
        finish()
        return@launch
      }
      imgVM.setMediaSession(
        media = listOf(item),
        initialIndex = 0,
        totalCount = 1,
        hasMore = false
      )
      hostFragment(0)
    }
  }

  private fun hostFragment(startIndex: Int) {
    val existing = supportFragmentManager.findFragmentByTag(TAG_IMG)
    if (existing != null) return
    val frg = ImgFrg().apply {
      arguments = Bundle().apply {
        putInt("current_index", startIndex)
      }
    }
    supportFragmentManager.beginTransaction()
      .replace(R.id.viewer_host, frg, TAG_IMG)
      .commit()
  }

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
    private const val TAG_IMG = "image_viewer_frg"
  }
}
