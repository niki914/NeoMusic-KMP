package com.niki914.neomusic.apple

import com.niki914.neomusic.domain.lyrics.LyricsDocumentParser
import com.niki914.neomusic.domain.lyrics.LyricsTtmlParser
import com.niki914.neomusic.domain.model.AugmentedLyrics
import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.DomainError
import com.niki914.neomusic.domain.model.DomainErrorPolicy
import com.niki914.neomusic.domain.model.HomeCategory
import com.niki914.neomusic.domain.model.LyricDocument
import com.niki914.neomusic.domain.model.LyricLine
import com.niki914.neomusic.domain.model.MemoryPlaylistMeta
import com.niki914.neomusic.domain.model.PlaylistWriteFailure
import com.niki914.neomusic.domain.model.Track
import com.niki914.neomusic.feature.download.DownloadTransportEvent
import com.niki914.neomusic.feature.home.HomeSelectors
import com.niki914.neomusic.protocol.gateway.NeteaseAvatarClient
import com.niki914.neomusic.protocol.ncm.NcmDecryptor
import com.niki914.neomusic.protocol.parser.NeteaseBrandText
import com.niki914.neomusic.protocol.parser.NeteaseMemoryPlaylist
import com.niki914.neomusic.protocol.parser.NeteasePlaylistTitle
import com.niki914.neomusic.protocol.parser.NeteaseSongPayloadParser
import com.niki914.neomusic.protocol.transport.NeteaseHttpClient
import com.niki914.neomusic.protocol.transport.RawHttpCookie
import com.niki914.neomusic.protocol.transport.createNeteaseHttpEngine
import com.niki914.neomusic.protocol.transport.extractAuthCredential as protocolExtractAuthCredential
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSFileManager
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSUUID
import platform.posix.errno
import platform.posix.fclose
import platform.posix.ferror
import platform.posix.fflush
import platform.posix.fileno
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fsync
import platform.posix.fwrite
import platform.posix.rename
import platform.posix.unlink

@OptIn(ExperimentalForeignApi::class)
object AppleBridgeHelpers {

    init {
        installKotlinNumberCopyFix()
    }

    fun extractAuthCredential(cookies: List<AppleHttpCookie>): AuthCredential? {
        val mapped = cookies.map { cookie ->
            RawHttpCookie(
                name = cookie.name,
                value = cookie.value,
                domain = cookie.domain,
                path = cookie.path,
                expiresAtMs = cookie.expiresEpochMillis,
            )
        }
        return try {
            protocolExtractAuthCredential(mapped)
        } catch (_: DomainError.AuthenticationRequired) {
            null
        }
    }

    @Throws(Exception::class)
    suspend fun fetchAvatar(
        url: String,
        sessionConfiguration: NSURLSessionConfiguration? = null,
    ): ByteArray {
        val engine = createNeteaseHttpEngine(sessionConfiguration)
        val httpClient = NeteaseHttpClient(engine = engine)
        return try {
            NeteaseAvatarClient(httpClient).fetchAvatar(url)
        } finally {
            httpClient.close()
            engine.close()
        }
    }

    fun isSupportedImageResponse(
        statusCode: Int,
        contentType: String?,
        bytes: ByteArray,
    ): Boolean {
        if (statusCode !in 200..299) return false
        return NeteaseAvatarClient.isSupportedImageResponse(bytes, contentType)
    }

