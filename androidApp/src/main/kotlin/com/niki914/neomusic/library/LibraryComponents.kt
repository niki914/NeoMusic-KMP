package com.niki914.neomusic.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.niki914.neomusic.data.model.CollectionInfo
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.albumDisplayTitle
import com.niki914.neomusic.home.OpenCollection
import com.niki914.neomusic.home.OpenCollectionFromCaller
import com.niki914.neomusic.palette.CoverPalette
import com.niki914.neomusic.ui.CollectionCard
import com.niki914.neomusic.ui.rememberCoverRequest
import com.nevoit.material.core.component.VGap
import com.nevoit.material.core.interaction.DimIndication

internal val AlbumGridMinSize = 140.dp

@Composable
internal fun LibraryAlbumGridCard(
    album: CollectionInfo,
    palette: CoverPalette,
    onOpenCollection: OpenCollection,
    modifier: Modifier = Modifier,
    onOpenCard: OpenCollectionFromCaller? = null,
) {
    val title = albumDisplayTitle(album.title, album.albumType)
    LaunchedEffect(album.cover) {
        palette.prefetch(album.cover)
    }
    Column(modifier.padding(horizontal = 6.dp)) {
        CollectionCard(
            title = title,
            explicit = album.explicit,
            subtitle = album.author.takeIf(String::isNotBlank),
            model = rememberCoverRequest(album.cover),
            onClick = {
                onOpenCollection(
                    CollectionKind.ALBUM,
                    album.id,
                    title,
                    album.cover,
                    album.author,
                    album.explicit,
                )
            },
            modifier = Modifier.fillMaxWidth(),
            indication = DimIndication(),
            callerKey = "library-album" to album.id,
            onClickFromCaller = onOpenCard?.let { open ->
                { caller ->
                    open(
                        CollectionKind.ALBUM,
                        album.id,
                        title,
                        album.cover,
                        album.author,
                        caller,
                        album.explicit,
                    )
                }
            },
        )
        VGap(16.dp)
    }
}
