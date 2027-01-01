// githooks:ignore-file file-token-limit
package com.niki914.neomusic.playback

import android.widget.Toast
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.niki914.neomusic.R
import com.niki914.neomusic.ui.ExplicitText
import com.niki914.neomusic.data.model.PlayMode
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.data.model.canMoveEntry
import com.niki914.neomusic.data.model.entriesFromCurrent
import com.nevoit.kinetic.layout.KineticLazyColumn
import com.nevoit.kinetic.layout.overscroll.OverscrollVisualOffset
import com.nevoit.kinetic.layout.overscroll.rememberOffsetOverscrollEffect
import com.nevoit.material.core.component.HGap
import com.nevoit.material.core.component.Icon
import com.nevoit.material.core.component.VGap
import com.nevoit.material.core.interaction.AlphaIndication
import com.nevoit.material.core.modifier.drawBackground
import com.nevoit.material.theme.MaterialTheme
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

private val RowMinHeight = 56.dp

private const val UnplayableAlpha = 0.5f

private val CoverSize = 48.dp

private val CoverCorner = 4.dp

private val CoverGap = 12.dp

private val CoverAdvance = CoverSize + CoverGap

private val TopEdgeFade = 12.dp

private val BottomEdgeFade = 56.dp

private val ButtonHeight = 48.dp

private val ButtonGap = 8.dp

private val ButtonIconSize = 24.dp

private const val HistoryHeaderKey = "queue_history_header"
private const val ContinueHeaderKey = "queue_continue_header"
private const val ContinueFooterKey = "queue_continue_footer"

internal data class QueueSection(
    val headerKey: String,
    val nextHeaderKey: String?,
    val firstRowIndex: Int,
    val lastRowIndex: Int,
)

internal data class QueueFadeViewport(
    val top: Float,
    val bottom: Float,
    val overhangAbove: Float,
    val overhangBelow: Float,
) {
    val height: Float get() = bottom - top
}

