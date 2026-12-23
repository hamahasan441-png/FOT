// Root build file for FOT.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}

// The Android runtime of the Robolectric tests. Gradle fetches it like every library, with its cache and its
// repeated tries. Robolectric itself would load it once in each test process, and one failed answer of the
// server then fails most tests of the app.
val robolectricSdk = configurations.create("robolectricSdk") { isTransitive = false }
dependencies { robolectricSdk(libs.robolectric.android) }
tasks.register<Sync>("robolectricRuntime") {
    from(robolectricSdk)
    into(layout.buildDirectory.dir("robolectric"))
}
