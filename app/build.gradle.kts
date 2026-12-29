import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// The owner's signing key, which is never in this repository: its place and password come from the environment
// or from keystore.properties, which Git ignores. Without them the release APK is unsigned. See tools/signing/README.md.
val signingFile = Properties().apply { rootProject.file("keystore.properties").takeIf { it.isFile }?.inputStream()?.use(::load) }
fun signingValue(name: String): String? = (providers.environmentVariable(name).orNull ?: signingFile.getProperty(name))?.takeIf { it.isNotBlank() }
val ownerKey = signingValue("FOT_KEYSTORE_FILE")
val ownerPassword = signingValue("FOT_KEYSTORE_PASSWORD")
require((ownerKey == null) == (ownerPassword == null)) { "Signing needs both FOT_KEYSTORE_FILE and FOT_KEYSTORE_PASSWORD." }

android {
    namespace = "com.fot.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.fot.app"
        minSdk = 24
        targetSdk = 36
        versionCode = signingValue("FOT_VERSION_CODE")?.toInt() ?: 6
        versionName = "0.4.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (ownerKey != null) create("owner") {
            storeFile = file(ownerKey)
            storeType = "PKCS12"
            storePassword = ownerPassword
            keyAlias = "fot"
            // A PKCS12 file has one password for itself and for its key.
            keyPassword = ownerPassword
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "FOT_PERF_TRACING", "true")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("owner")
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
        // java.time and java.nio.file exist only from Android 8 on, and minSdk is 24. The library is the one with nio.
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        // The library that runs a model file on the phone is for 64-bit ARM. Its copy for emulators would add 27 MB.
        jniLibs.excludes += "lib/x86_64/liblitertlm_jni.so"
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "1024m"
                it.dependsOn(":robolectricRuntime")
                it.systemProperty("robolectric.offline", "true")
                it.systemProperty("robolectric.dependency.dir", rootProject.layout.buildDirectory.dir("robolectric").get().asFile.path)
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
    implementation(project(":feature:workspace"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:autonomous"))
    // V5 H02: FotApplication switches the point-in-time guard off outside debug builds.
    implementation(project(":core:autonomous"))
    implementation(project(":core:p23"))

    testImplementation(project(":core:autonomous"))
    testImplementation(project(":core:phonemodel"))
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.work.testing)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.compose.ui.test.manifest)
}
