package com.niki914.neomusic.data.model

import kotlinx.serialization.Serializable

@Serializable
enum class CollectionKind { PLAYLIST, ALBUM, ARTIST, DAILY, CHART, RADIO }