@Composable
internal fun QueuePanel(
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    modifier: Modifier = Modifier,
    panelAlpha: () -> Float = { 1f },
    panelScale: () -> Float = { 1f },
    onContentReady: () -> Unit = {},
) {
    val queue by connection.queue.collectAsState()
    val history by connection.history.collectAsState()
    val infiniteState by connection.infiniteState.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(connection, context) {
        connection.infiniteMessages.collect {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
        }
    }
    val entries = queue.entries
    val continuation = remember(entries, queue.currentIndex) { queue.entriesFromCurrent }
    val showLoopNotice =
        continuation.isNotEmpty() && queue.mode == PlayMode.REPEAT_ALL && !queue.shuffle
    val showNotice = showLoopNotice || queue.infinite
    val historySection = remember(history.size) {
        QueueSection(HistoryHeaderKey, ContinueHeaderKey, 1, history.size)
    }
    val continueHeaderIndex = if (history.isEmpty()) 0 else history.size + 1
    val continueSection = remember(continueHeaderIndex, continuation.size, showNotice) {
        QueueSection(
            ContinueHeaderKey, null, continueHeaderIndex + 1,
            continueHeaderIndex + continuation.size + if (showNotice) 1 else 0,
        )
    }
    val mode = queue.mode
    val shuffle = queue.shuffle

    val radio = queue.radio

    val onToggleShuffle = remember(connection, shuffle) { { connection.setShuffle(!shuffle) } }
    val onCycleLoop = remember(connection, mode) { { connection.setLoopMode(mode.nextLoop()) } }
    val onInfinite = remember(connection, queue.infinite) {
        { connection.setInfinite(!queue.infinite) }
    }

    val listState = rememberLazyListState(initialFirstVisibleItemIndex = continueHeaderIndex)
    val haptic = LocalHapticFeedback.current
    val canMoveItem: (LazyListItemInfo, LazyListItemInfo) -> Boolean = remember(connection) {
        { from, to ->
            val fromUid = from.key as? Long
            val toUid = to.key as? Long
            fromUid != null && toUid != null && connection.queue.value.canMoveEntry(fromUid, toUid)
        }
    }
    val reorderableState = rememberReorderableLazyListState(
        lazyListState = listState,
        canMoveItem = canMoveItem,
    ) { from, to ->
        val fromUid = from.key as? Long ?: return@rememberReorderableLazyListState
        val toUid = to.key as? Long ?: return@rememberReorderableLazyListState
        if (connection.moveQueueEntry(fromUid, toUid)) {
            haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
        }
    }
    val onDragStarted = remember(haptic) {
        { _: Offset ->
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }
    val currentUid = entries.getOrNull(queue.currentIndex)?.uid
    var previousCurrentUid by remember { mutableStateOf(currentUid) }
    LaunchedEffect(currentUid) {
        val firstKey = listState.layoutInfo.visibleItemsInfo
            .firstOrNull { it.index == listState.firstVisibleItemIndex }?.key

        if (!reorderableState.isAnyItemDragging &&
            (firstKey == ContinueHeaderKey || firstKey == previousCurrentUid)
        ) {
            listState.requestScrollToItem(continueHeaderIndex)
        }
        previousCurrentUid = currentUid
    }
    val overscrollEffect = rememberOffsetOverscrollEffect(listState)
    val latestReady = rememberUpdatedState(onContentReady)
    val readyReported = remember { booleanArrayOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                // WHY: alpha belongs to each blend layer; an outer buffer would isolate Plus from the backdrop
                val scale = panelScale().coerceAtLeast(0f)
                scaleX = scale
                scaleY = scale
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(ButtonHeight)
                .graphicsLayer {
                    blendMode = BlendMode.Plus
                    alpha = panelAlpha().coerceIn(0f, 1f)
                },
            horizontalArrangement = Arrangement.spacedBy(ButtonGap),
        ) {
            PanelButton(
                iconRes = R.drawable.shuffle,
                label = "随机播放",
                active = shuffle,
                enabled = !radio,
                onClick = onToggleShuffle,
                modifier = Modifier.weight(1f),
            )
            PanelButton(
                iconRes = mode.buttonIconRes(),
                label = mode.buttonLabel(),
                active = mode != PlayMode.SEQUENTIAL,
                enabled = !radio,
                onClick = onCycleLoop,
                modifier = Modifier.weight(1f),
            )
            PanelButton(
                iconRes = R.drawable.infinity,
                label = "无限播放",
                active = queue.infinite,
                enabled = !radio,
                onClick = onInfinite,
                modifier = Modifier.weight(1f),
            )
        }
        VGap()
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            KineticLazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { coordinates ->
                        // WHY: LazyColumn composes its visible rows during measurement, so readiness is reported from onGloballyPositioned
                        if (!readyReported[0] && coordinates.size.width > 0 && coordinates.size.height > 0) {
                            readyReported[0] = true
                            latestReady.value()
                        }
                    },
                overscrollEffect = overscrollEffect,
                scrollIndicator = null,
            ) {
                if (history.isNotEmpty()) {
                    stickyHeader(key = HistoryHeaderKey) {
                        QueueHeader(
                            "播放历史",
                            HistoryHeaderKey,
                            listState,
                            overscrollEffect,
                            panelAlpha
                        )
                    }
                    items(
                        history,
                        key = { "queue_history_${it.id}" },
                        contentType = { "song" }) { record ->
                        val rowKey = "queue_history_${record.id}"
                        val onClick = remember(connection, record.entry) {
                            { connection.playHistoryEntry(record.entry) }
                        }
                        QueueRow(
                            song = record.entry.song,
                            rowKey = rowKey,
                            listState = listState,
                            section = historySection,
                            overscrollEffect = overscrollEffect,
                            panelAlpha = panelAlpha,
                            onClick = onClick,
                            connection = connection,
                            analysisStore = analysisStore,
                            isInserted = record.entry.inserted,
                        )
                    }
                }
                stickyHeader(key = ContinueHeaderKey) {
                    QueueHeader(
                        "继续播放", ContinueHeaderKey, listState, overscrollEffect, panelAlpha,
                        subtitle = queue.source?.title?.takeIf { it.isNotBlank() }
                            ?.let { "来自 $it" },
                    )
                }
                items(continuation, key = { it.uid }, contentType = { "song" }) { entry ->
                    val movable = entry.uid != currentUid
                    val onClick = remember(connection, entry.uid) {
                        { connection.playQueueEntry(entry.uid) }
                    }
                    ReorderableItem(
                        reorderableState,
                        key = entry.uid,
                        enabled = movable,
                        animateItemModifier = if (reorderableState.isAnyItemDragging) {
                            Modifier.animateItem()
                        } else {
                            Modifier
                        },
                    ) { isDragging ->
                        QueueRow(
                            song = entry.song,
                            rowKey = entry.uid,
                            listState = listState,
                            section = continueSection,
                            overscrollEffect = overscrollEffect,
                            panelAlpha = panelAlpha,
                            onClick = onClick,
                            connection = connection,
                            analysisStore = analysisStore,
                            isCurrent = !movable,
                            isInserted = entry.inserted,
                            edgeFadeEnabled = !isDragging,
                            modifier = Modifier.longPressDraggableHandle(
                                enabled = movable,
                                onDragStarted = onDragStarted,
                            ),
                        )
                    }
                }
                if (showNotice) {
                    item(key = ContinueFooterKey, contentType = "queue-notice") {
                        QueueNotice(
                            text = if (queue.infinite) {
                                if (infiniteState.loading) "正在获取推荐歌曲"
                                else "将自动继续播放推荐歌曲"
                            } else "正在循环 ${entries.size} 首歌",
                            iconRes = if (queue.infinite) R.drawable.infinity else R.drawable.repeat,
                            listState = listState,
                            section = continueSection,
                            overscrollEffect = overscrollEffect,
                            panelAlpha = panelAlpha,
                            rowKey = ContinueFooterKey,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueHeader(
    title: String,
    headerKey: String,
    listState: LazyListState,
    overscrollEffect: OverscrollEffect?,
    panelAlpha: () -> Float,
    subtitle: String? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .headerEdgeFade(listState, headerKey, overscrollEffect, panelAlpha)
            .semantics { heading() }
            .padding(vertical = 12.dp),
    ) {
        QueueText(
            title,
            MaterialTheme.type.title4.copy(fontWeight = FontWeight.Medium),
            Color.White
        )
        if (subtitle != null) {
            VGap(2.dp)
            QueueText(subtitle, MaterialTheme.type.subHeadline2, Color.White.copy(alpha = 0.4f))
        }
    }
}

@Composable
private fun QueueNotice(
    text: String,
    listState: LazyListState,
    section: QueueSection,
    overscrollEffect: OverscrollEffect?,
    panelAlpha: () -> Float,
    rowKey: Any,
    iconRes: Int = R.drawable.repeat,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight)
            .edgeFade(listState, rowKey, BlendMode.Plus, section, overscrollEffect, panelAlpha),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.4f),
            modifier = Modifier.size(20.dp),
        )
        HGap(8.dp)
        QueueText(text, MaterialTheme.type.subHeadline2, Color.White.copy(alpha = 0.4f))
    }
}

