package com.niki914.neomusic.detail

import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.niki914.neomusic.data.model.CollectionInfo
import com.niki914.neomusic.data.model.CollectionKind
import com.niki914.neomusic.data.model.albumDisplayTitle
import com.niki914.neomusic.home.OpenCollectionFromCaller
import com.niki914.neomusic.home.Section
import com.niki914.neomusic.home.dataOrNull
import com.niki914.neomusic.palette.CoverPalette
import com.niki914.neomusic.ui.CollectionCard
import com.niki914.neomusic.ui.SectionTitle
import com.niki914.neomusic.ui.rememberAppleMusicFlingBehavior
import com.niki914.neomusic.ui.rememberCoverRequest
import com.nevoit.kinetic.layout.KineticLazyRow
import com.nevoit.kinetic.layout.overscroll.rememberOffsetOverscrollEffect
import com.nevoit.material.core.component.VGap
import com.nevoit.material.navigation.NavigationCaller
import com.nevoit.material.theme.tokens.Springs

@Composable
internal fun RecommendationTitle(
    title: String,
    content: Color,
    contentVariant: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    SectionTitle(
        text = title,
        horizontalPadding = 16.dp,
        modifier = modifier,
        color = content,
        chevronColor = contentVariant,
        fontWeight = null,
        onClick = onClick,
    )
}

@Composable
internal fun LazyItemScope.AlbumWorksSection(
    title: String,
    albums: Section<List<CollectionInfo>>,
    content: Color,
    contentVariant: Color,
    onOpenAlbum: (CollectionInfo) -> Unit,
    onRetry: () -> Unit,
    onOpenAll: (() -> Unit)? = null,
    onOpenAlbumFromCaller: ((CollectionInfo, NavigationCaller) -> Unit)? = null,
    showSubtitle: Boolean = true,
    palette: CoverPalette? = null,
) {
    val works = albums.dataOrNull.orEmpty()
    if (works.isEmpty() && albums !is Section.Failed || albums is Section.Failed) return

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateItem(tween(200), Springs.crisp(), tween(200))
    ) {
        VGap(36.dp)
        RecommendationTitle(title, content, contentVariant, onClick = onOpenAll)
        VGap()
        CollectionWorksRow(
            title, works, content, contentVariant, onOpenAlbum, onOpenAlbumFromCaller, showSubtitle, palette,
        )
    }
}

@Composable
internal fun CollectionWorksRow(
    title: String,
    items: List<CollectionInfo>,
    content: Color,
    contentVariant: Color,
    onOpen: (CollectionInfo) -> Unit,
    onOpenFromCaller: ((CollectionInfo, NavigationCaller) -> Unit)? = null,
    showSubtitle: Boolean = true,
    palette: CoverPalette? = null,
) {
    val rowState = rememberLazyListState()
    val itemWidth = 152.dp
    val itemSpacing = 12.dp
    val flingBehavior = rememberAppleMusicFlingBehavior(
        state = rowState,
        itemCount = items.size,
        itemWidth = itemWidth,
        itemSpacing = itemSpacing,
    )
    KineticLazyRow(
        state = rowState,
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(itemSpacing),
        flingBehavior = flingBehavior,
        overscrollEffect = rememberOffsetOverscrollEffect(rowState),
        scrollIndicator = null,
        modifier = Modifier
            .fillMaxWidth()
            .then(flingBehavior.dragStartModifier),
    ) {
        items(items, key = { "${it.kind}:${it.id}" }) { item ->
            LaunchedEffect(item.cover) {
                palette?.prefetch(item.cover)
            }
            CollectionCard(
                title = item.worksDisplayTitle,
                explicit = item.explicit,
                subtitle = item.author.takeIf { showSubtitle },
                model = rememberCoverRequest(item.cover),
                contentColor = content,
                subtitleColor = contentVariant,
                onClick = { onOpen(item) },
                modifier = Modifier.width(itemWidth),
                callerKey = Triple("album-works:$title", item.kind, item.id),
                onClickFromCaller = onOpenFromCaller?.let { open ->
                    { caller -> open(item, caller) }
                },
            )
        }
    }
}

internal fun OpenCollectionFromCaller.openWork(item: CollectionInfo, caller: NavigationCaller) =
    invoke(item.kind, item.id, item.worksDisplayTitle, item.cover, item.author, caller, item.explicit)

private val CollectionInfo.worksDisplayTitle: String
    get() = if (kind == CollectionKind.ALBUM) albumDisplayTitle(title, albumType) else title
