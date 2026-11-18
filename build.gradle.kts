plugins {
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "2.0.20" apply false
    id("org.jetbrains.kotlin.jvm") version "2.0.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.20" apply false
    // Google Services: processes app/google-services.json (gitignored,
    // placed on the dev host) into the resources Firebase needs.
    id("com.google.gms.google-services") version "4.4.2" apply false
}
