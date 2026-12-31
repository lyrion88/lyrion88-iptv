plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val syncServer = providers.gradleProperty("syncServer").orNull
    ?: providers.fileContents(rootProject.layout.projectDirectory.file("local.properties")).asText.orNull.orEmpty()
        .lineSequence().firstOrNull { it.startsWith("sync.server=") }?.substringAfter('=')?.trim().orEmpty()

// Waechst mit jedem Commit. Fire TV behaelt sonst Symbol und Startbild der ersten Installation im Zwischenspeicher.
val commits = providers.exec {
    commandLine("git", "rev-list", "--count", "HEAD")
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim().toIntOrNull() ?: 1 }

// Im veröffentlichten Quellcode steht die Nummer in einer Datei, dort fehlt der Verlauf.
val number = providers.fileContents(rootProject.layout.projectDirectory.file("version.txt")).asText
    .map { it.trim().toInt() }.orElse(commits)

android {
    namespace = "app.iptvplayer.tv"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "app.iptvplayer.tv"
        minSdk = 25
        targetSdk = 37
        versionCode = number.get()
        versionName = "0.2.${number.get()}"
        // Zum Messen neben der angemeldeten App: -PappSuffix=.test
        applicationIdSuffix = providers.gradleProperty("appSuffix").orNull
        // Vorgabe beim Verbinden, steht in local.properties und damit nicht im Repo.
        buildConfigField("String", "SYNC_SERVER", "\"$syncServer\"")
        // Sticks und Emulator (x86)
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86") }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Nur für eigene Geräte. Zum Weitergeben wird danach neu unterschrieben.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Die Lizenztexte gehören zu jeder weitergegebenen APK.
    sourceSets.named("main") { assets.srcDir("../LICENSES") }

    // Die Dekoder liegen dreifach bei, gepackt bleibt die Datei klein.
    packaging { jniLibs { useLegacyPackaging = true } }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":data"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.tv.material)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.okhttp)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.nextlib.ffmpeg)
    implementation(libs.media3.ui)
    implementation(libs.media3.ui.compose)
    // Nur der QR-Encoder: die Adresse für das Profilbild vom Handy. Selbst gebaut wäre Reed-Solomon fehleranfällig.
    implementation(libs.zxing.core)
    testImplementation(libs.junit)
}
