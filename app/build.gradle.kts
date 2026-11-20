plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

// Dev-bench API key, build-time only (mirrors the iPhone dev build's
// Local.xcconfig). Read from the webui checkout's gitignored .env.local;
// absent file/variable yields an empty key (no header on the wire).
val twDevKey: String = run {
    val envFile = File(System.getProperty("user.home"), "TinyWebC-wt-webui/webui/.env.local")
    if (!envFile.isFile) {
        ""
    } else {
        envFile.readLines().firstNotNullOfOrNull { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") || !line.contains('=')) {
                null
            } else {
                val key = line.substringBefore('=').trim()
                if (key != "TW_DEV_KEY") {
                    null
                } else {
                    line.substringAfter('=').trim()
                        .removeSurrounding("\"")
                        .removeSurrounding("'")
                }
            }
        } ?: ""
    }
}

fun String.asJavaStringLiteral(): String =
    "\"" + replace("\\", "\\\\").replace("\"", "\\\"") + "\""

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
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("String", "TW_DEV_KEY", twDevKey.asJavaStringLiteral())
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
    implementation("androidx.compose.ui:ui-tooling-preview")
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
