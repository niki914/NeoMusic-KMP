package com.niki914.neomusic.playback

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.unit.dp
import com.nevoit.material.core.component.PopupMenu
import com.nevoit.material.core.component.PopupMenuAnchor
import com.nevoit.material.core.component.PopupMenuEntry

@Composable
internal fun PlayerArtistMenu(
    artists: List<Pair<Long, String>>,
    onOpenArtist: (Long, String) -> Unit,
    containerColor: ColorProducer,
    contentColor: ColorProducer,
    contentVariantColor: ColorProducer,
    content: @Composable (openMenu: () -> Unit) -> Unit,
) {
    PopupMenu(
        items = artists.map { (id, name) ->
            PopupMenuEntry.Item(
                text = name,
                leadingContent = { ArtistMenuAvatarPlaceholder(contentVariantColor) },
            ) { onOpenArtist(id, name) }
        },
        anchor = PopupMenuAnchor.TopStart,
        containerColor = containerColor,
        contentColor = contentColor,
        contentVariantColor = contentVariantColor,
    ) { openMenu ->
        content { openMenu() }
    }
}

@Composable
internal fun ArtistMenuAvatarPlaceholder(
    placeholderColor: ColorProducer,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(40.dp)
            .clip(CircleShape)
            .drawBehind {
                drawRect(placeholderColor().let { it.copy(alpha = it.alpha * 0.1f) })
            },
    )
}
