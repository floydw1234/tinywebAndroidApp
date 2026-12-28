import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

// Dev-bench API key, build-time only (audit CL-2). This script is the
// sole owner of build configuration; the key itself is owned by the
// developer's gitignored local.properties (project-relative, same file
// AGP reads for sdk.dir) under tw.dev.key. Only the debug build type
// consumes it below; defaultConfig pins "" so release/CI always ship
// the no-key behavior (NodeClient sends no x-api-key header). Absent
// file/key yields "". A present-but-unreadable local.properties fails
// the build: silently dropping the key would mask a broken dev setup.
val twDevKey: String = run {
    val localProperties = rootProject.file("local.properties")
    if (!localProperties.isFile) {
        ""
    } else {
        val properties = Properties()
        try {
            localProperties.inputStream().use { properties.load(it) }
        } catch (e: Exception) {
            throw GradleException(
                "Cannot read ${localProperties.absolutePath} (set tw.dev.key there for debug builds, or remove the file)",
                e,
            )
        }
        (properties.getProperty("tw.dev.key") ?: "").trim()
    }
}

// The key that signs release builds. The key file and its passwords stay
// on the computer that makes the release: local.properties (gitignored)
// names them, and without them a release build comes out unsigned.
//   tw.release.store=/full/path/to/tinyweb-release.p12
//   tw.release.store.password=...
//   tw.release.key.alias=tinyweb
//   tw.release.key.password=...
val releaseSigning: Properties = Properties().apply {
    val localProperties = rootProject.file("local.properties")
    if (localProperties.isFile) localProperties.inputStream().use { load(it) }
}
val releaseStore: String? = releaseSigning.getProperty("tw.release.store")?.trim()?.ifEmpty { null }

// Counts up with every commit, so Android refuses to put an older build
// over a newer one. 1 where git can't answer.
val commitCount: Int = try {
    providers.exec {
        workingDir = rootDir
        commandLine("git", "rev-list", "--count", "HEAD")
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim().toIntOrNull() ?: 1
} catch (e: Exception) {
    1
}

fun String.asJavaStringLiteral(): String = buildString {
    append('"')
    for (c in this@asJavaStringLiteral) {
        when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c.code < 0x20 || c.code == 0x7F) {
                append("\\u%04x".format(c.code))
            } else {
                append(c)
            }
        }
    }
    append('"')
}

android {
    packaging {
        resources {
            // Two of the glass-pass dependencies ship the
            // same OSGi manifest path; it is metadata the
            // app never reads.
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }
    namespace = "win.tinyweb.tinyweb"
    compileSdk = 36

    defaultConfig {
        applicationId = "win.tinyweb.tinyweb"
        minSdk = 26
        targetSdk = 36
        versionCode = commitCount
        versionName = "0.1.0"
        // Release/CI default: no dev key. Only debug overrides this.
        buildConfigField("String", "TW_DEV_KEY", "\"\"")
    }

    signingConfigs {
        if (releaseStore != null) create("release") {
            storeFile = file(releaseStore)
            storePassword = releaseSigning.getProperty("tw.release.store.password")
            keyAlias = releaseSigning.getProperty("tw.release.key.alias")
            keyPassword = releaseSigning.getProperty("tw.release.key.password")
        }
    }

    buildTypes {
        getByName("debug") {
            buildConfigField("String", "TW_DEV_KEY", twDevKey.asJavaStringLiteral())
        }
        release {
            // What a family's phone gets: not debuggable, so a computer the
            // phone trusts can't read the app's files, and no developer key.
            isDebuggable = false
            isMinifyEnabled = false
            if (releaseStore != null) signingConfig = signingConfigs.getByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    // Lets a whole PhoneModel run on the JVM against a local box.
    testOptions { unitTests.isReturnDefaultValues = true }
    buildFeatures {
        buildConfig = true
        compose = true
    }
}

dependencies {
    implementation(project(":wire"))
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    // Glass pass (Nov 20, 2026): real backdrop blur for the
    // iPhone-style glass chrome.
    implementation("dev.chrisbanes.haze:haze:1.6.8")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // QR scanning: CameraX (lifecycle-aware camera, maintained by Google)
    // + ML Kit barcode scanning (on-device, maintained by Google). Chosen
    // over ZXing's deprecated Camera1 embedding and over photo-library
    // pickers: the task forbids picking QR images from photos.
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    // QR display on the joiner's waiting screen (Android has no built-in
    // QR encoder; iOS uses CoreImage). ZXing core is pure Java.
    implementation("com.google.zxing:core:3.5.3")
    // Family map: OpenStreetMap tiles via osmdroid — open source, no API key.
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    // Watch playback: AndroidX Media3 (Google-maintained successor to
    // ExoPlayer). ExoPlayer streams the stream-token URL as-is with
    // HTTP range support.
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    // Voice/video calls: Stream's Android WebRTC (io.getstream) — the
    // actively maintained fork of Google's WebRTC for Android, shipping
    // the standard org.webrtc API from Maven Central. Google's own
    // org.webrtc:google-webrtc artifact is unmaintained/discontinued,
    // and building WebRTC from Chromium source is not viable here.
    // Media is direct phone-to-phone (DTLS-SRTP); the family box only
    // relays the signed signaling notes (wire Calls.kt).
    implementation("io.getstream:stream-webrtc-android:1.3.10")
    // FCM push wake-ups (K24): the box asks the hosted control plane to
    // send a high-priority data message ({"kind":"call-wake"}) when a
    // call invite lands while this phone is not polling. Versions come
    // from the Firebase BoM (33.5.1 -> firebase-messaging 24.0.3),
    // current stable for this project's AGP 8.5.2 / Kotlin 2.0.20.
    implementation(platform("com.google.firebase:firebase-bom:33.5.1"))
    implementation("com.google.firebase:firebase-messaging")
    testImplementation("junit:junit:4.13.2")
}
