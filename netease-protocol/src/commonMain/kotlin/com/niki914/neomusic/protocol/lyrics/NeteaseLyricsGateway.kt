package com.niki914.neomusic.protocol.lyrics

import com.niki914.neomusic.domain.gateway.LyricsGateway
import com.niki914.neomusic.domain.gateway.LyricsProvider
import com.niki914.neomusic.domain.lyrics.LyricsDocumentParser
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.LyricAugmentedClock
import com.niki914.neomusic.domain.model.LyricDocument
import com.niki914.neomusic.domain.model.LyricLine
import com.niki914.neomusic.domain.model.RawLyrics
import com.niki914.neomusic.protocol.transport.EapiProfile
import com.niki914.neomusic.protocol.transport.NeteaseHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class NeteaseLyricsGateway(
    private val client: NeteaseHttpClient,
    private val providers: List<LyricsProvider> = emptyList(),
) : LyricsGateway {
    override suspend fun fetchRawLyrics(trackId: Long, credential: AuthCredential?): RawLyrics {
        try {
            val response = client.eapiRaw(
                path = "/api/song/lyric/v1",
                fields = mapOf(
                    "id" to JsonPrimitive(trackId),
                    "lv" to JsonPrimitive(-1),
                    "tv" to JsonPrimitive(-1),
                    "yv" to JsonPrimitive(-1),
                    "rv" to JsonPrimitive(-1),
                    "kv" to JsonPrimitive(-1),
                ),
                credential = credential,
                profile = EapiProfile.ACCOUNT,
                retryTls = true,
            )
            val lrc = lyricText(response, "lrc")
            val tlyric = lyricText(response, "tlyric")
            val yrc = lyricText(response, "yrc")
            val ytlrc = lyricText(response, "ytlrc")
            val augmented = LyricsDocumentParser.augmentWithClock(lrc, yrc)
            val translation = when (augmented.clock) {
                LyricAugmentedClock.ORIGINAL_LRC -> tlyric.ifBlank { ytlrc }
                LyricAugmentedClock.STANDALONE_YRC -> ytlrc.ifBlank { tlyric }
            }
            return RawLyrics(
                original = augmented.text,
                translation = translation,
                timingChecked = true,
                timingVersion = RawLyrics.CURRENT_TIMING_VERSION,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: DomainError.AuthenticationRequired) {
            throw e
        } catch (_: DomainError) {
            currentCoroutineContext().ensureActive()
        }
        val legacy = client.eapiRaw(
            path = "/api/song/lyric",
            fields = mapOf(
                "id" to JsonPrimitive(trackId),
                "lv" to JsonPrimitive(-1),
                "tv" to JsonPrimitive(-1),
            ),
            credential = credential,
            profile = EapiProfile.ACCOUNT,
            retryTls = true,
        )
        return RawLyrics(
            original = lyricText(legacy, "lrc"),
            translation = lyricText(legacy, "tlyric"),
            timingChecked = null,
            timingVersion = null,
        )
    }

    override suspend fun fetchWordTimedLyrics(trackId: Long, cachedOnly: Boolean): LyricDocument? {
        for (provider in providers) {
            val doc = provider.fetchWordTimedLyrics(trackId, cachedOnly)
            if (doc != null && doc.hasWordTimings) return doc
        }
        return null
    }

    suspend fun resolveLyricsWithFallback(
        trackId: Long,
        baseDocument: LyricDocument,
        neteaseTranslation: String = "",
        enabled: Boolean = true,
        cachedOnly: Boolean = false,
    ): LyricDocument {
        if (baseDocument.hasWordTimings || !enabled) return baseDocument
        val hit = fetchWordTimedLyrics(trackId, cachedOnly) ?: return baseDocument
        if (!hit.hasWordTimings) return baseDocument
        if (!hit.hasTranslation) {
            val translationLines = if (neteaseTranslation.isNotBlank()) {
                LyricsDocumentParser.parse(neteaseTranslation).lines
            } else {
                baseDocument.lines.mapIndexedNotNull { index, line ->
                    val trimmed = line.translation.trim()
                    if (trimmed.isEmpty()) null else LyricLine(id = index, timeSeconds = line.timeSeconds, text = trimmed)
                }
            }
            if (translationLines.isNotEmpty()) {
                return hit.copy(
                    lines = LyricsDocumentParser.attachTranslations(
                        lines = hit.lines,
                        translationLines = translationLines,
                        toleranceMs = FALLBACK_TRANSLATION_TOLERANCE_MS,
                    ),
                )
            }
        }
        return hit
    }

    private fun lyricText(response: JsonObject, key: String): String =
        (response[key] as? JsonObject)
            ?.get("lyric")
            ?.let { it as? JsonPrimitive }
            ?.takeIf { it.isString }
            ?.content
            .orEmpty()

    companion object {
        private const val FALLBACK_TRANSLATION_TOLERANCE_MS = 600
    }
}