    @Throws(Exception::class)
    fun unwrapNcmFile(
        sourcePath: String,
        destinationPath: String,
        declaredType: String? = null,
    ): AppleUnwrappedAudio {
        val parent = destinationPath.substringBeforeLast('/', "")
        if (parent.isNotEmpty()) {
            NSFileManager.defaultManager.createDirectoryAtPath(
                path = parent,
                withIntermediateDirectories = true,
                attributes = null,
                error = null,
            )
        }
        val tempPath = "$destinationPath.tmp-${NSUUID().UUIDString}"
        val input = fopen(sourcePath, "rb")
            ?: throw IllegalStateException("Unable to open source file path=$sourcePath errno=$errno")
        val output = fopen(tempPath, "wb")
            ?: run {
                fclose(input)
                throw IllegalStateException("Unable to open output temp file path=$tempPath errno=$errno")
            }
        var outputClosed = false
        var succeeded = false
        try {
            val unwrapped = runBlocking {
                NcmDecryptor.unwrapStream(
                    readChunk = { buffer ->
                        buffer.usePinned { pinned ->
                            val read = fread(pinned.addressOf(0), 1uL, buffer.size.toULong(), input).toInt()
                            if (read == 0 && ferror(input) != 0) {
                                throw IllegalStateException("Failed reading source file path=$sourcePath errno=$errno")
                            }
                            read
                        }
                    },
                    writeChunk = { buffer, length ->
                        if (length > 0) {
                            buffer.usePinned { pinned ->
                                val expected = length.toULong()
                                if (fwrite(pinned.addressOf(0), 1uL, expected, output) != expected) {
                                    throw IllegalStateException("Failed writing output file path=$tempPath errno=$errno")
                                }
                            }
                        }
                    },
                    declaredType = declaredType.orEmpty(),
                )
            }
            if (fflush(output) != 0 || fsync(fileno(output)) != 0) {
                throw IllegalStateException("Failed flushing output file path=$tempPath errno=$errno")
            }
            outputClosed = true
            if (fclose(output) != 0) {
                throw IllegalStateException("Failed closing output file path=$tempPath errno=$errno")
            }
            if (rename(tempPath, destinationPath) != 0) {
                throw IllegalStateException("Failed renaming output file path=$destinationPath errno=$errno")
            }
            succeeded = true
            return AppleUnwrappedAudio(
                outputPath = destinationPath,
                fileExtension = unwrapped.format,
                byteCount = unwrapped.byteCount,
            )
        } finally {
            fclose(input)
            if (!outputClosed) fclose(output)
            if (!succeeded) unlink(tempPath)
        }
    }

    fun sniffAudioFormat(headerBytes: ByteArray): String? =
        NcmDecryptor.sniffAudioFormat(headerBytes)

    fun emptyDownloadEvents(): Flow<DownloadTransportEvent> = emptyFlow()

    fun parseLyrics(text: String, source: String = ""): LyricDocument =
        LyricsDocumentParser.parse(text, source)

    fun storedLyricsText(original: String, translation: String): String =
        LyricsDocumentParser.storedText(original, translation)

    fun decodeStoredLyrics(text: String, source: String = ""): LyricDocument =
        LyricsDocumentParser.decodeStored(text, source)

    fun mergeLyrics(original: String, translation: String, source: String = ""): LyricDocument =
        LyricsDocumentParser.merge(original, translation, source)

    fun attachLyricsTranslations(
        baseLines: List<LyricLine>,
        translatedLines: List<LyricLine>,
        toleranceMs: Int = 50,
        fallbackToleranceMs: Int? = null,
    ): List<LyricLine> = LyricsDocumentParser.attachTranslations(
        lines = baseLines,
        translationLines = translatedLines,
        toleranceMs = toleranceMs,
        fallbackToleranceMs = fallbackToleranceMs,
    )

    fun augmentLyrics(original: String, yrc: String): String =
        LyricsDocumentParser.augment(original, yrc)

    fun augmentLyricsWithClock(original: String, yrc: String): AugmentedLyrics =
        LyricsDocumentParser.augmentWithClock(original, yrc)

    fun parseTtmlLyrics(
        text: String,
        source: String = LyricsTtmlParser.DEFAULT_SOURCE,
    ): LyricDocument = LyricsTtmlParser.parse(text, source)

    fun parseTtmlLyricsResult(
        text: String,
        source: String = LyricsTtmlParser.DEFAULT_SOURCE,
    ): AppleTtmlParseResult {
        val result = LyricsTtmlParser.parseResult(text, source)
        return AppleTtmlParseResult(result.document, result.isValidTtml)
    }

    fun formatBrandText(text: String): String = NeteaseBrandText.display(text)

    fun stripListeningDotPrefix(raw: String): String =
        NeteasePlaylistTitle.stripListeningDotPrefix(raw)

    fun formatPlaylistTitle(
        name: String,
        nickname: String?,
        isFavorite: Boolean = false,
        category: HomeCategory? = null,
    ): String {
        if (isFavorite) return NeteaseBrandText.display(name)
        return NeteasePlaylistTitle.display(name, nickname.orEmpty(), category)
    }

