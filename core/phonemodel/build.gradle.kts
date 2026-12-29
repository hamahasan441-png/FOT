import javax.inject.Inject

plugins {
    alias(libs.plugins.android.library)
}

// Java, not Kotlin: LiteRT-LM is built with Kotlin 2.4, whose classes the Kotlin compiler of this build cannot read. Java can.
android {
    namespace = "com.fot.core.phonemodel"
    compileSdk = 36
    defaultConfig { minSdk = 24 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    testOptions {
        // Robolectric has the runtime of this Android version only.
        targetSdk = 36
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.dependsOn(":robolectricRuntime")
                it.systemProperty("robolectric.offline", "true")
                it.systemProperty("robolectric.dependency.dir", rootProject.layout.buildDirectory.dir("robolectric").get().asFile.path)
            }
        }
    }
}

// The library holds code of many others, whose licences ask that their notices go with it. They are a file of the AAR that Android leaves out.
val libraryFile = configurations.create("litertlmFile") { isTransitive = false }
abstract class CopyNotices @Inject constructor(private val archives: ArchiveOperations, private val files: FileSystemOperations) : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val library: ConfigurableFileCollection
    @get:OutputDirectory abstract val output: DirectoryProperty
    @TaskAction fun copy() {
        files.sync {
            from(archives.zipTree(library.singleFile)) { include("THIRD_PARTY_NOTICE.txt"); rename { "LITERT-LM-NOTICES.txt" } }
            into(output.dir("licenses"))
        }
        check(output.file("licenses/LITERT-LM-NOTICES.txt").get().asFile.length() > 0) { "The library has no notices." }
    }
}
val copyNotices = tasks.register<CopyNotices>("copyLibraryNotices") { library.from(libraryFile) }
androidComponents.onVariants { variant -> variant.sources.assets?.addGeneratedSourceDirectory(copyNotices, CopyNotices::output) }

dependencies {
    libraryFile("${libs.litertlm.android.get().module}:${libs.versions.litertlm.get()}@aar")
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(libs.litertlm.android) {
        // Its Kotlin 2.4 and coroutines 1.11 would replace those of the whole app. What LiteRtRunner calls exists in ours:
        // only its annotated tool sets need kotlin-reflect, and only its Flow answers need the newer coroutines.
        exclude(group = "org.jetbrains.kotlin")
        exclude(group = "org.jetbrains.kotlinx")
    }
    implementation(libs.gson)
    runtimeOnly(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
