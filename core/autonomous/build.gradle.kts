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
    implementation(project(":core:indicators"))
    implementation(project(":core:strategy"))
    implementation(project(":core:marketdata"))
    implementation(project(":core:intelligence"))
    implementation(project(":core:charts"))
    implementation(libs.kotlinx.serialization.json)
    testImplementation(project(":core:fixtures"))
    testImplementation(libs.junit)
}
