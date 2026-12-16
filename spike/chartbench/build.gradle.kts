import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Phase 2 chart-renderer spike application. NOT shipped in :app; NOT a production module.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.fot.spike.chartbench"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.fot.spike.chartbench"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "0.2.0-spike"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    debugImplementation(libs.compose.ui.tooling)

    implementation(project(":core:charts"))
    implementation(project(":core:model"))

    // Candidate 1: Vico 3.2.3 (Apache-2.0; 3.3.0+ requires compileSdk 37, above verified baseline)
    implementation(libs.vico.compose.m3)
    // Candidate 2: MPAndroidChart (Apache-2.0, JitPack)
    implementation(libs.mpandroidchart)
    // Candidate 3: TradingView Lightweight Charts 5.4.0 (Apache-2.0) bundled as local JS asset in a WebView.
}
