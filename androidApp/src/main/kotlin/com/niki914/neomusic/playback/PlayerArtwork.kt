package com.niki914.neomusic.playback

import android.content.Context
import android.graphics.Bitmap
import android.util.Log // githooks:ignore log-api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Size
import coil3.toBitmap
import com.niki914.neomusic.palette.CoverPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext


internal const val PlayerArtworkThumbnailSize = 96
internal const val PlayerArtworkWaitTimeoutMs = 1_000L

internal class PlayerArtwork(val cover: String, val bitmap: Bitmap?)

@Composable
internal fun PreparePlayerArtwork(expansion: PlayerExpansionState, connection: PlaybackConnection) {

    val playback by remember(connection) {
        connection.state.map { it.song?.cover.orEmpty() to it.isPlayingOptimistic }.distinctUntilChanged()
    }.collectAsState(initial = remember(connection) { connection.state.value.let { it.song?.cover.orEmpty() to it.isPlayingOptimistic } })
    val cover = playback.first
    val context = LocalContext.current
    LaunchedEffect(expansion, cover, context) {
        expansion.artwork = null
        expansion.artwork = loadPlayerArtwork(context, cover)
    }
    LaunchedEffect(expansion, cover, context) {
        expansion.expandedArtwork = null
        expansion.expandedArtwork = PlayerArtwork(cover, loadPlayerBitmap(context, cover, Size.ORIGINAL))
    }
    LaunchedEffect(expansion, cover) {
        expansion.expandedArtworkExpiredCover = null
        delay(PlayerArtworkWaitTimeoutMs)
        expansion.expandedArtworkExpiredCover = cover
    }
    val scope = rememberCoroutineScope()
    val palette = remember(context, scope) { CoverPalette(context, scope) }
    val presentation = expansion.palettePresentation
    val currentArtwork by rememberUpdatedState(expansion.artwork)

    LaunchedEffect(expansion, palette, cover) {
        val request = presentation.request(cover, palette.cached(cover))
        val incoming = if (cover.isEmpty()) null else palette.seed(cover)
        currentArtwork?.takeIf { it.cover == cover && it.bitmap == null }?.let {
            presentation.confirmMissingImage(cover)
        }
        presentation.resolve(request, incoming)
    }
    LaunchedEffect(expansion.artwork, presentation.requestedCover) {
        expansion.artwork?.takeIf { it.bitmap == null }?.let {
            presentation.confirmMissingImage(it.cover)
        }
    }
}

internal suspend fun loadPlayerArtwork(
    context: Context,
    cover: String,
    sizePx: Int = PlayerArtworkThumbnailSize,
): PlayerArtwork {
    return PlayerArtwork(cover, loadPlayerBitmap(context, cover, Size(sizePx, sizePx), copyForRenderer = true))
}

private suspend fun loadPlayerBitmap(context: Context, cover: String, size: Size, copyForRenderer: Boolean = false): Bitmap? {
    return try {
        val image = if (cover.isEmpty()) null else {
            val result = context.imageLoader.execute(
                ImageRequest.Builder(context)
                    .data(cover)
                    .size(size)

                    .allowHardware(false)
                    .build()
            )
            (result as? SuccessResult)?.image
        }
        withContext(Dispatchers.Default) {
            val bitmap = image?.toBitmap(image.width, image.height)

            if (copyForRenderer) bitmap?.copy(Bitmap.Config.ARGB_8888, false) else bitmap
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) { // githooks:ignore bare-catch
        Log.w("PlayerArtwork", "Could not prepare player artwork", error) // githooks:ignore log-api
        null
    }
}
