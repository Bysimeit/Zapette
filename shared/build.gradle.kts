import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

val composeVersion = "1.12.2"

kotlin {
    android {
        namespace = "dev.zapette.shared"
        compileSdk = 37
        minSdk = 24
        androidResources { enable = true }
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain.dependencies {
            api("org.jetbrains.compose.runtime:runtime:$composeVersion")
            api("org.jetbrains.compose.foundation:foundation:$composeVersion")
            api("org.jetbrains.compose.ui:ui:$composeVersion")
            api("org.jetbrains.compose.material3:material3:1.9.0")
            api("org.jetbrains.compose.components:components-resources:$composeVersion")
            api("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
            api("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-savedstate:2.10.0")
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            api("com.squareup.okhttp3:okhttp:4.12.0")
            api("com.google.code.gson:gson:2.13.2")
            api("io.coil-kt.coil3:coil-compose:3.6.3")
            api("io.coil-kt.coil3:coil-network-okhttp:3.6.3")
        }
        androidMain.dependencies {
            api("androidx.activity:activity-compose:1.11.0")
        }
        getByName("desktopMain").dependencies {
            api("org.json:json:20250517")
            api("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
        }
        getByName("desktopTest").dependencies {
            implementation("junit:junit:4.13.2")
            implementation("com.squareup.okhttp3:mockwebserver:4.12.0")
        }
    }
}

compose.resources {
    publicResClass = true
    packageOfResClass = "dev.zapette.resources"
    generateResClass = always
}
