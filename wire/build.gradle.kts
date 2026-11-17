plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    // Bouncy Castle: Ed25519 signatures + ChaCha/XSalsa primitives on the JVM.
    // Chosen over libsodium JNI bindings because the wire module must stay
    // pure-Kotlin/JVM with no native libraries to compile or ship.
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnit()
}
