import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(project(":shared"))

    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutinesSwing)
    implementation(libs.jna.platform)

    implementation(libs.compose.uiToolingPreview)
    implementation(libs.compose.components.resources)
    testImplementation(libs.kotlin.testJunit)
}

compose.desktop {
    application {
        mainClass = "application.phoneconnect.MainKt"

        nativeDistributions {
            modules("jdk.crypto.ec")
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "application.phoneconnect"
            packageVersion = "1.0.0"
            windows {
                iconFile.set(project.file("src/main/resources/icons/phone-connect.ico"))
            }
        }
    }
}
