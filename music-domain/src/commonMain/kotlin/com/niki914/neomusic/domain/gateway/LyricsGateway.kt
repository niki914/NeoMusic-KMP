package com.niki914.neomusic.domain.gateway

import com.niki914.neomusic.domain.model.AuthCredential
import com.niki914.neomusic.domain.model.LyricDocument
import com.niki914.neomusic.domain.model.RawLyrics

interface LyricsProvider {
    val id: String
    @Throws(Exception::class)
    suspend fun fetchWordTimedLyrics(trackId: Long, cachedOnly: Boolean = false): LyricDocument?
}

interface LyricsGateway {
    @Throws(Exception::class)
    suspend fun fetchRawLyrics(trackId: Long, credential: AuthCredential?): RawLyrics
    @Throws(Exception::class)
    suspend fun fetchWordTimedLyrics(trackId: Long, cachedOnly: Boolean = false): LyricDocument?
}
