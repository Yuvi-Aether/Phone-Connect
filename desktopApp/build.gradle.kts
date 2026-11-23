import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(project(":shared"))

    implementation(compose.desktop.currentOs)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutinesSwing)
    implementation(libs.jna.platform)

    implementation(libs.compose.uiToolingPreview)
    implementation(libs.compose.components.resources)
    testImplementation(libs.kotlin.testJunit)
}

val rebuildCamera by tasks.registering(Exec::class) {
    description = "Optionally rebuild the bundled Windows camera binaries from source."
    onlyIf { System.getProperty("os.name").startsWith("Windows") }
    inputs.file("native/build-camera.ps1")
    inputs.file("native/MICROSOFT-LICENSE.txt")
    outputs.dir(layout.projectDirectory.dir("src/main/resources/camera"))
    commandLine("pwsh.exe", "-NoProfile", "-File", file("native/build-camera.ps1"))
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
