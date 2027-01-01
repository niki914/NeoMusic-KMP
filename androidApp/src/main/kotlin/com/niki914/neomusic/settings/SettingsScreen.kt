// githooks:ignore-file file-token-limit
package com.niki914.neomusic.settings

import android.os.Build
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.times
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel as composeViewModel
import androidx.media3.common.C
import coil3.compose.AsyncImage
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.niki914.neomusic.R
import com.niki914.neomusic.data.AccentColor
import com.niki914.neomusic.data.PlayerControlStyle
import com.niki914.neomusic.data.PlayerUiPreferences
import com.niki914.neomusic.data.model.AudioQuality
import com.niki914.neomusic.data.model.PreviousTrackBehavior
import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.lyrics.ui.LyricsTypeface
import com.niki914.neomusic.lyrics.ui.fontFamily
import com.niki914.neomusic.palette.CoverPalette
import com.niki914.neomusic.playback.PlaybackConnection
import com.niki914.neomusic.playback.PlayerControlStylePreview
import com.niki914.neomusic.playback.rememberPlayerControlPreviewData
import com.niki914.neomusic.ui.listTopBlur
import com.nevoit.kinetic.layout.indicator.ScrollIndicatorSpec
import com.nevoit.material.core.component.BottomSheet
import com.nevoit.material.core.component.Icon
import com.nevoit.material.core.component.ModalTopBar
import com.nevoit.material.core.component.ModalTopBarShade
import com.nevoit.material.core.component.ModalTopBarShadeHeight
import com.nevoit.material.core.component.PopupLayer
import com.nevoit.material.core.component.PopupMenu
import com.nevoit.material.core.component.PopupMenuAnchor
import com.nevoit.material.core.component.PopupMenuEntry
import com.nevoit.material.core.component.PopupMode
import com.nevoit.material.core.component.PopupTransition
import com.nevoit.material.core.component.Text
import com.nevoit.material.core.component.popupCaller
import com.nevoit.material.core.component.rememberPopupCaller
import com.nevoit.material.core.interaction.DimIndication
import com.nevoit.material.core.layout.ListColors
import com.nevoit.material.core.layout.ListRowAccessory
import com.nevoit.material.core.layout.ListStack
import com.nevoit.material.core.layout.SectionScope
import com.nevoit.material.core.modifier.thenIf
import com.nevoit.material.core.utility.rememberColorProducer
import com.nevoit.material.navigation.NavigationHost
import com.nevoit.material.navigation.PageViewModelStores
import com.nevoit.material.navigation.rememberNavigator
import com.nevoit.material.theme.MaterialTheme
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import androidx.compose.foundation.layout.Row as LayoutRow

@Serializable
private enum class SettingsDestination(
    val title: String,
    @param:DrawableRes val iconRes: Int = 0
) {
    Home("账户与设置"),
    General("通用", R.drawable.gear),
    Personalization("个性化", R.drawable.brush),
    Audio("音频", R.drawable.speaker),
    Lyrics("歌词", R.drawable.lyrics),
    PlayerControls("播放控件样式"),
}

