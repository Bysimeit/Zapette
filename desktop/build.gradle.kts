import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

val zapetteVersion = providers.gradleProperty("zapette.version").get()
val displayVersion = providers.environmentVariable("ZAPETTE_VERSION_NAME").orElse(zapetteVersion)
val installerVersion = providers.environmentVariable("ZAPETTE_PACKAGE_VERSION").orElse(zapetteVersion)
val vlcDir = providers.gradleProperty("vlcDir").orElse("C:/Program Files/VideoLAN/VLC")

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation("net.java.dev.jna:jna-platform:5.18.1")
}

val vlcResources = layout.buildDirectory.dir("vlc")

val prepareVlc = tasks.register<Sync>("prepareVlc") {
    from(vlcDir) {
        include("libvlc.dll", "libvlccore.dll", "COPYING.txt", "plugins/**")
        exclude(
            "plugins/plugins.dat",
            "plugins/gui/**",
            "plugins/lua/**",
            "plugins/visualization/**",
            "plugins/video_splitter/**",
            "plugins/stream_out/**",
            "plugins/access_output/**",
            "plugins/mux/**",
            "plugins/control/**",
            "plugins/services_discovery/**",
        )
    }
    into(vlcResources.map { it.dir("windows/vlc") })
    doFirst {
        check(file(vlcDir.get()).resolve("libvlc.dll").isFile) {
            "libvlc.dll not found in ${vlcDir.get()}: install VLC 3 (64-bit) or pass -PvlcDir=<folder>"
        }
    }
}

tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(prepareVlc) }

compose.desktop {
    application {
        mainClass = "dev.zapette.desktop.MainKt"
        jvmArgs += listOf("-Dzapette.version=${displayVersion.get()}", "-Xss4m")
        providers.gradleProperty("packagingJdk").orNull?.let { javaHome = it }

        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "Zapette"
            packageVersion = installerVersion.get()
            description = "Zapette IPTV player"
            vendor = "Zapette"
            copyright = "Copyright (c) 2026 Zapette"
            licenseFile.set(rootProject.file("LICENSE.md"))
            appResourcesRootDir.set(vlcResources)
            modules("java.naming", "java.net.http", "jdk.crypto.ec", "jdk.localedata", "jdk.unsupported", "java.sql")

            windows {
                iconFile.set(project.file("packaging/zapette.ico"))
                menuGroup = "Zapette"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "4f1b9a52-7c3e-4d0a-9b8e-2a6f5c1d7e93"
            }
        }
    }
}
