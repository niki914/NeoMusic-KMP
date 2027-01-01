// githooks:ignore-file file-token-limit
package com.niki914.neomusic.settings

import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel as composeViewModel
import coil3.compose.AsyncImage
import com.kyant.shapes.RoundedRectangle
import com.niki914.neomusic.R
import com.niki914.neomusic.data.model.AudioQuality
import com.niki914.neomusic.data.model.Session
import com.niki914.neomusic.ui.listTopBlur
import com.nevoit.kinetic.layout.indicator.ScrollIndicatorSpec
import com.nevoit.material.core.component.BottomSheet
import com.nevoit.material.core.component.Icon
import com.nevoit.material.core.component.ModalTopBar
import com.nevoit.material.core.component.ModalTopBarShade
import com.nevoit.material.core.component.ModalTopBarShadeHeight
import com.nevoit.material.core.component.PopupMenu
import com.nevoit.material.core.component.PopupMenuAnchor
import com.nevoit.material.core.component.PopupMenuEntry
import com.nevoit.material.core.component.Text
import com.nevoit.material.core.layout.ListColors
import com.nevoit.material.core.layout.ListRowAccessory
import com.nevoit.material.core.layout.ListStack
import com.nevoit.material.core.utility.rememberColorProducer
import com.nevoit.material.navigation.NavigationHost
import com.nevoit.material.navigation.PageViewModelStores
import com.nevoit.material.navigation.rememberNavigator
import com.nevoit.material.theme.MaterialTheme
import kotlinx.serialization.Serializable
import androidx.compose.foundation.layout.Row as LayoutRow

@Serializable
private enum class SettingsDestination(
    val title: String,
    @param:DrawableRes val iconRes: Int = 0
) {
    Home("账户与设置"),
    General("通用", R.drawable.gear),
    Audio("音频", R.drawable.speaker),
}

private enum class AudioNetwork(val title: String) {
    Wifi("Wi-Fi"),
    Mobile("移动网络"),
}

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    cacheViewModel: CacheViewModel,
    onOpenQrLogin: () -> Unit,
    onBack: () -> Unit,
) {
    val navigator = rememberNavigator(SettingsDestination.Home)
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
                onNavigate = ::navigate,
                onBack = if (destination == SettingsDestination.Home) slideOut else ::back,
                viewModel = viewModel,
                cacheViewModel = cacheViewModel,
                onOpenQrLogin = onOpenQrLogin,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsPage(
    page: SettingsDestination,
    onNavigate: (SettingsDestination) -> Unit,
    onBack: () -> Unit,
    viewModel: SettingsViewModel,
    cacheViewModel: CacheViewModel,
    onOpenQrLogin: () -> Unit,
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
    val volumeBalance = settingsState.volumeBalance
    val session = settingsState.session
    val profile = settingsState.profile
    var qualityMenuRequested by remember { mutableStateOf<AudioNetwork?>(null) }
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
                ),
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
    }
}