private enum class AudioNetwork(val title: String) {
    Wifi("Wi-Fi"),
    Mobile("移动网络"),
}

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    cacheViewModel: CacheViewModel,
    uiPreferences: PlayerUiPreferences,
    onOpenQrLogin: () -> Unit,
    onBack: () -> Unit,
    previewConnection: PlaybackConnection? = null,
    previewPalette: CoverPalette? = null,
) {
    val navigator = rememberNavigator(SettingsDestination.Home)
    val listBlurEnabled by uiPreferences.listGradientBlurEnabled.collectAsStateWithLifecycle()
    // WHY: WHY: inner and outer navigation stacks both number pages from 0, so they cannot share the default ViewModel store
    val pageViewModelStores = composeViewModel<PageViewModelStores>(key = "settings-navigation")
    BottomSheet(onDismissed = onBack) { slideOut ->
        NavigationHost(
            navigator = navigator,
            pageViewModelStores = pageViewModelStores,
            pageShape = remember { RoundedRectangle(0.dp) },
        ) {
            SettingsPage(
                page = destination,
                listBlurEnabled = listBlurEnabled,
                onNavigate = ::navigate,
                onBack = if (destination == SettingsDestination.Home) slideOut else ::back,
                viewModel = viewModel,
                cacheViewModel = cacheViewModel,
                uiSettings = uiPreferences,
                onOpenQrLogin = onOpenQrLogin,
                previewConnection = previewConnection,
                previewPalette = previewPalette,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsPage(
    page: SettingsDestination,
    listBlurEnabled: Boolean,
    onNavigate: (SettingsDestination) -> Unit,
    onBack: () -> Unit,
    viewModel: SettingsViewModel,
    cacheViewModel: CacheViewModel,
    uiSettings: PlayerUiPreferences,
    onOpenQrLogin: () -> Unit,
    previewConnection: PlaybackConnection?,
    previewPalette: CoverPalette?,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colors
    val cacheState by cacheViewModel.state.collectAsStateWithLifecycle()
    if (page == SettingsDestination.General) {
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { cacheViewModel.refresh() }
    }
    LaunchedEffect(cacheState.error) {
        cacheState.error?.let { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            cacheViewModel.dismissError()
        }
    }
    val settingsState by viewModel.uiState.collectAsStateWithLifecycle()
    val lyricsBlurEnabled by uiSettings.lyricsBlurEnabled.collectAsStateWithLifecycle()
    val waitForBackgroundVocals by uiSettings.lyricsWaitForBackgroundVocals.collectAsStateWithLifecycle()
    val fluidBackgroundBlurDisabled by uiSettings.fluidBackgroundBlurDisabled.collectAsStateWithLifecycle()
    val continuousTransitionsEnabled by uiSettings.continuousTransitionsEnabled.collectAsStateWithLifecycle()
    val lyricsFontScale by uiSettings.lyricsFontScale.collectAsStateWithLifecycle()
    val lyricsTypeface by uiSettings.lyricsTypeface.collectAsStateWithLifecycle()
    val accentColor by uiSettings.accentColor.collectAsStateWithLifecycle()
    val dynamicAccentEnabled by uiSettings.dynamicColorEnabled.collectAsStateWithLifecycle()
    val dynamicAccentAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val useDynamicAccent = dynamicAccentEnabled && dynamicAccentAvailable
    val playerControlStyle by uiSettings.playerControlStyle.collectAsStateWithLifecycle()
    val playerControlPreview = if (page == SettingsDestination.PlayerControls && previewConnection != null && previewPalette != null) {
        rememberPlayerControlPreviewData(previewConnection, previewPalette)
    } else null
    val volumeBalance = settingsState.volumeBalance
    val preservePitch by uiSettings.preservePitchEnabled.collectAsStateWithLifecycle()
    val progressiveFastForward by uiSettings.longPressSpeedEnabled.collectAsStateWithLifecycle()
    val previousTrackBehavior = settingsState.previousTrackBehavior
    val session = settingsState.session
    val profile = settingsState.profile
    val requestedMenu = remember { mutableStateOf<String?>(null) }
    var accentPickerVisible by remember { mutableStateOf(false) }
    val accentSwatchShape = remember { Capsule() }
    val accentCaller = rememberPopupCaller(shape = remember { RoundedRectangle(14.dp) })
    val accentPanelShape = remember { RoundedRectangle(28.dp) }
    var qualityMenuRequested by remember { mutableStateOf<AudioNetwork?>(null) }
    val previousTrackOptions = remember(viewModel, previousTrackBehavior) {
        PreviousTrackBehavior.entries.map { behavior ->
            PopupMenuEntry.Item(
                text = behavior.displayName,
                selected = behavior == previousTrackBehavior,
                onClick = { viewModel.setPreviousTrackBehavior(behavior) },
            )
        }
    }
    val qualityOptions = remember(viewModel, settingsState.wifiQuality, settingsState.cellularQuality) {
        AudioNetwork.entries.associateWith { network ->
            val selected = if (network == AudioNetwork.Wifi) settingsState.wifiQuality else settingsState.cellularQuality
            AudioQuality.supported.map { option ->
                PopupMenuEntry.Item(
                    text = option.displayName,
                    selected = option == selected,
                    onClick = {
                        if (network == AudioNetwork.Wifi) viewModel.setWifiQuality(option)
                        else viewModel.setCellularQuality(option)
                    },
                )
            }
        }
    }
    val networkQualities = mapOf(
        AudioNetwork.Wifi to settingsState.wifiQuality,
        AudioNetwork.Mobile to settingsState.cellularQuality,
    )
    val lyricsTypefaceOptions = remember(uiSettings, lyricsTypeface) {
        LyricsTypeface.entries.map { option ->
            PopupMenuEntry.Item(
                text = option.displayName,
                subtitle = "音乐 Music 0123",
                fontFamily = option.fontFamily,
                selected = option == lyricsTypeface,
                onClick = { uiSettings.setLyricsTypeface(option) },
            )
        }
    }
    val bottomPadding = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues()
        .calculateBottomPadding() + 24.dp

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.elevatedPageBackground)
    ) {
        ListStack(
            modifier = Modifier
                .fillMaxSize()
                .listTopBlur(
                    height = ModalTopBarShadeHeight - 12.dp,
                    radius = 8.dp,
                    background = rememberColorProducer(colors.elevatedPageBackground),
                    enabled = listBlurEnabled,
                )
                .thenIf(page == SettingsDestination.PlayerControls) {
                    selectableGroup()
                },
            colors = ListColors(
                background = colors.elevatedPageBackground,
                rowBackground = colors.elevatedCardBackground,
                headerText = colors.contentVariant,
                footerText = colors.contentVariant.copy(alpha = .3f),
            ),
            contentPadding = PaddingValues(top = 72.dp, bottom = bottomPadding),
            scrollIndicator = ScrollIndicatorSpec(startPadding = 72.dp, endPadding = bottomPadding),
        ) {
            if (page == SettingsDestination.Home) Section(key = "netease-account") {
                Row(
                    key = "netease-profile",
                    onClick = if (session == Session.LoggedOut) onOpenQrLogin else null,
                ) {
                    LayoutRow(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(vertical = 8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(colors.iconButtonBackground),
                            contentAlignment = Alignment.Center,
                        ) {
                            profile?.avatarUrl?.takeIf { it.isNotBlank() }?.let { url ->
                                AsyncImage(
                                    model = url,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = profile?.nickname?.takeIf { it.isNotBlank() }
                                    ?: if (session == Session.LoggedOut) "未登录" else "网易云账号",
                                style = MaterialTheme.type.body,
                            )
                            profile?.userId?.takeIf { it != 0L }?.let { userId ->
                                Text(
                                    text = userId.toString(),
                                    style = MaterialTheme.type.subHeadline,
                                    color = colors.contentVariant,
                                )
                            }
                        }
                    }
                }
            }
            if (page == SettingsDestination.Home) Section(key = "categories") {
                SettingsDestination.entries.filter { it.iconRes != 0 }.forEach { category ->
                    Row(
                        key = category.name,
                        accessory = ListRowAccessory.Chevron,
                        onClick = { onNavigate(category) },
                    ) {
                        LayoutRow(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                painter = painterResource(category.iconRes),
                                contentDescription = null,
                                tint = MaterialTheme.colors.primary,
                                modifier = Modifier.size(24.dp),
                            )
                            Text(text = category.title, style = MaterialTheme.type.body)
                        }
                    }
                }
            }
            if (page == SettingsDestination.Personalization) Section(key = "player-controls-entry") {
                Row(
                    key = "player-controls",
                    accessory = ListRowAccessory.Chevron,
                    onClick = { onNavigate(SettingsDestination.PlayerControls) },
                ) {
                    LayoutRow(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.paintbrush),
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(24.dp),
                        )
                        Text(
                            text = SettingsDestination.PlayerControls.title,
                            style = MaterialTheme.type.body
                        )
                    }
                }
            }
            if (page == SettingsDestination.Personalization) Section(
                header = { "主题" },
                footer = { "开启动态取色后，主色调会跟随系统壁纸取色，不可自定义。" },
                key = "theme",
            ) {
                Row(
                    key = "accent-color",
                    // WHY: The whole row is the target; null while Material You owns the colour.
                    onClick = if (useDynamicAccent) null else ({
                        accentCaller.open()
                        accentPickerVisible = true
                    }),
                    trailing = {
                        Box(
                            Modifier
                                .size(32.dp)
                                .popupCaller(accentCaller)
                                .drawBehind {
                                    val stroke = 2.dp.toPx()
                                    drawCircle(
                                        color = colors.scrimMedium,
                                        style = Stroke(width = stroke),
                                        radius = (size.minDimension - stroke) / 2f,
                                    )
                                    drawCircle(
                                        color = (if (useDynamicAccent) colors.primary else accentColor.color).copy(
                                            alpha = if (useDynamicAccent) .3f else 1f,
                                        ),
                                        radius = (size.minDimension - stroke * 4) / 2f,
                                    )
                                }
                                // WHY: The swatch keeps its own round feedback; the rest of the row
                                // WHY: falls through to the row indication below.
                                .clickable(
                                    enabled = !useDynamicAccent,
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = DimIndication(shape = accentSwatchShape),
                                ) {
                                    accentCaller.open()
                                    accentPickerVisible = true
                                }
                        )
                    },
                ) {
                    Text(
                        text = "主色调",
                        style = MaterialTheme.type.body,
                        color = if (useDynamicAccent) {
                            colors.content.copy(alpha = .3f)
                        } else {
                            colors.content
                        },
                    )
                }
                SwitchRow(
                    key = "dynamic-accent",
                    enabled = dynamicAccentAvailable,
                    checked = useDynamicAccent,
                    onCheckedChange = uiSettings::setDynamicColorEnabled,
                ) {
                    Text(text = "动态取色", style = MaterialTheme.type.body)
                }
            }
            if (page == SettingsDestination.Personalization) Section(
                header = { "界面效果" },
                footer = { "为部分列表顶部增加渐变模糊效果。因系统而异。" },
                key = "interface-effects",
            ) {
                SwitchRow(
                    key = "list-blur",
                    checked = listBlurEnabled,
                    onCheckedChange = uiSettings::setListGradientBlurEnabled,
                ) {
                    Text(text = "列表渐变模糊", style = MaterialTheme.type.body)
                }
            }
            if (page == SettingsDestination.Personalization) Section(
                footer = { "让卡片展开与页面切换自然衔接。" },
                key = "continuous-transition-effects",
                topSpacing = 12.dp,
            ) {
                SwitchRow(
                    key = "continuous-transitions",
                    checked = continuousTransitionsEnabled,
                    onCheckedChange = uiSettings::setContinuousTransitionsEnabled,
                ) {
                    Text(text = "一镜到底动画", style = MaterialTheme.type.body)
                }
            }
            if (playerControlPreview != null) {
                val previewHorizontalPadding = horizontalPadding
                PlayerControlStyle.entries.forEachIndexed { index, style ->
                    item(key = "player-style-${style.name}") {
                        Box(
                            Modifier.padding(
                                start = previewHorizontalPadding,
                                top = if (index == 0) 0.dp else 16.dp,
                                end = previewHorizontalPadding,
                            ),
                        ) {
                            PlayerControlStylePreview(
                                style = style,
                                selected = style == playerControlStyle,
                                preview = playerControlPreview,
                                blurEnabled = !fluidBackgroundBlurDisabled,
                                onSelect = { uiSettings.setPlayerControlStyle(style) },
                            )
                        }
                    }
                }
            }
            if (page == SettingsDestination.Audio) Section(
                footer = { "自动将歌曲播放音量调节到相同水平。" },
                key = "audio-playback",
            ) {
                SwitchRow(
                    key = "volume-balance",
                    checked = volumeBalance,
                    onCheckedChange = viewModel::setVolumeBalance,
                ) {
                    Text(text = "音量平衡", style = MaterialTheme.type.body)
                }
            }
            if (page == SettingsDestination.Audio) Section(
                key = "audio-speed-[layback",
            ) {
                SwitchRow(
                    key = "preserve-pitch",
                    checked = preservePitch,
                    onCheckedChange = uiSettings::setPreservePitchEnabled,
                ) {
                    Text(text = "倍速时保持音调", style = MaterialTheme.type.body)
                }
                SwitchRow(
                    key = "progressive-fast-forward",
                    checked = progressiveFastForward,
                    onCheckedChange = uiSettings::setLongPressSpeedEnabled,
                ) {
                    Text(text = "长按渐进加速", style = MaterialTheme.type.body)
                }
            }
            if (page == SettingsDestination.Audio) Section(
                footer = {
                    "选择优先重播时，播放超过 ${C.DEFAULT_MAX_SEEK_TO_PREVIOUS_POSITION_MS / 1_000} 秒后，点按上一首先回到当前歌曲开头，再次点按切换上一首。"
                },
                key = "previous-track-behavior",
            ) {
                MenuRow(
                    menuKey = "previous-track-behavior",
                    title = "上一首按钮行为",
                    items = previousTrackOptions,
                    requestedMenu = requestedMenu,
                ) {
                    Text(
                        text = previousTrackBehavior.displayName,
                        style = MaterialTheme.type.body,
                        color = colors.contentVariant,
                    )
                }
            }
            if (page == SettingsDestination.Audio) Section(
                header = { "音频质量" },
                key = "audio-quality",
            ) {
                AudioNetwork.entries.forEach { network ->
                    Row(
                        key = "audio-quality-${network.name}",
                        accessory = ListRowAccessory.SelectIndicator,
                        trailing = {
                            PopupMenu(
                                items = qualityOptions.getValue(network),
                                anchor = PopupMenuAnchor.BottomEnd,
                                offset = DpOffset(x = 22.dp, y = 0.dp),
                            ) { openMenu ->
                                LaunchedEffect(qualityMenuRequested) {
                                    if (qualityMenuRequested == network) {
                                        openMenu()
                                        qualityMenuRequested = null
                                    }
                                }
                                Text(
                                    text = networkQualities.getValue(network).displayName,
                                    style = MaterialTheme.type.body,
                                    color = colors.contentVariant,
                                )
                            }
                        },
                        onClick = { qualityMenuRequested = network },
                    ) {
                        Text(text = network.title, style = MaterialTheme.type.body)
                    }
                }
            }
            if (page == SettingsDestination.Lyrics) Section(
                header = { "歌词样式" },
                key = "lyrics-appearance",
            ) {
                Row(key = "lyrics-font-size") {
                    Box(Modifier.padding(end = 4.dp)) {
                        LyricsFontScaleSetting(
                            value = lyricsFontScale,
                            onValueChange = uiSettings::setLyricsFontScale,
                        )
                    }
                }
                MenuRow(
                    menuKey = "lyrics-typeface",
                    title = "字体",
                    items = lyricsTypefaceOptions,
                    requestedMenu = requestedMenu,
                ) {
                    Text(
                        text = lyricsTypeface.displayName,
                        style = MaterialTheme.type.body,
                        color = colors.contentVariant,
                    )
                }
                SwitchRow(
                    key = "lyrics-blur",
                    checked = lyricsBlurEnabled,
                    onCheckedChange = uiSettings::setLyricsBlurEnabled,
                ) {
                    Text(text = "歌词模糊", style = MaterialTheme.type.body)
                }
            }
            if (page == SettingsDestination.Lyrics) Section(
                header = { "歌词播放" },
                footer = { "开启后，会保留逐字歌词中尚未唱完的背景人声" },
                key = "lyrics-playback",
            ) {
                SwitchRow(
                    key = "lyrics-wait-for-background-vocals",
                    checked = waitForBackgroundVocals,
                    onCheckedChange = uiSettings::setLyricsWaitForBackgroundVocals,
                ) {
                    Text(text = "等待背景人声结束", style = MaterialTheme.type.body)
                }
            }
            if (page == SettingsDestination.General) NoPaddingSection(
                header = { "缓存管理" },
                key = "storage",
                footer = {
                    "音频清理会保留正在使用的资源。内容会在需要时重新下载。"
                },
            ) {
                Row(key = "cache-overview") {
                    CacheOverview(cacheState.usage)
                }
                CacheCategory.entries.forEach { category ->
                    val bytes = cacheState.usage?.get(category)
                    Row(
                        key = "clear-cache-${category.name}",
                        enabled = !cacheState.busy && bytes != null && bytes > 0,
                        onClick = { cacheViewModel.clear(category) },
                    ) {
                        Text(
                            text = if (cacheState.clearing == category) "正在删除${category.title}缓存…"
                            else "删除${category.title}缓存",
                            style = MaterialTheme.type.body,
                            color = colors.primary,
                            modifier = Modifier.padding(
                                start = 16.dp,
                                top = 12.dp,
                                end = 12.dp,
                                bottom = 12.dp
                            ),
                        )
                    }
                }
            }
            if (page == SettingsDestination.General) Section(
                header = { "实验" },
                key = "experimental"
            ) {
                SwitchRow(
                    key = "disable-fluid-background-blur",
                    checked = fluidBackgroundBlurDisabled,
                    onCheckedChange = uiSettings::setFluidBackgroundBlurDisabled,
                ) {
                    Text(text = "关闭流体背景模糊", style = MaterialTheme.type.body)
                }
            }
            if (page == SettingsDestination.Home && settingsState.isLoggedIn) Section(key = "logout") {
                Row(key = "logout-action", enabled = !settingsState.isLoggingOut, onClick = viewModel::logout) {
                    Text(
                        text = "退出登录",
                        style = MaterialTheme.type.body,
                        color = colors.error,
                    )
                }
            }
        }
        ModalTopBarShade(visible = true)
        ModalTopBar(
            title = page.title,
            leading = {
                Action(
                    iconRes = if (page == SettingsDestination.Home) R.drawable.xmark else R.drawable.chevron_left_nav,
                    label = if (page == SettingsDestination.Home) "关闭" else "返回",
                    onClick = onBack,
                )
            },
            modifier = Modifier.padding(12.dp),
        )
        if (accentPickerVisible) {
            var dismissRequest by remember { mutableIntStateOf(0) }
            PopupLayer(
                onDismissed = { accentPickerVisible = false },
                transition = PopupTransition.FromAnchor(
                    caller = accentCaller,
                    mode = PopupMode.Menu,
                    shape = accentPanelShape,
                    containerColor = rememberColorProducer(colors.elevatedCardBackground),
                    anchoredToCaller = true,
                ),
            ) { dismiss ->
                val latestDismiss by rememberUpdatedState(dismiss)
                LaunchedEffect(dismissRequest) {
                    if (dismissRequest == 0) return@LaunchedEffect
                    delay(100)
                    latestDismiss()
                }
                AccentColorPicker(
                    current = accentColor,
                    onPick = { color ->
                        uiSettings.setAccentColor(color)
                        dismissRequest++
                    },
                )
            }
        }
    }
}

