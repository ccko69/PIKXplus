plugins {
  alias(libs.plugins.android.application) // agp: 8.13.0
  // alias(libs.plugins.kotlin.android) // kotlin: 2.1.0
  alias(libs.plugins.kotlin.parcelize)
}

android {
  namespace = "com.ccko.pikxplus"
  compileSdk = 37
  defaultConfig {
    applicationId = "com.ccko.pikxplus"
    minSdk = 30
    targetSdk = 34
    versionCode = 20189
    versionName = "2.01"
  }
  // Release signing is configured only when credentials are supplied through
  val releaseStoreFile = providers.environmentVariable("RELEASE_STORE_FILE").orNull
  val releaseStorePassword = providers.environmentVariable("RELEASE_STORE_PASSWORD").orNull
  val releaseKeyAlias = providers.environmentVariable("RELEASE_KEY_ALIAS").orNull
  val releaseKeyPassword = providers.environmentVariable("RELEASE_KEY_PASSWORD").orNull
  val hasReleaseSigning =
          listOf(
                          releaseStoreFile,
                          releaseStorePassword,
                          releaseKeyAlias,
                          releaseKeyPassword,
                  )
                  .all { !it.isNullOrBlank() }

  if (hasReleaseSigning) {
    signingConfigs {
      create("release") {
        storeFile = file(releaseStoreFile!!)
        storePassword = releaseStorePassword
        keyAlias = releaseKeyAlias
        keyPassword = releaseKeyPassword
      }
    }
  }
  buildTypes {
    getByName("debug") {
      isMinifyEnabled = false
      isShrinkResources = false
      proguardFiles(
              getDefaultProguardFile("proguard-android-optimize.txt"),
              "proguard-rules.pro",
      )
    }
    getByName("release") {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(
              getDefaultProguardFile("proguard-android-optimize.txt"),
              "proguard-rules.pro",
      )
      if (hasReleaseSigning) {
        signingConfig = signingConfigs.getByName("release")
      }
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
    isCoreLibraryDesugaringEnabled = true 
  }

  sourceSets { getByName("main") { java.srcDirs("src/main/java") } }

  buildFeatures { viewBinding = false }
}

dependencies {
  // Glide owns the repeatedly requested gallery thumbnails. Keep runtime and
  // annotation processor on the same catalog version.
  implementation(libs.glide)
  implementation("com.github.zjupure:webpdecoder:2.8.5.0.9")
  annotationProcessor(libs.glide.compiler)
  coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5") 

  // Core AndroidX
  implementation("androidx.core:core-ktx:1.17.0")
  implementation("androidx.appcompat:appcompat:1.7.1")
  implementation("androidx.constraintlayout:constraintlayout:2.2.1")
  implementation("androidx.coordinatorlayout:coordinatorlayout:1.3.0")
  implementation("androidx.activity:activity-ktx:1.8.2")
  implementation("androidx.fragment:fragment-ktx:1.6.2")

  implementation("androidx.preference:preference-ktx:1.2.1")
  // Material Design
  implementation("com.google.android.material:material:1.14.0")
  // Lifecycle & ViewModel
  implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.4")
  implementation("androidx.lifecycle:lifecycle-livedata-ktx:2.9.4")
  implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
  // ViewPager2
  implementation("androidx.viewpager2:viewpager2:1.0.0")
  implementation("androidx.viewpager2:viewpager2:1.1.0-beta02")
  // Navigation
  implementation("androidx.navigation:navigation-fragment-ktx:2.9.5")
  implementation("androidx.navigation:navigation-ui-ktx:2.9.5")
  // RecyclerView
  implementation("androidx.recyclerview:recyclerview:1.3.2")
  // Coroutines
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
  // Coil is retained for full-size viewer images and animated formats.
  implementation(libs.coil)
  implementation(libs.coil.gif)
  implementation(libs.coil.video)
  implementation("androidx.exifinterface:exifinterface:1.4.2")
  // Media3 (Video Player)
  implementation("androidx.media3:media3-exoplayer:1.11.1")
  implementation("androidx.media3:media3-ui:1.11.1")
  implementation("androidx.media3:media3-common:1.11.1")

  // implementation("com.davemorrissey.labs:subsampling-scale-image-view:3.10.0")
  // implementation 'androidx.drawerlayout:drawerlayout:1.1.1'
  // fast scroll
  implementation("me.zhanghai.android.fastscroll:library:1.3.0")
  implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.2.0")

  // CameraX core
  implementation("androidx.camera:camera-camera2:1.4.2")
  implementation("androidx.camera:camera-lifecycle:1.4.2")
  implementation("androidx.camera:camera-view:1.4.2")
  // If you want video capture
  implementation("androidx.camera:camera-video:1.4.2")
  // For audio recording (video needs it)
  implementation("androidx.camera:camera-extensions:1.4.2")
}
