import java.text.SimpleDateFormat
import java.util.Date

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Minutes since 1970: always grows, so a newer build installs over an older one
// no matter whether it was built on GitHub or on a PC.
// The build for the trial on a virtual TV (.github/workflows/trial.yml): the same code for the
// emulator's processor, with the debug key; never released.
val tvTrial = project.hasProperty("tvTrial")
val buildStamp = (System.currentTimeMillis() / 60_000L).toInt()
val buildName = System.getenv("GITHUB_RUN_NUMBER")?.let { "0.1.$it" }
    ?: ("0.1-" + SimpleDateFormat("MMdd.HHmm").format(Date()))

android {
    namespace = "hu.otthon.launcher"
    // 35 for Media3 1.5 and its FFmpeg decoder; the TVs are still targeted as 34
    compileSdk = 35

    defaultConfig {
        applicationId = "hu.otthon.launcher"
        minSdk = 26
        targetSdk = 34
        versionCode = buildStamp
        versionName = buildName
        // the VLC engine's native code: the TVs' ARM processors only (most run 32-bit, a few 64-bit only)
        ndk { abiFilters += if (tvTrial) setOf("x86") else setOf("armeabi-v7a", "arm64-v8a") }
        // Prehistorik 2's engine (app/src/main/cpp): libmodplug is C++, linked in statically
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_static" } }
    }

    // the NDK and CMake are fetched by the Android SDK the first time (their licences are accepted
    // by tools/setup-windows.ps1); the engine's own sources are fetched by CMakeLists.txt
    ndkVersion = "26.1.10909125"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // The release key is never in the repository: the build takes it from the environment
    // (in GitHub Actions from the repository's secrets SIGNING_KEYSTORE_B64 and SIGNING_PASSWORD).
    // Without it the release is not signed, and the build stops before publishing anything.
    val signingFile = System.getenv("SIGNING_STORE_FILE")
    signingConfigs {
        create("release") {
            if (signingFile != null) {
                storeFile = file(signingFile)
                storeType = "pkcs12"
                storePassword = System.getenv("SIGNING_PASSWORD")
                keyAlias = System.getenv("SIGNING_ALIAS") ?: "otthon"
                keyPassword = System.getenv("SIGNING_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (tvTrial) signingConfigs.getByName("debug") else if (signingFile != null) signingConfigs.getByName("release") else null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        // the start-up test runs the screens on Robolectric, with the app's own resources
        unitTests.isIncludeAndroidResources = true
    }
    lint {
        // reported, not blocking: the report is kept with each build
        abortOnError = false
        checkReleaseBuilds = false
        // also into the build's log, to read without downloading the report
        textReport = true
        textOutput = file("build/reports/lint-results.txt")
    }
    packaging {
        // the native libraries packed (the VLC engine's are large): a smaller download, unpacked on install
        jniLibs { useLegacyPackaging = true }
        resources {
            excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
        }
    }
}

dependencies {
    // the logic that needs no Android (its own tests run without Robolectric)
    implementation(project(":core"))
    // Windows (SMB) shares, for the wallpapers on the NAS; Bouncy Castle gives it MD4 for NTLM
    implementation("com.hierynomus:smbj:0.13.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
    // installs the baseline profile (src/main/baseline-prof.txt) on the TV, so the system compiles
    // the launcher ahead of time instead of while it runs
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    // the film library's player: Dolby Vision, HDR, the TV's own decoders, MKV/MP4, subtitles
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    // Dolby TrueHD, DTS (and DTS-HD), Dolby Digital decoded by the player itself (FFmpeg, LGPL), for
    // TVs without those decoders; built for Media3 1.5 by Jellyfin
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1")
    // the second engine, for what Media3 and the TV's decoders cannot play (old AVIs, DivX 3, WMV,
    // RealMedia, DTS and WMA sound…): VLC's, with its own decoders
    implementation("org.videolan.android:libvlc-all:3.6.0")

    testImplementation("junit:junit:4.13.2")
    // the real org.json: Android's own is only there on a device
    testImplementation("org.json:json:20240303")
    // the screens started off the TV (StartTest)
    testImplementation("org.robolectric:robolectric:4.13")
}
