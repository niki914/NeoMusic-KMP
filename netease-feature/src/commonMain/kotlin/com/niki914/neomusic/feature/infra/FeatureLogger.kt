package com.niki914.neomusic.feature.infra

// WHY: call sites stay in Kotlin while the platform implementation (Swift AppLogger/os_log on Apple) is injected at composition, so entries land in the unified log under the app subsystem that the diagnostics exporter filters on.
interface FeatureLogger {
    fun info(category: String, message: String)
    fun error(category: String, message: String)
}

object NoopFeatureLogger : FeatureLogger {
    override fun info(category: String, message: String) = Unit
    override fun error(category: String, message: String) = Unit
}
