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
    implementation(libs.r8)
    testImplementation(project(":core:fixtures"))
    testImplementation(libs.junit)
}

// VectorBtWorkerParityTest runs the Python worker, so a change there must run the tests again and not use the build cache.
tasks.test {
    inputs.files(rootProject.fileTree("services/vectorbt_worker/vectorbt_worker") { include("*.py") }).withPropertyName("vectorbtWorker").withPathSensitivity(PathSensitivity.RELATIVE)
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

// Phase 05/13: the research of the app on real prices. It needs the network and the owner's agreement to
// the terms of the archive, so no other task depends on it. Usage: see RealDataCheck.kt.
tasks.register<JavaExec>("realDataCheck") {
    group = "verification"
    description = "Downloads public exchange candles and runs the level study, the model comparison or a mission on them."
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.fot.core.p23.benchmark.RealDataCheckKt")
    maxHeapSize = "3g"
}

// How often the full test accepts rules whose truth is known, on made-up prices. Usage: see JudgePower.kt.
tasks.register<JavaExec>("judgePower") {
    group = "verification"
    description = "Measures what the full test of a rule can see, and how often it accepts a rule without an edge."
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.fot.core.p23.benchmark.JudgePower")
    maxHeapSize = "3g"
}

// A fully local stress run on generated OHLC. No credentials, prices or downloads.
tasks.register<JavaExec>("levelFixture") {
    group = "verification"
    description = "Run eight UTC folds on 60 generated months and verify the sealed synthetic export."
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.fot.core.p23.benchmark.LevelFixture")
    maxHeapSize = "768m"
    args(layout.buildDirectory.dir("reports/levelFixture").get().asFile.absolutePath)
}