private val OverscrollEffect?.visualOffsetY: Float
    get() = (this as? OverscrollVisualOffset)?.visualOffset?.y ?: 0f

private fun Modifier.headerEdgeFade(
    listState: LazyListState,
    headerKey: String,
    overscrollEffect: OverscrollEffect?,
    panelAlpha: () -> Float,
): Modifier = this
    .graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
        blendMode = BlendMode.Plus
        alpha = panelAlpha().coerceIn(0f, 1f)
    }
    .drawWithContent {
        val layout = listState.layoutInfo
        val header = layout.visibleItemsInfo.firstOrNull { it.key == headerKey }
            ?: return@drawWithContent
        val visualOffset = overscrollEffect.visualOffsetY
        val top = layout.viewportStartOffset - visualOffset
        val bottom = layout.viewportEndOffset - visualOffset
        val viewportHeight = bottom - top
        val clipTop = (top - header.offset).coerceAtLeast(0f)
        val clipBottom = (bottom - header.offset).coerceAtMost(size.height)
        if (viewportHeight <= 0f || clipBottom <= clipTop) return@drawWithContent

        val scale = fadeScale(viewportHeight, TopEdgeFade.toPx(), BottomEdgeFade.toPx())

        val topFade = minOf(TopEdgeFade.toPx() * scale, (top - header.offset).coerceAtLeast(0f))
        val last = layout.visibleItemsInfo.maxByOrNull { it.index }
        val overhangBelow = when {
            last == null -> 0f
            last.index < layout.totalItemsCount - 1 -> Float.POSITIVE_INFINITY
            else -> (last.offset + last.size - bottom).coerceAtLeast(0f)
        }
        val bottomFade = minOf(BottomEdgeFade.toPx() * scale, overhangBelow)
        clipRect(top = clipTop, bottom = clipBottom) {
            this@drawWithContent.drawContent()
            val brush = rowFadeBrush(
                offset = header.offset - top,
                size = header.size.toFloat(),
                viewportHeight = viewportHeight,
                topFade = topFade,
                bottomFade = bottomFade,
            )
            if (brush != null) drawRect(brush = brush, blendMode = BlendMode.DstIn)
        }
    }

