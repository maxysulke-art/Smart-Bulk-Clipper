plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }

val generatedSplixLauncherRes = layout.buildDirectory.dir("generated/res/splixLauncherIcons/main")
val splixPython = providers.environmentVariable("SPLIX_PYTHON").orElse("python3")
val generateSplixLauncherIcons = tasks.register<Exec>("generateSplixLauncherIcons") {
    val masterArtwork = rootProject.file("branding/splix_logo_source.webp")
    val generator = rootProject.file("scripts/generate_splix_launcher_icons.py")
    inputs.file(masterArtwork)
    inputs.file(generator)
    outputs.dir(generatedSplixLauncherRes)
    commandLine(splixPython.get(), generator.absolutePath, masterArtwork.absolutePath, generatedSplixLauncherRes.get().asFile.absolutePath)
}

android {
 namespace = "com.maxysulke.smartbulkclipper"; compileSdk = 35
 defaultConfig { applicationId = "com.maxysulke.smartbulkclipper"; minSdk = 26; targetSdk = 35; versionCode = 1; versionName = "1.0.0"; ndk { abiFilters += "arm64-v8a" } }
 sourceSets.getByName("main").res.srcDir(generatedSplixLauncherRes)
 packaging { jniLibs { useLegacyPackaging = true } }
 compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
 kotlinOptions { jvmTarget = "17" }
}

tasks.named("preBuild").configure { dependsOn(generateSplixLauncherIcons) }

dependencies {
 implementation("androidx.core:core-ktx:1.15.0")
 implementation("androidx.activity:activity-compose:1.10.0")
 implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
 implementation("androidx.compose.ui:ui:1.7.6")
 implementation("androidx.compose.ui:ui-tooling-preview:1.7.6")
 implementation("androidx.compose.material3:material3:1.3.1")
 implementation("androidx.compose.material:material-icons-extended:1.7.6")
 implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
 implementation("com.github.android-development-tools.youtubedl-android-maintained:library:main-SNAPSHOT")
 implementation("com.github.android-development-tools.youtubedl-android-maintained:ffmpeg:main-SNAPSHOT")
 implementation("dev.ffmpegkit-maintained:ffmpeg-kit-full:8.1.9")
 testImplementation("junit:junit:4.13.2")
}
