import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

// WHY: Host unit tests extract the desktop sqlite-bundled-jvm native lib into build/ instead of loading the Android AAR .so.
val sqliteNativeDir = layout.buildDirectory.dir("tmp/sqlite-native")
val sqliteBundledJvmConfiguration = configurations.register("sqliteBundledJvm") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}
val extractSqliteNative by tasks.registering(Copy::class) {
    val osName = System.getProperty("os.name").lowercase()
    val osArch = System.getProperty("os.arch").lowercase()
    val nativeEntry = when {
        osName.contains("mac") -> if (osArch.contains("arm") || osArch.contains("aarch64")) "natives/osx_arm64/libsqliteJni.dylib" else "natives/osx_x64/libsqliteJni.dylib"
        osName.contains("linux") -> if (osArch.contains("arm") || osArch.contains("aarch64")) "natives/linux_arm64/libsqliteJni.so" else "natives/linux_x64/libsqliteJni.so"
        osName.contains("win") -> "natives/windows_x64/sqliteJni.dll"
        else -> null
    }
    onlyIf { nativeEntry != null }
    from(sqliteBundledJvmConfiguration.map { zipTree(it.singleFile) })
    if (nativeEntry != null) {
        include(nativeEntry)
    }
    eachFile { path = name }
    into(sqliteNativeDir)
}

android {
    namespace = "com.niki914.neomusic.android"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.all {
            it.dependsOn(extractSqliteNative)
            it.systemProperty(
                "java.library.path",
                sqliteNativeDir.get().asFile.absolutePath +
                    File.pathSeparator +
                    (System.getProperty("java.library.path") ?: ""),
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

dependencies {
    api(project(":music-domain"))
    api(project(":netease-feature"))
    implementation(project(":netease-protocol"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.ktor.client.core)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.sqlite.bundled)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
    testImplementation("androidx.sqlite:sqlite-bundled-jvm:${libs.versions.sqlite.get()}")
    add(sqliteBundledJvmConfiguration.name, "androidx.sqlite:sqlite-bundled-jvm:${libs.versions.sqlite.get()}")
}
