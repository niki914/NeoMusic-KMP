package com.niki914.neomusic.apple

import com.niki914.neomusic.domain.model.LyricDocument

data class AppleHttpCookie(
    val name: String,
    val value: String,
    val domain: String,
    val path: String = "/",
    val isSecure: Boolean = false,
    val expiresEpochMillis: Long? = null,
)

data class AppleUnwrappedAudio(
    val outputPath: String,
    val fileExtension: String,
    val byteCount: Long,
)

data class AppleTtmlParseResult(
    val document: LyricDocument,
    val isValidTtml: Boolean,
)

data class AppleDomainErrorInfo(
    val kind: String,
    val message: String? = null,
    val httpStatus: Int? = null,
    val apiCode: Int? = null,
    val platformStatus: Int? = null,
    val succeededCount: Int? = null,
    val failedCount: Int? = null,
    val isTransient: Boolean = false,
)

data class AppleMemoryPeriod(
    val kind: String,
    val year: Int? = null,
    val month: Int? = null,
)

data class AppleMemoryPlaylistDescriptor(
    val period: AppleMemoryPeriod,
    val title: String,
    val eyebrow: String,
    val artistsText: String,
    val byline: String,
    val updateCaption: String?,
    val year: Int?,
    val month: Int?,
    val isAnnual: Boolean,
    val primaryBadge: String?,
    val monthAbbreviation: String?,
    val secondaryBadge: String?,
)
