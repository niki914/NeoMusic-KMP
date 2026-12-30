package com.niki914.neomusic.domain.gateway

import com.niki914.neomusic.domain.model.SavedSession

interface CredentialStore {
    @Throws(Exception::class)
    suspend fun read(): SavedSession?
    @Throws(Exception::class)
    suspend fun save(session: SavedSession)
    @Throws(Exception::class)
    suspend fun delete()
}
