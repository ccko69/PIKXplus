pluginManagement {
  repositories {
  	/*
  //  google()
   // mavenCentral()
   // gradlePluginPortal()
  //  flatDir { dirs(file("libs")) }  // needs ".pom" files.
  // flatDir { dirs = setOf(file("libs")) }
  */
    maven { url = uri("https://maven.aliyun.com/repository/google") } // Aliyun Google mirror
    maven { url = uri("https://maven.aliyun.com/repository/public") } // Aliyun Maven Central mirror
    maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
    // maven { url = uri("https://repo1.maven.org/maven2")}
  }
}

dependencyResolutionManagement {
/*
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    maven { url = uri("https://maven.aliyun.com/repository/google") } // Aliyun Google mirror
    maven { url = uri("https://maven.aliyun.com/repository/public") } // Aliyun Maven Central mirror
    google()
    mavenCentral()
  }
  */
  repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
  repositories {
    maven { url = uri("https://maven.aliyun.com/repository/google") } // Aliyun Google mirror
    maven { url = uri("https://maven.aliyun.com/repository/public") } // Aliyun Maven Central mirror
    // maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
  }
}

rootProject.name = "PIKXplus"

include(":app")

/*
include(
  ":core:app",
  // ":editor:api",
  // ":editor:impl",
  // ":editor:lexers",
  // ":editor:treesitter",
)
*/
