import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.swing)

    testImplementation(kotlin("test"))
    testImplementation(compose.desktop.uiTestJUnit4)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.kotlinx.coroutines.test)

    constraints {
        // Compose's ui-test-junit4 brings Truth 1.0.1, which brings Guava 28.1-android. GHSA-xxph-c9ww-hj94 (HIGH),
        // GHSA-7g45-4rm6-3mm3, GHSA-5mg8-w23w-74h3 affect it. 33.7.2 has the fixes, as in the Android tests.
        testImplementation(libs.guava)
    }
}

tasks.test {
    useJUnitPlatform()
    // Compose renders off-screen with Skia, so the UI tests need no display.
    systemProperty("java.awt.headless", "true")
}

compose.desktop {
    application {
        mainClass = "io.github.jkanie.eventken.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Msi, TargetFormat.Dmg)
            packageName = "eventken"
            packageVersion = "0.1.0"
            description = "Search public events, save them, manage feeds."
        }
    }
}