@Composable
private fun QueueRow(
    song: Song,
    rowKey: Any,
    listState: LazyListState,
    section: QueueSection,
    overscrollEffect: OverscrollEffect?,
    panelAlpha: () -> Float,
    onClick: () -> Unit,
    connection: PlaybackConnection,
    analysisStore: AudioAnalysisStore,
    isCurrent: Boolean = false,
    isInserted: Boolean = false,
    edgeFadeEnabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val indication = remember { AlphaIndication() }

    // WHY: merge the unplayable fade into panelAlpha instead of wrapping the row in alpha, which would isolate the Plus layer
    val rowAlpha: () -> Float = { panelAlpha() * if (song.playable) 1f else UnplayableAlpha }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight)
            .clickable(
                enabled = song.playable,
                interactionSource = interactionSource,
                indication = null,
                onClickLabel = "播放这首歌",
                role = Role.Button,
                onClick = onClick,
            ),
    ) {

        Box(
            modifier = Modifier
                .matchParentSize()
                .edgeFade(
                    listState,
                    rowKey,
                    BlendMode.SrcOver,
                    section,
                    overscrollEffect,
                    rowAlpha,
                    enabled = edgeFadeEnabled,
                )
                .indication(interactionSource, indication),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .size(CoverSize)
                    .clip(RoundedRectangle(CoverCorner)),
            ) {
                AsyncImage(
                    model = queueCoverRequest(song.cover),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
                PlayingCoverIndicator(isCurrent, connection, analysisStore, Modifier.matchParentSize())
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = RowMinHeight)
                .edgeFade(
                    listState, rowKey, BlendMode.Plus, section, overscrollEffect, rowAlpha,
                    enabled = edgeFadeEnabled,
                )
                .indication(interactionSource, indication),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HGap(CoverAdvance)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 12.dp)
            ) {
                QueueText(
                    text = song.name,
                    explicit = song.explicit,
                    explicitColor = Color.White.copy(alpha = 0.4f),
                    style = MaterialTheme.type.body,
                    color = Color.White,
                    maxLines = 1,
                )
                QueueText(
                    text = song.artistText,
                    style = MaterialTheme.type.subHeadline2,
                    color = Color.White.copy(.4f),
                )
            }
            if (isInserted) {
                HGap(8.dp)
                Icon(
                    painter = painterResource(R.drawable.resource_return),
                    contentDescription = "手动添加",
                    tint = Color.White.copy(alpha = 0.4f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

private fun Modifier.edgeFade(
    listState: LazyListState,
    rowKey: Any,
    blendMode: BlendMode,
    section: QueueSection,
    overscrollEffect: OverscrollEffect?,
    panelAlpha: () -> Float,
    enabled: Boolean = true,
): Modifier = this
    .graphicsLayer {
        this.blendMode = blendMode
        alpha = panelAlpha().coerceIn(0f, 1f)
        // WHY: Auto without an offscreen buffer would let the DstIn mask erase the backdrop, so the near-edge check must err conservative
        compositingStrategy =
            if (blendMode == BlendMode.SrcOver &&
                (!enabled || !listState.isNearEdge(
                    rowKey, section, overscrollEffect.visualOffsetY,
                    TopEdgeFade.toPx(), BottomEdgeFade.toPx(),
                ))
            ) {
                CompositingStrategy.Auto
            } else {
                CompositingStrategy.Offscreen
            }
    }
    .drawWithContent {

        if (!enabled) {
            drawContent()
            return@drawWithContent
        }
        val layoutInfo = listState.layoutInfo
        val info = layoutInfo.visibleItemsInfo.firstOrNull { it.key == rowKey }
            ?: return@drawWithContent
        val viewport = layoutInfo.fadeViewport(section, overscrollEffect.visualOffsetY)
        val viewportHeight = viewport.height
        val clipTop = (viewport.top - info.offset).coerceAtLeast(0f)
        val clipBottom = (viewport.bottom - info.offset).coerceAtMost(size.height)
        if (viewportHeight <= 0f || clipBottom <= clipTop) return@drawWithContent

        val scale = fadeScale(viewportHeight, TopEdgeFade.toPx(), BottomEdgeFade.toPx())

        val topFade = minOf(TopEdgeFade.toPx() * scale, viewport.overhangAbove)
        val bottomFade = minOf(BottomEdgeFade.toPx() * scale, viewport.overhangBelow)

        clipRect(top = clipTop, bottom = clipBottom) {
            this@drawWithContent.drawContent()
            val brush = rowFadeBrush(
                offset = info.offset - viewport.top,
                size = info.size.toFloat(),
                viewportHeight = viewportHeight,
                topFade = topFade,
                bottomFade = bottomFade,
            )
            if (brush != null) drawRect(brush = brush, blendMode = BlendMode.DstIn)
        }
    }

private fun rowFadeBrush(
    offset: Float,
    size: Float,
    viewportHeight: Float,
    topFade: Float,
    bottomFade: Float,
): Brush? {
    fun alphaAt(y: Float) = rowFadeAlphaAt(y, offset, topFade, bottomFade, viewportHeight)

    if (alphaAt(0f) >= 1f && alphaAt(size) >= 1f) return null

    val topEnd = topFade - offset
    val bottomStart = viewportHeight - bottomFade - offset
    val viewportBottom = viewportHeight - offset
    val stops = listOf(0f, -offset, topEnd, bottomStart, viewportBottom, size)
        .filter { it in 0f..size }
        .distinct()
        .sorted()
        .map { y -> y / size to Color.Black.copy(alpha = alphaAt(y)) }

    return Brush.verticalGradient(*stops.toTypedArray())
}

private fun rowFadeAlphaAt(
    y: Float,
    offset: Float,
    topFade: Float,
    bottomFade: Float,
    viewportHeight: Float,
): Float {
    val topEnd = topFade - offset
    val bottomStart = viewportHeight - bottomFade - offset
    val viewportBottom = viewportHeight - offset
    return when {
        y < -offset -> 0f
        topFade > 0f && y <= topEnd -> (y + offset) / topFade
        y <= bottomStart -> 1f
        bottomFade > 0f && y <= viewportBottom -> (viewportBottom - y) / bottomFade
        else -> 0f
    }
}

private fun fadeScale(viewportHeight: Float, topFade: Float, bottomFade: Float): Float =
    if (topFade + bottomFade <= viewportHeight) 1f else viewportHeight / (topFade + bottomFade)

internal fun LazyListLayoutInfo.fadeViewport(
    section: QueueSection,
    visualOffsetY: Float
): QueueFadeViewport {
    val start = viewportStartOffset - visualOffsetY
    val end = viewportEndOffset - visualOffsetY
    var top = start
    var bottom = end
    var first: LazyListItemInfo? = null
    var last: LazyListItemInfo? = null
    for (item in visibleItemsInfo) {
        if (item.key == section.headerKey) {
            top = (item.offset + item.size).toFloat().coerceIn(start, end)
        }
        if (item.key == section.nextHeaderKey) {
            bottom = item.offset.toFloat().coerceIn(start, end)
        }
        if (item.index in section.firstRowIndex..section.lastRowIndex) {
            if (first == null || item.index < first.index) first = item
            if (last == null || item.index > last.index) last = item
        }
    }
    bottom = bottom.coerceAtLeast(top)
    val above = when {
        first == null -> 0f
        first.index > section.firstRowIndex -> Float.POSITIVE_INFINITY
        else -> (top - first.offset).coerceAtLeast(0f)
    }
    val below = when {
        last == null -> 0f
        last.index < section.lastRowIndex -> Float.POSITIVE_INFINITY
        else -> (last.offset + last.size - bottom).coerceAtLeast(0f)
    }
    return QueueFadeViewport(top, bottom, above, below)
}

private fun LazyListState.isNearEdge(
    rowKey: Any,
    section: QueueSection,
    visualOffsetY: Float,
    topFade: Float,
    bottomFade: Float,
): Boolean {
    val layout = layoutInfo
    val info = layout.visibleItemsInfo.firstOrNull { it.key == rowKey } ?: return true
    val viewport = layout.fadeViewport(section, visualOffsetY)
    if (viewport.height <= 0f) return true
    val reach = maxOf(topFade, bottomFade)
    val offset = info.offset.toFloat()
    return offset < viewport.top + reach || offset + info.size > viewport.bottom - reach
}

@Composable
private fun PanelButton(
    iconRes: Int,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(Capsule())
            .drawBackground(color = {
                Color.White.copy(
                    alpha = when {
                        active -> 0.6f
                        enabled -> 0.2f

                        else -> 0.1f
                    }
                )
            })
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            tint = if (active && enabled) Color.Black else Color.White.copy(alpha = if (enabled) 1f else 0.35f),
            contentDescription = label,
            modifier = Modifier.size(ButtonIconSize),
        )
    }
}

@Composable
private fun QueueText(
    text: String,
    style: TextStyle,
    color: Color,
    maxLines: Int = 1,
    explicit: Boolean = false,
    explicitColor: Color = Color.Unspecified,
) {
    ExplicitText(
        text = text,
        explicit = explicit,
        explicitColor = explicitColor,
        style = style,
        color = color,
        maxLines = maxLines,
    )
}

@Composable
private fun queueCoverRequest(url: String): Any? {
    val context = LocalContext.current
    return remember(url) {
        url.takeIf { it.isNotEmpty() }?.let {
            ImageRequest.Builder(context)
                .data(it)
                .crossfade(true)
                .build()
        }
    }
}

private fun PlayMode.buttonIconRes(): Int = when (this) {
    PlayMode.SEQUENTIAL, PlayMode.REPEAT_ALL -> R.drawable.repeat
    PlayMode.REPEAT_ONE -> R.drawable.repeat_one
}

private fun PlayMode.buttonLabel(): String = when (this) {
    PlayMode.SEQUENTIAL -> "顺序播放"
    PlayMode.REPEAT_ALL -> "列表循环"
    PlayMode.REPEAT_ONE -> "单曲循环"
}
