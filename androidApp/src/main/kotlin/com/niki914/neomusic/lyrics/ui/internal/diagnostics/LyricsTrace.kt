package com.niki914.neomusic.lyrics.ui.internal.diagnostics

internal fun lyricsTraceEnabled(): Boolean = androidx.core.os.TraceCompat.isEnabled()

internal fun beginLyricsTrace(name: String) {
    android.os.Trace.beginSection(name)
}

internal fun endLyricsTrace() {
    android.os.Trace.endSection()
}

internal inline fun <T> traceLyrics(name: String, block: () -> T): T {
    if (!lyricsTraceEnabled()) return block()
    beginLyricsTrace(name)
    try {
        return block()
    } finally {
        endLyricsTrace()
    }
}
