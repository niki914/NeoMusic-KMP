import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.skie)
}

kotlin {
    val xcframeworkName = "NeoMusicCore"
    val xcf = XCFramework(xcframeworkName)

    listOf(
        iosArm64(),
        iosSimulatorArm64(),
    ).forEach { target ->
        target.binaries.framework {
            baseName = xcframeworkName
            isStatic = true
            freeCompilerArgs += listOf("-Xbinary=bundleId=com.niki914.neomusic.core")
            xcf.add(this)
            export(project(":music-domain"))
            export(project(":netease-feature"))
        }
    }

    applyDefaultHierarchyTemplate()

    sourceSets {
        commonMain.dependencies {
            api(project(":music-domain"))
            api(project(":netease-feature"))
            implementation(project(":netease-protocol"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

skie {
    analytics {
        enabled.set(false)
    }
}

tasks.register<Sync>("syncNeoMusicCoreDebugXCFramework") {
    dependsOn("assembleNeoMusicCoreDebugXCFramework")
    from(layout.buildDirectory.dir("XCFrameworks/debug/NeoMusicCore.xcframework"))
    into(layout.buildDirectory.dir("XCFrameworks/NeoMusicCore.xcframework"))
}

tasks.register<Sync>("syncNeoMusicCoreReleaseXCFramework") {
    dependsOn("assembleNeoMusicCoreReleaseXCFramework")
    from(layout.buildDirectory.dir("XCFrameworks/release/NeoMusicCore.xcframework"))
    into(layout.buildDirectory.dir("XCFrameworks/NeoMusicCore.xcframework"))
}
