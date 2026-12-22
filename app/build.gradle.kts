import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.fot.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.fot.app"
        minSdk = 24
        targetSdk = 36
        versionCode = 4
        versionName = "0.2.2-phase2.2-autonomous-quant"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "FOT_PERF_TRACING", "true")
        }
        release {
            isMinifyEnabled = false
            buildConfigField("boolean", "FOT_PERF_TRACING", "false")
        }
        // V5 G02: profileable benchmark variant. Release stays untouched; tracing is enabled here
        // only for benchmark measurements and is disabled in release (FOT_PERF_TRACING=false).
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            isMinifyEnabled = false
            matchingFallbacks += listOf("release")
            buildConfigField("boolean", "FOT_PERF_TRACING", "true")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // V5 C01: java.time (chart axis, D04 formatters, DualHvnEngine) on minSdk 24 needs library desugaring.
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "1024m"
                // Robolectric resolves runtime SDKs independently of Gradle repositories.
                // Use the canonical Maven Central endpoint, without bypassing TLS or checksums.
                it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
            }
        }
    }

    lint {
        warningsAsErrors = false
        abortOnError = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.work.runtime.ktx)
    implementation(libs.room.runtime)
    implementation(libs.datastore.preferences)
    implementation(libs.okhttp)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.metrics.performance)
    debugImplementation(libs.compose.ui.tooling)

    implementation(project(":core:common"))
    implementation(project(":core:model"))
    implementation(project(":core:charts"))
    implementation(project(":core:indicators"))
    implementation(project(":core:strategy"))
    implementation(project(":core:marketdata"))
    implementation(project(":core:intelligence"))
    implementation(project(":core:fixtures"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:database"))
    implementation(project(":core:network"))
    implementation(project(":core:security"))
    implementation(project(":feature:dashboard"))
    implementation(project(":feature:workspace"))
    implementation(project(":feature:marketwatch"))
    implementation(project(":feature:intelligence"))
    implementation(project(":feature:research"))
    implementation(project(":feature:virtual"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:autonomous"))
    // V5 H02: FotApplication switches the point-in-time guard off outside debug builds.
    implementation(project(":core:autonomous"))
    implementation(project(":core:p23"))

    testImplementation(project(":core:autonomous"))
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.work.testing)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.compose.ui.test.manifest)
}
