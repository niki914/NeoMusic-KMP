package com.niki914.neomusic.domain.gateway

import com.niki914.neomusic.domain.model.SavedSession

interface CredentialStore {
    suspend fun read(): SavedSession?
    suspend fun save(session: SavedSession)
    suspend fun delete()
}
