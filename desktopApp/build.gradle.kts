import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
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
    inputs.file("native/camera/build-camera.ps1")
    inputs.file("native/camera/MICROSOFT-LICENSE.txt")
    outputs.dir(layout.projectDirectory.dir("src/main/resources/camera"))
    commandLine("pwsh.exe", "-NoProfile", "-File", file("native/camera/build-camera.ps1"))
}

val gamepadBuild = layout.buildDirectory.dir("vigem-deps")
val gamepadResources = gamepadBuild.map { it.dir("resources") }
val buildWindowsGamepad by tasks.registering(Exec::class) {
    val native = file("native/gamepad/vigem")
    onlyIf { System.getProperty("os.name").startsWith("Windows") && System.getProperty("os.arch") == "amd64" }
    inputs.files(native.resolve("build-runtime.ps1"), native.resolve("PhoneConnectGamepad.cpp"))
    outputs.dir(gamepadResources)
    commandLine("pwsh.exe", "-NoProfile", "-File", native.resolve("build-runtime.ps1"), gamepadBuild.get().asFile)
}

sourceSets.main {
    resources.srcDir(gamepadResources)
}
tasks.processResources {
    dependsOn(buildWindowsGamepad)
}

val installerActions = rootProject.layout.buildDirectory.dir("installer/windows")
val installerPowerShell =
    providers
        .environmentVariable("SystemRoot")
        .map { "$it/System32/WindowsPowerShell/v1.0/powershell.exe" }
        .orElse("powershell.exe")
val buildInstallerActions by tasks.registering(Exec::class) {
    description = "Build and verify the shared Windows installer actions."
    onlyIf { System.getProperty("os.name").startsWith("Windows") }
    inputs.files(
        rootProject.fileTree("Packaging") {
            include("installer-actions*", "build-installer-actions.ps1")
        },
    )
    outputs.files(
        installerActions.map { it.file("PhoneConnectInstaller.dll") },
        installerActions.map { it.file("installer-actions-test.exe") },
    )
    commandLine(
        installerPowerShell.get(),
        "-NoProfile",
        "-NonInteractive",
        "-ExecutionPolicy",
        "Bypass",
        "-File",
        rootProject.file("Packaging/build-installer-actions.ps1"),
        "-OutputDirectory",
        installerActions.get().asFile,
    )
}
val configureWindowsMsi by tasks.registering(Exec::class) {
    description = "Add modern folder selection and uninstall guidance to the Windows MSI."
    onlyIf { System.getProperty("os.name").startsWith("Windows") }
    dependsOn(buildInstallerActions)
    commandLine(
        installerPowerShell.get(),
        "-NoProfile",
        "-NonInteractive",
        "-ExecutionPolicy",
        "Bypass",
        "-File",
        rootProject.file("Packaging/configure-msi.ps1"),
        "-MsiDirectory",
        layout.buildDirectory
            .dir("compose/binaries/main/msi")
            .get()
            .asFile,
        "-ActionsDll",
        installerActions.get().file("PhoneConnectInstaller.dll").asFile,
    )
}

compose.desktop {
    application {
        mainClass = "application.phoneconnect.MainKt"

        nativeDistributions {
            modules("jdk.crypto.ec")
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "phoneconnect"
            packageVersion = "1.0.0"
            windows {
                iconFile.set(project.file("src/main/resources/icons/phone-connect.ico"))
                dirChooser = true
            }
        }
    }
}

tasks.matching { it.name == "packageMsi" }.configureEach {
    dependsOn(buildInstallerActions)
    finalizedBy(configureWindowsMsi)
}
