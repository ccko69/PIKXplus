package com.ccko.pikxplus.ux.settings
import android.os.Bundle
import android.util.Log
import android.view.*
import android.widget.Toast
import androidx.preference.Preference
import androidx.preference.PreferenceDialogFragmentCompat
import androidx.preference.PreferenceFragmentCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.ccko.pikxplus.shared.cache.ImageCacheManager
import kotlinx.coroutines.launch
import androidx.preference.SwitchPreferenceCompat
import com.ccko.pikxplus.MainActivity
import com.ccko.pikxplus.R
import com.ccko.pikxplus.ux.albums.AlbumsFrg
import com.ccko.pikxplus.ux.settings.SetFrg.ColorAdjustDialogFragment
import com.google.android.material.slider.Slider

class SetFrg : PreferenceFragmentCompat() {
  private var albumFrg : AlbumsFrg? = null

  override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
    setPreferencesFromResource(R.xml.settings, rootKey)
    // Mirror only makes sense while Auto Rotation is enabled.
    val rotationPref = findPreference<ValueDropDownPreference>(PrefKeys.IMG_AUTO_ROTATION_MODE)
    val mirrorPref = findPreference<SwitchPreferenceCompat>(PrefKeys.IMG_MIRROR)
    fun syncMirrorState() {mirrorPref?.isEnabled = rotationPref?.value != "disable"  }
    syncMirrorState()
    rotationPref?.setOnPreferenceChangeListener { _, newValue ->
      mirrorPref?.isEnabled = newValue != "disable"
      true
    }
    // Test Keep Screen On without waiting for screen timeout
    val keepScreenPref = findPreference<SwitchPreferenceCompat>(PrefKeys.GEN_KEEP_SCREEN)
    keepScreenPref?.setOnPreferenceChangeListener { _, newValue ->
      val enabled = (newValue as? Boolean) ?: false
      Log.d("PIKX+", "KeepScreenOn pref changed by user: $enabled")
      true
    }
  }
  // If you need to react to changes on the fly:
  override fun onPreferenceTreeClick(preference: Preference): Boolean {
    when (preference.key) {
      // "gen_scan"      -> Toast.makeText(context, "Scanning the Storage.", Toast.LENGTH_SHORT).show()
      "gen_scan" -> {
        albumFrg?.refreshAllFragments()
        Toast.makeText(context, "Scanning the Storage.", Toast.LENGTH_SHORT).show()
      }
      PrefKeys.GEN_CACHE -> {
        confirmAndClearImageCaches()
        return true
      }
      "gen_about" -> Toast.makeText(context, "PIKX+ - Android Gallery App", Toast.LENGTH_SHORT).show()
      "gen_build_ver" -> Toast.makeText(context, "v2.13.354", Toast.LENGTH_SHORT).show()
      // === PLACEHOLDER.===
    }
    return super.onPreferenceTreeClick(preference)
  }

  private fun confirmAndClearImageCaches() {
    val appContext = context?.applicationContext ?: return
    MaterialAlertDialogBuilder(requireContext())
      .setTitle("Clear image cache?")
      .setMessage(
        "This clears stored thumbnails and viewer image caches. Your photos, videos, " +
          "settings, bookmarks, and album data will not be deleted. Thumbnails will be " +
          "generated again as you browse."
      )
      .setNegativeButton("Cancel", null)
      .setPositiveButton("Clear") { _, _ ->
        val cachePreference = findPreference<Preference>(PrefKeys.GEN_CACHE)
        cachePreference?.isEnabled = false
        val cacheManager = ImageCacheManager(appContext)
        lifecycleScope.launch {
          try {
            cacheManager.clearMemoryCaches()
            cacheManager.clearDiskCaches()
            if (isAdded) {
              Toast.makeText(requireContext(), "Image caches cleared.", Toast.LENGTH_SHORT).show()
            }
          } catch (error: Exception) {
            Log.e("PIKX+", "Failed to clear image caches", error)
            if (isAdded) {
              Toast.makeText(requireContext(), "Could not clear all image caches.", Toast.LENGTH_LONG).show()
            }
          } finally {
            if (isAdded) findPreference<Preference>(PrefKeys.GEN_CACHE)?.isEnabled = true
          }
        }
      }
      .show()
  }

  override fun onDisplayPreferenceDialog(preference: Preference) {
    if (preference is ColorAdjustPreference) {
      val dialogFragment = ColorAdjustDialogFragment.newInstance(preference.key)
      // @Suppress("DEPRECATION")
      dialogFragment.setTargetFragment(this, 0)
      dialogFragment.show(parentFragmentManager, "androidx.preference.PreferenceFragment.DIALOG")
    } else {
      super.onDisplayPreferenceDialog(preference)
    }
  }
  class ColorAdjustDialogFragment : PreferenceDialogFragmentCompat() {
    // private lateinit var prefs: android.content.SharedPreferences
    private lateinit var sliderBrightness: Slider
    private lateinit var sliderContrast: Slider
    private lateinit var sliderSaturation: Slider
    companion object {
      fun newInstance(key: String): ColorAdjustDialogFragment {
        val fragment = ColorAdjustDialogFragment()
        // val context: android.content.Context? = null
        val b = Bundle(1)
        b.putString(ARG_KEY, key)
        fragment.arguments = b
         return fragment
      }
      // fun initPrefs(context: android.content.Context) {
        // prefs = android.preference.PreferenceManager.getDefaultSharedPreferences(context)
      // }
    }
    override fun onBindDialogView(view: View) {
      super.onBindDialogView(view)
      sliderBrightness = view.findViewById(R.id.slider_brightness)
      sliderContrast = view.findViewById(R.id.slider_contrast)
      sliderSaturation = view.findViewById(R.id.slider_saturation)
      // Load saved values
      val prefs = MainActivity.prefs
      // sliderBrightness.value = prefs.getFloat("img_adj_brightness", 0f)
      // sliderContrast.value = prefs.getFloat("img_adj_contrast", 1f)
      // sliderSaturation.value = prefs.getFloat("img_adj_saturation", 1f)
      sliderSaturation.value = prefs.getFloat(PrefKeys.IMG_ADJ_SATURATION, 1f)
      sliderContrast.value = prefs.getFloat(PrefKeys.IMG_ADJ_CONTRAST, 1f)
      sliderBrightness.value = prefs.getFloat(PrefKeys.IMG_ADJ_BRIGHTNESS, 0f)
    }
    override fun onDialogClosed(positiveResult: Boolean) {
      if (positiveResult) {
        MainActivity.prefs.edit()
        // MainActivity.prefs.edit()
        // .putFloat("img_adj_brightness", sliderBrightness.value)
        // .putFloat("img_adj_contrast", sliderContrast.value)
        // .putFloat("img_adj_saturation", sliderSaturation.value)
        .putFloat(PrefKeys.IMG_ADJ_SATURATION, sliderSaturation.value)
        .putFloat(PrefKeys.IMG_ADJ_CONTRAST, sliderContrast.value)
        .putFloat(PrefKeys.IMG_ADJ_BRIGHTNESS, sliderBrightness.value)
        .apply()
      }
    }
  }
}
