package com.niki914.neomusic.login

import android.graphics.Bitmap
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import com.niki914.neomusic.R
import com.niki914.neomusic.ui.LoadFailure
import com.nevoit.material.core.component.Button
import com.nevoit.material.core.component.Icon
import com.nevoit.material.core.component.PageHeader
import com.nevoit.material.core.component.Text
import com.nevoit.material.core.component.VGap
import com.nevoit.material.theme.MaterialTheme
import com.nevoit.material.theme.local.ProvideContentColor
import kotlinx.coroutines.delay

private val QrTileSize = 232.dp
private val QrTilePadding = 14.dp
private val QrImageSize = QrTileSize - QrTilePadding * 2
private const val SuccessDismissMillis = 900L

@Composable
fun QrLoginScreen(
    viewModel: QrLoginViewModel,
    onDismiss: () -> Unit,
    onLoginSuccess: () -> Unit,
) {
    LaunchedEffect(Unit) { viewModel.start() }
    DisposableEffect(viewModel) { onDispose { viewModel.cancel() } }

    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val navigationDispatcherOwner =
        LocalNavigationEventDispatcherOwner.current
            ?: LocalOnBackPressedDispatcherOwner.current as? NavigationEventDispatcherOwner
    DisposableEffect(navigationDispatcherOwner) {
        val handler = object : NavigationEventHandler<NavigationEventInfo>(
            initialInfo = NavigationEventInfo.None,
            isBackEnabled = true,
        ) {
            override fun onBackCompleted() {
                latestOnDismiss()
            }
        }
        navigationDispatcherOwner?.navigationEventDispatcher
            ?.addHandler(handler, NavigationEventDispatcher.PRIORITY_OVERLAY)
        onDispose { handler.remove() }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onForeground() }

    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(state.isConfirmed) {
        if (state.isConfirmed) {
            delay(SuccessDismissMillis)
            onLoginSuccess()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            PageHeader(
                title = "扫码登录",
                subTitle = "使用「网易云音乐」App 扫码",
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                QrLoginPanel(
                    state = state,
                    qrUrl = state.qrUrl,
                    retrying = state.retrying,
                    onRefresh = viewModel::refresh,
                    onRetry = viewModel::retry,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
        }

        CloseButton(onClick = onDismiss)
    }
}

@Composable
private fun QrLoginPanel(
    state: QrLoginUiState,
    qrUrl: String?,
    retrying: Boolean,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        QrTile(
            state = state,
            qrUrl = qrUrl,
            onRefresh = onRefresh,
            onRetry = onRetry,
        )
        VGap(20.dp)
        QrStatus(state = state, retrying = retrying)
    }
}

@Composable
private fun QrTile(
    state: QrLoginUiState,
    qrUrl: String?,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
) {
    // WHY: QR modules must stay dark-on-light to scan, so this tile never follows the theme
    Box(
        modifier = Modifier
            .size(QrTileSize)
            .clip(MaterialTheme.specs.cardShape)
            .background(Color.White),
        contentAlignment = Alignment.Center,
    ) {
        if (qrUrl != null) {
            QrImage(
                content = qrUrl,
                modifier = Modifier.size(QrImageSize),
            )
        } else if (state.phase != QrLoginUiPhase.FAILED) {
            Text(
                text = "正在获取二维码…",
                style = MaterialTheme.type.footnote,
                color = Color.Black.copy(alpha = 0.4f),
            )
        }

        when (state.phase) {
            QrLoginUiPhase.EXPIRED -> QrTileOverlay {
                Button(onClick = onRefresh) {
                    Text(text = "点击刷新")
                }
            }

            QrLoginUiPhase.SCANNED -> QrTileOverlay {
                Text(
                    text = "扫码成功\n请在手机上确认",
                    style = MaterialTheme.type.headline,
                    color = Color.Black,
                    textAlign = TextAlign.Center,
                )
            }

            QrLoginUiPhase.CONFIRMING -> QrTileOverlay {
                Text(
                    text = "正在登录…",
                    style = MaterialTheme.type.headline,
                    color = Color.Black,
                    textAlign = TextAlign.Center,
                )
            }

            QrLoginUiPhase.CONFIRMED -> QrTileOverlay {
                Text(
                    text = "登录成功",
                    style = MaterialTheme.type.headline,
                    color = Color.Black,
                )
            }

            QrLoginUiPhase.FAILED -> QrTileOverlay {
                LoadFailure(onRetry, color = Color.Black.copy(alpha = 0.6f), retryColor = Color.Black)
            }

            else -> Unit
        }
    }
}

@Composable
private fun QrTileOverlay(content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White.copy(alpha = 0.92f)),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

@Composable
private fun QrStatus(
    state: QrLoginUiState,
    retrying: Boolean,
) {
    val (title, footnote) = when (state.phase) {
        QrLoginUiPhase.WAITING -> {
            "请使用「网易云音乐」App 扫描二维码" to "二维码 ${state.remainingSeconds} 秒后失效"
        }

        QrLoginUiPhase.SCANNED -> "已扫码，请在手机上确认" to state.scannedNickname
        QrLoginUiPhase.CONFIRMING -> "已确认，正在登录…" to null
        QrLoginUiPhase.EXPIRED -> "二维码已过期" to "请点击刷新重新获取"
        QrLoginUiPhase.CONFIRMED -> "登录成功" to null
        QrLoginUiPhase.LOADING -> "正在获取二维码…" to null
        QrLoginUiPhase.FAILED -> "登录失败" to state.error
    }
    // WHY: the countdown pauses while reconnecting; swap the hint to say why it stopped
    val hint = if (retrying) "网络不稳定，正在重试…" else footnote

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = title,
            style = MaterialTheme.type.subHeadline,
            color = if (state.phase == QrLoginUiPhase.FAILED) {
                MaterialTheme.colors.error
            } else {
                MaterialTheme.colors.content
            },
        )
        hint?.let {
            VGap(4.dp)
            Text(
                text = it,
                style = MaterialTheme.type.footnote,
                color = MaterialTheme.colors.contentVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun QrImage(
    content: String,
    modifier: Modifier = Modifier,
) {
    val targetSizePx = with(LocalDensity.current) { QrImageSize.roundToPx() }
    val bitmap = remember(content, targetSizePx) { encodeQr(content, targetSizePx) }

    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = "登录二维码",
            modifier = modifier,
            contentScale = ContentScale.Fit,
            filterQuality = FilterQuality.None,
        )
    }
}

private fun encodeQr(content: String, targetSizePx: Int): ImageBitmap? {
    return try {
        val hints = mapOf(EncodeHintType.CHARACTER_SET to "UTF-8")
        val matrix = Encoder.encode(content, ErrorCorrectionLevel.M, hints).matrix
        val moduleSize = (targetSizePx / matrix.width).coerceAtLeast(1)
        val size = moduleSize * matrix.width
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            val row = y * size
            for (x in 0 until size) {
                pixels[row + x] = if (matrix[x / moduleSize, y / moduleSize].toInt() == 1) QrDark else QrLight
            }
        }
        Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
    } catch (_: Exception) { // githooks:ignore bare-catch encode failure just hides the image
        null
    }
}

private const val QrDark = 0xFF000000.toInt()
private const val QrLight = 0xFFFFFFFF.toInt()

@Composable
private fun BoxScope.CloseButton(onClick: () -> Unit) {
    ProvideContentColor(MaterialTheme.colors.onIconButton) {
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(12.dp)
                .clip(CircleShape)
                .size(48.dp)
                .background(MaterialTheme.colors.iconButtonBackground)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.chevron_left_nav),
                tint = MaterialTheme.colors.onIconButton,
                contentDescription = "返回",
                modifier = Modifier.size(22.dp),
            )
        }
    }
}
