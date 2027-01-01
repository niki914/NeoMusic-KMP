package com.niki914.neomusic.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kyant.shapes.RoundedRectangle
import com.niki914.neomusic.data.model.CollectionInfo
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.data.model.albumDisplayTitle
import com.niki914.neomusic.home.Section
import com.niki914.neomusic.palette.CoverPalette
import com.niki914.neomusic.ui.ExplicitText
import com.niki914.neomusic.ui.rememberCoverRequest
import com.nevoit.material.core.component.Text
import com.nevoit.material.core.component.VGap
import com.nevoit.material.theme.MaterialTheme

internal fun CollectionInfo.isSingleOrEp(): Boolean =
    albumType.equals("Single", ignoreCase = true) || albumType.equals("EP", ignoreCase = true)

internal fun <T> Section<List<T>>.mapData(transform: (List<T>) -> List<T>): Section<List<T>> =
    when (this) {
        is Section.Ready -> Section.Ready(transform(data))
        else -> this
    }

internal fun rankingSubtitle(song: Song, album: CollectionInfo?): String? {
    val title = song.album
    if (title.isEmpty()) return null
    val year = yearOf(album?.updateTimeMs ?: 0)
    val name = albumDisplayTitle(title, album?.albumType)
    return if (year > 0) "$name · ${year}年" else name
}

@Composable
internal fun LatestReleaseCard(
    album: CollectionInfo,
    content: Color,
    contentVariant: Color,
    background: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    palette: CoverPalette? = null,
) {
    LaunchedEffect(palette, album.cover) { palette?.prefetch(album.cover) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .heightIn(min = 104.dp)
            .clip(RoundedRectangle(20.dp))
            .background(background)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = rememberCoverRequest(album.cover),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .padding(12.dp)
                .size(80.dp)
                .clip(RoundedRectangle(8.dp)),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(top = 16.dp, end = 12.dp, bottom = 16.dp)
        ) {
            formatDate(album.updateTimeMs)?.let { date ->
                Text(
                    text = date,
                    style = MaterialTheme.type.footnote,
                    color = contentVariant,
                    maxLines = 1,
                )
            }
            ExplicitText(
                text = albumDisplayTitle(album.title, album.albumType),
                explicit = album.explicit,
                explicitColor = contentVariant,
                style = MaterialTheme.type.body,
                color = content,
                maxLines = 1,
            )
            if (album.trackCount > 0) {
                VGap(2.dp)
                Text(
                    text = "${album.trackCount} 首歌曲",
                    style = MaterialTheme.type.footnote,
                    color = contentVariant,
                    maxLines = 1,
                )
            }
        }
    }
}
