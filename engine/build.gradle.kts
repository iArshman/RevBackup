plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.google.devtools.ksp)
}

val rawRevChannel = (project.findProperty("REVBACKUP_CHANNEL") as? String)
  ?: System.getenv("REVBACKUP_CHANNEL")
  ?: "stable"
val enableCloudBuild = !rawRevChannel.equals("stable", ignoreCase = true)

android {
  namespace = "com.revbackup.engine"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    minSdk = 24
    consumerProguardFiles("consumer-rules.pro")
    buildConfigField("boolean", "ENABLE_CLOUD", enableCloudBuild.toString())
  }

  sourceSets {
    getByName("main") {
      kotlin.directories.add(if (enableCloudBuild) "src/cloud/java" else "src/local/java")
    }
    getByName("test") {
      if (enableCloudBuild) {
        kotlin.directories.add("src/cloudTest/java")
      }
    }
  }

  buildFeatures {
    aidl = true
    buildConfig = true
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }

  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all { testTask ->
        val envDir = System.getenv("ROBOLECTRIC_DEPENDENCY_DIR")?.let(::file)
        val m2Dir = file(
          "/home/appuser/.m2/repository/org/robolectric/android-all-instrumented/16-robolectric-13921718-i7"
        )
        val offlineDir = listOfNotNull(envDir, m2Dir).firstOrNull { dir ->
          dir.isDirectory &&
            file("${dir.absolutePath}/android-all-instrumented-16-robolectric-13921718-i7.jar").isFile
        }
        if (offlineDir != null) {
          testTask.systemProperty("robolectric.offline", "true")
          testTask.systemProperty("robolectric.dependency.dir", offlineDir.absolutePath)
        } else {
          testTask.systemProperty(
            "robolectric.dependency.repo.url",
            "https://maven-central.storage-download.googleapis.com/maven2"
          )
        }
      }
    }
  }
}

if (enableCloudBuild) {
  androidComponents {
    onVariants { variant ->
      variant.sources.manifests.addStaticManifestFile("src/cloud/AndroidManifest.xml")
    }
  }
}

dependencies {
  api(project(":crypto"))
  api(libs.androidx.room.runtime)
  api(libs.androidx.room.ktx)
  ksp(libs.androidx.room.compiler)
  api(libs.libsu.core)
  api(libs.libsu.service)
  api(libs.shizuku.api)
  implementation(libs.androidx.core.ktx)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation("com.github.luben:zstd-jni:${libs.versions.zstdJni.get()}@aar")
  if (enableCloudBuild) {
    implementation(libs.tdlib.android)
  }

  testImplementation(libs.junit)
  testImplementation(libs.zstd.jni)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.robolectric)
}
