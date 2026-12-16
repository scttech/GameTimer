plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-test-fixtures`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        allWarningsAsErrors = true
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

// Pure Kotlin: this module must never depend on Android classes.
dependencies {
    api(libs.kotlinx.coroutines.core)
    // WebSocket client for the LG TV (spec-listed). It is plain JVM, so the domain stays free of Android classes.
    implementation(libs.okhttp)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testFixturesApi(libs.kotlinx.coroutines.core)
}
