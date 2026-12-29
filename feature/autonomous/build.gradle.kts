import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.fot.feature.autonomous"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        testApplicationId = "com.fot.qx.zoocheck"
    }

    // Without it Android covers the screen with a warning about an old app after a device test.
    testOptions { targetSdk = 36 }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // java.time on Android 7. The app does the same for all of its code.
        isCoreLibraryDesugaringEnabled = true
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
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(project(":core:common"))
    implementation(project(":core:model"))
    implementation(project(":core:charts"))
    implementation(project(":core:indicators"))
    implementation(project(":core:strategy"))
    implementation(project(":core:marketdata"))
    implementation(project(":core:intelligence"))
    implementation(project(":core:autonomous"))
    implementation(project(":core:p23"))
    implementation(project(":core:phonemodel"))
    implementation(project(":core:security"))
    implementation(project(":core:fixtures"))
    implementation(project(":core:designsystem"))
    implementation(project(":feature:workspace"))
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    debugImplementation(libs.compose.ui.test.manifest)
    testImplementation(libs.junit)
}
