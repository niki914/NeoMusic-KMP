package com.niki914.neomusic

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nevoit.material.core.utility.clearBackground
import com.nevoit.material.navigation.shape.DeviceCornerState
import com.nevoit.material.navigation.shape.LocalDeviceCorners
import com.nevoit.material.theme.MaterialTheme
import com.niki914.neomusic.android.AndroidRuntimeAnchor
import com.niki914.neomusic.app.AppContainer
import com.niki914.neomusic.ui.PlayerHostShell

class MainActivity : ComponentActivity() {

    private val container: AppContainer by lazy { AppContainer.get(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val corners = DeviceCornerState()

        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDeviceCorners provides corners) {
                    val context = LocalContext.current
                    val likeState by container.playerLikeViewModel.state.collectAsState()
                    val playbackState by container.playbackConnection.state.collectAsState()

                    LaunchedEffect(container.playerLikeViewModel) {
                        container.playerLikeViewModel.messages.collect { message ->
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
                    }

                    PlayerHostShell(
                        connection = container.playbackConnection,
                        controller = container.playerUiController,
                        analysisStore = container.audioAnalysisStore,
                        lyricsRepository = container.lyricsRepository,
                        sleepTimer = container.sleepTimer,
                        preferencesStore = container.preferencesStore,
                        uiPreferences = container.playerUiPreferences,
                        likeState = likeState,
                        onToggleLike = container.playerLikeViewModel::toggle,
                    ) { innerPadding ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colors.pageBackground)
                                .padding(innerPadding),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                BasicText(
                                    text = "NeoMusic Android (${AndroidRuntimeAnchor.MODULE_NAME})",
                                    style = TextStyle(
                                        color = MaterialTheme.colors.content,
                                        fontSize = 18.sp,
                                    ),
                                )
                                val title = playbackState.song?.title?.takeIf { it.isNotBlank() }
                                    ?: "暂无播放曲目"
                                BasicText(
                                    text = title,
                                    style = TextStyle(
                                        color = MaterialTheme.colors.contentVariant,
                                        fontSize = 14.sp,
                                    ),
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        val content = findViewById<View>(android.R.id.content)
        content.setOnApplyWindowInsetsListener { view, insets ->
            corners.update(view.rootWindowInsets ?: insets)
            view.onApplyWindowInsets(insets)
        }
        content.rootWindowInsets?.let(corners::update)
        content.requestApplyInsets()

        clearBackground()
    }
}
