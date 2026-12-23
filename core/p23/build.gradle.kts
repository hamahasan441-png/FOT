plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:common"))
    implementation(project(":core:marketdata"))
    implementation(project(":core:autonomous"))
    implementation(project(":core:charts"))
    implementation(project(":core:strategy"))
    implementation(project(":core:indicators"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.xz)
    testImplementation(project(":core:fixtures"))
    testImplementation(libs.junit)
}

// V5 G02: JVM chart-layer micro-benchmark at 600 bars (report-only, JVM — NOT ACCEPTANCE).
// `testClasses` compiles the benchmark main class in the test source set; the task prints
// allocations and timings and writes schema-v1 JSON + Markdown to build/reports/perf.
val chartLayerBenchmark by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Runs the report-only JVM chart-layer micro-benchmark at 600 bars."
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.fot.core.p23.benchmark.ChartLayerBenchmarkKt")
    val perfDir = layout.buildDirectory.dir("reports/perf").get().asFile
    doFirst { perfDir.mkdirs() }
    args("--bars=600", "--warmup=30", "--iterations=30", "--alloc-iterations=5", "--out-dir=${perfDir.absolutePath}")
}
