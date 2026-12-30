package com.niki914.neomusic.feature.persistence

expect fun createInMemoryTestDatabase(): NeoMusicFeatureDatabase

expect suspend fun withFileBackedDatabase(
    block: suspend (dbPath: String, openDatabase: () -> NeoMusicFeatureDatabase) -> Unit,
)

expect fun withTempDirectory(block: (tempDir: String) -> Unit)

expect fun createSymlink(targetPath: String, linkPath: String)
