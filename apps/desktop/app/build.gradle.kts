import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":bitchat-core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.kotlinx.coroutines.swing)
    testImplementation(libs.junit)
}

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
            modules("java.naming", "jdk.unsupported")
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
