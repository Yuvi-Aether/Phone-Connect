import dev.detekt.gradle.Detekt
import dev.detekt.gradle.extensions.DetektExtension
import org.jlleitschuh.gradle.ktlint.KtlintExtension
import org.jlleitschuh.gradle.ktlint.reporter.ReporterType

plugins {
    base
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt) apply false
    // this is necessary to avoid the plugins to be loaded multiple times
    // in each subproject's classloader
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.androidMultiplatformLibrary) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.kotlinJvm) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
}

allprojects {
    plugins.withId("org.jlleitschuh.gradle.ktlint") {
        extensions.configure<KtlintExtension> {
            version.set(rootProject.libs.versions.ktlint)
            ignoreFailures.set(false)
            outputToConsole.set(false)
            reporters {
                reporter(ReporterType.PLAIN)
                reporter(ReporterType.CHECKSTYLE)
                reporter(ReporterType.SARIF)
            }
            filter {
                exclude("**/build/**", "**/generated/**", "**/.gradle/**")
            }
        }
    }
    plugins.withId("dev.detekt") {
        extensions.configure<DetektExtension> {
            toolVersion.set(rootProject.libs.versions.detekt)
            source.setFrom(files("src"))
            config.setFrom(rootProject.files("config/detekt/detekt.yml"))
            buildUponDefaultConfig.set(true)
            ignoreFailures.set(false)
            basePath.set(rootDir)
        }
        tasks.withType<Detekt>().configureEach {
            exclude("**/build/**", "**/generated/**", "**/.gradle/**")
            reports {
                html.required.set(true)
                checkstyle.required.set(true)
                sarif.required.set(true)
            }
        }
        tasks.register("codeQuality") {
            group = "verification"
            description = "Checks formatting and code quality, including type-aware Detekt tasks."
            dependsOn(tasks.named("ktlintCheck"), tasks.withType<Detekt>())
        }
        tasks.matching { it.name == "check" }.configureEach {
            dependsOn("codeQuality")
        }
    }
}

val codeQuality by tasks.registering {
    group = "verification"
    description = "Checks Kotlin sources and Gradle scripts in every module."
    dependsOn("ktlintCheck", ":androidApp:codeQuality", ":desktopApp:codeQuality", ":shared:codeQuality")
}

tasks.named("check") {
    dependsOn(codeQuality, ":androidApp:check", ":desktopApp:check", ":shared:check")
}