private const val AccentColorsPerRow = 6

@Composable
private fun AccentColorPicker(
    current: AccentColor,
    onPick: (AccentColor) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    Column(
        Modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .padding(12.dp),
    ) {
        AccentColor.entries.chunked(AccentColorsPerRow).forEachIndexed { index, row ->
            LayoutRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = if (index == 0) 0.dp else 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { option ->
                    AccentSwatch(
                        color = option.color,
                        selected = option == current,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                            onPick(option)
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(AccentColorsPerRow - row.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun AccentSwatch(
    color: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = remember { Capsule() }
    Box(
        modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(color)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = DimIndication(shape = shape),
                onClick = onClick,
            )
            .thenIf(selected) {
                drawBehind {
                    if (selected) {
                        drawCircle(
                            color = Color.White.copy(alpha = .6f),
                            radius = size.minDimension / 4f
                        )
                    }
                }
            }
    )
}

// WHY: Section content is not a composable scope, so the open-request state lives in SettingsPage
// WHY: and the row re-reads it inside the trailing slot.
private fun SectionScope.MenuRow(
    menuKey: String,
    title: String,
    items: List<PopupMenuEntry>,
    requestedMenu: MutableState<String?>,
    enabled: Boolean = true,
    trailingContent: @Composable () -> Unit,
) {
    Row(
        key = menuKey,
        enabled = enabled,
        accessory = ListRowAccessory.SelectIndicator,
        trailing = {
            PopupMenu(
                items = items,
                anchor = PopupMenuAnchor.BottomEnd,
                offset = DpOffset(x = 22.dp, y = 0.dp),
            ) { openMenu ->
                val requested = requestedMenu.value == menuKey
                LaunchedEffect(requested) {
                    if (requested) {
                        openMenu()
                        requestedMenu.value = null
                    }
                }
                trailingContent()
            }
        },
        onClick = { if (enabled) requestedMenu.value = menuKey },
    ) {
        Text(
            text = title,
            style = MaterialTheme.type.body,
            color = if (enabled) {
                MaterialTheme.colors.content
            } else {
                MaterialTheme.colors.content.copy(alpha = .3f)
            },
        )
    }
}

