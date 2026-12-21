import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":bitchat-core"))
    implementation(project(":nostr"))
    implementation(libs.jna.platform)
    implementation(libs.zxing.core)
    implementation(libs.zxing.javase)
    implementation(libs.org.json)
    implementation(libs.meshtastic.protobufs)
    implementation(libs.jserialcomm)
    implementation(libs.bluez.dbus)
    implementation(libs.dbus.java.unixsocket)
    // Compose ships one artifact with every desktop OS's binaries; packaging keeps only the target OS's.
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.swing)
    testImplementation(libs.junit)
}

// Native audio core (shared C++ modem + JNI), built with CMake for the current OS and shipped as an app resource.
val nativeSource = rootProject.layout.projectDirectory.dir("native")
val nativeBuild = layout.buildDirectory.dir("native/cmake")
val osName = System.getProperty("os.name").lowercase()
val resourceFolder = (if ("windows" in osName) "windows" else if ("mac" in osName) "macos" else "linux") + "-" +
    (if (System.getProperty("os.arch") in setOf("aarch64", "arm64")) "arm64" else "x64")
val javaHome = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }
    .map { it.metadata.installationPath.asFile.absolutePath }

val configureNative = tasks.register<Exec>("configureNative") {
    inputs.file(nativeSource.file("CMakeLists.txt"))
    outputs.dir(nativeBuild)
    doFirst { environment("JAVA_HOME", javaHome.get()) }
    // The vendored Rattlegram modem only accepts GCC or Clang, so Windows uses Visual Studio's clang-cl.
    val toolset = if ("windows" in osName) listOf("-T", "ClangCL") else emptyList()
    commandLine(listOf("cmake", "-S", nativeSource.asFile.absolutePath, "-B", nativeBuild.get().asFile.absolutePath,
                       "-DCMAKE_BUILD_TYPE=Release") + toolset)
}

val buildNative = tasks.register<Exec>("buildNative") {
    dependsOn(configureNative)
    inputs.dir(nativeSource)
    outputs.dir(nativeBuild)
    commandLine("cmake", "--build", nativeBuild.get().asFile.absolutePath, "--config", "Release", "--parallel")
}

val nativeResources = layout.buildDirectory.dir("native/resources")
val collectNative = tasks.register<Sync>("collectNative") {
    dependsOn(buildNative)
    from(nativeBuild) { include("**/*roma_audio.dll", "**/*roma_ble.dll", "**/libroma_audio.so", "**/libroma_audio.dylib") }
    eachFile { path = "$resourceFolder/$name" }
    includeEmptyDirs = false
    into(nativeResources)
}

tasks.test {
    dependsOn(collectNative)
    systemProperty("roma.native.dir", nativeResources.get().dir(resourceFolder).asFile.absolutePath)
}

tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(collectNative) }

compose.desktop {
    application {
        mainClass = "org.roma.desktop.MainKt"
        nativeDistributions {
            // Unsigned for now (decision 2026-12-17); per-user install needs no administrator prompt.
            targetFormats(TargetFormat.Msi, TargetFormat.Deb)
            packageName = "ROMA"
            packageVersion = "0.1.0"
            description = "ROMA: conversas por Bluetooth, rádio LoRa e áudio, sem internet"
            vendor = "Roma"
            modules("java.naming", "java.prefs", "java.desktop", "jdk.unsupported")
            appResourcesRootDir.set(nativeResources)
            windows {
                menuGroup = "ROMA"
                shortcut = true
                menu = true
                perUserInstall = true
                dirChooser = true
                // Never change: Windows uses it to upgrade an installed ROMA in place.
                upgradeUuid = "5B1E6F0A-3C2D-4E8B-9A71-0D4C2B6E9F13"
                iconFile.set(project.file("icons/roma.ico"))
            }
            linux {
                packageName = "roma"
                debMaintainer = "roma@users.noreply.github.com"
                iconFile.set(project.file("icons/roma.png"))
            }
        }
    }
}