    fun parseMemoryPlaylistDescriptor(
        rawTitle: String,
        creator: String,
        blockCode: String? = null,
        meta: MemoryPlaylistMeta? = null,
        description: String? = null,
        updateFrequency: String? = null,
        artistsFallback: List<String> = emptyList(),
    ): AppleMemoryPlaylistDescriptor? {
        val descriptor = NeteaseMemoryPlaylist.parseDescriptor(
            rawTitle = rawTitle,
            creator = creator,
            blockCode = blockCode,
            meta = meta,
            description = description,
            updateFrequency = updateFrequency,
            artistsFallback = artistsFallback,
        ) ?: return null
        val period = when (val raw = descriptor.period) {
            is NeteaseMemoryPlaylist.Period.Monthly -> AppleMemoryPeriod("monthly", raw.year, raw.month)
            is NeteaseMemoryPlaylist.Period.Annual -> AppleMemoryPeriod("annual", raw.year, null)
            NeteaseMemoryPlaylist.Period.Footprint -> AppleMemoryPeriod("footprint", null, null)
        }
        return AppleMemoryPlaylistDescriptor(
            period = period,
            title = descriptor.title,
            eyebrow = descriptor.eyebrow,
            artistsText = descriptor.artistsText,
            byline = descriptor.byline,
            updateCaption = descriptor.updateCaption,
            year = descriptor.year,
            month = descriptor.month,
            isAnnual = descriptor.isAnnual,
            primaryBadge = descriptor.primaryBadge,
            monthAbbreviation = descriptor.monthAbbreviation,
            secondaryBadge = descriptor.secondaryBadge,
        )
    }

    fun isValidCatalogSongId(id: Long): Boolean = id > 0L

    fun isMissingSongPlaceholder(text: String?): Boolean =
        text == null || NeteaseSongPayloadParser.realText(text) == null

    fun realSongText(text: String?): String? =
        NeteaseSongPayloadParser.realText(text)

    fun uniqueArtistNames(songs: List<Track>, limit: Int = 40): List<String> =
        HomeSelectors.uniqueArtistNames(songs, maxNames = limit)

    fun classifyDomainError(error: Throwable): AppleDomainErrorInfo = when (error) {
        is CancellationException -> AppleDomainErrorInfo(kind = "cancelled", message = error.message)
        is PlaylistWriteFailure.Message -> AppleDomainErrorInfo(
            kind = "playlist_write_message",
            message = error.detail,
        )
        PlaylistWriteFailure.CreationUnconfirmed -> AppleDomainErrorInfo(
            kind = "playlist_creation_unconfirmed",
            message = error.message,
        )
        DomainError.AuthenticationRequired -> AppleDomainErrorInfo(
            kind = "authentication_required",
            message = error.message,
        )
        is DomainError.RequestEncoding -> AppleDomainErrorInfo(
            kind = "request_encoding",
            message = error.message,
        )
        is DomainError.InvalidResponse -> AppleDomainErrorInfo(
            kind = "invalid_response",
            message = error.message,
        )
        is DomainError.EmptyResponse -> AppleDomainErrorInfo(
            kind = "empty_response",
            message = error.message,
            httpStatus = error.statusCode,
            isTransient = true,
        )
        is DomainError.Network -> AppleDomainErrorInfo(
            kind = "network",
            message = error.message,
            apiCode = error.code,
            isTransient = error.isTransient,
        )
        is DomainError.Http -> AppleDomainErrorInfo(
            kind = "http",
            message = error.message,
            httpStatus = error.statusCode,
            isTransient = error.statusCode >= 500 || error.statusCode == 408,
        )
        is DomainError.Server -> AppleDomainErrorInfo(
            kind = "server",
            message = error.message,
            apiCode = error.code,
            isTransient = error.code >= 500 || error.code == 408,
        )
        is DomainError.Unavailable -> AppleDomainErrorInfo(
            kind = "unavailable",
            message = error.message,
        )
        is DomainError.CredentialStoreFailure -> AppleDomainErrorInfo(
            kind = "credential_store_failure",
            message = error.message,
            platformStatus = error.platformStatus,
        )
        DomainError.InvalidSavedSession -> AppleDomainErrorInfo(
            kind = "invalid_saved_session",
            message = error.message,
        )
        is DomainError.DownloadFailure -> AppleDomainErrorInfo(
            kind = "download_${error.reason.name.lowercase()}",
            message = error.message,
        )
        is DomainError.PartialTrackWrite -> {
            val targetSet = error.targetTrackIds.toSet()
            val succeeded = error.intermediateTrackIds.count { it in targetSet }
            val failed = (error.targetTrackIds.size - succeeded).coerceAtLeast(0)
            AppleDomainErrorInfo(
                kind = "partial_track_write",
                message = error.message,
                succeededCount = succeeded,
                failedCount = failed,
                isTransient = error.cause?.let(DomainErrorPolicy::shouldReconcileWrite) ?: false,
            )
        }
        else -> AppleDomainErrorInfo(kind = "unknown", message = error.message)
    }
}
