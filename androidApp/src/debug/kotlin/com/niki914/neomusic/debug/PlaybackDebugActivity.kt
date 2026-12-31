package com.niki914.neomusic.debug

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.nevoit.material.core.utility.clearBackground
import com.nevoit.material.navigation.shape.DeviceCornerState
import com.nevoit.material.navigation.shape.LocalDeviceCorners
import com.nevoit.material.theme.MaterialTheme
import com.niki914.neomusic.app.AppContainer
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.data.model.SongAudio
import com.niki914.neomusic.lyrics.model.LyricLine
import com.niki914.neomusic.lyrics.model.LyricSyllable
import com.niki914.neomusic.lyrics.model.LyricTranslatedText
import com.niki914.neomusic.lyrics.model.Lyrics
import com.niki914.neomusic.lyrics.model.LyricsSource
import com.niki914.neomusic.lyrics.model.SyncLevel
import com.niki914.neomusic.playback.PlayerUiController
import com.niki914.neomusic.ui.PlayerHostShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.round
import kotlin.math.sin

class PlaybackDebugActivity : ComponentActivity() {

    private val container: AppContainer by lazy { AppContainer.get(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        restoreExistingSmokeOverrides()
        val corners = DeviceCornerState()
        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDeviceCorners provides corners) {
                    val context = LocalContext.current
                    val debugController = remember { PlayerUiController() }
                    val likeState by container.playerLikeViewModel.state.collectAsState()

                    LaunchedEffect(container.playerLikeViewModel) {
                        container.playerLikeViewModel.messages.collect { message ->
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
                    }

                    PlayerHostShell(
                        connection = container.playbackConnection,
                        controller = debugController,
                        analysisStore = container.audioAnalysisStore,
                        lyricsRepository = container.lyricsRepository,
                        sleepTimer = container.sleepTimer,
                        preferencesStore = container.preferencesStore,
                        uiPreferences = container.playerUiPreferences,
                        likeState = likeState,
                        onToggleLike = container.playerLikeViewModel::toggle,
                    ) { innerPadding ->
                        DebugScreen(
                            container = container,
                            modifier = Modifier.padding(innerPadding),
                            onEnqueueSmoke = { lifecycleScope.launch { enqueueSmokeTracks() } },
                            onEnqueueNetease = { container.playbackConnection.playSong(SmokeNeteaseSongId) },
                            onOpenFullPlayer = { debugController.open() },
                        )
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

    private fun restoreExistingSmokeOverrides() {
        val dir = File(cacheDir, "debug-smoke")
        for (frequency in SmokeFrequenciesHz) {
            val file = File(dir, "smoke-$frequency.wav")
            val songId = songIdFor(frequency)
            registerSmokeLyrics(songId, frequency)
            if (file.isFile && file.length() > 0L) {
                container.audioCache.registerDebugOverride(
                    songId,
                    SongAudio(
                        url = file.toURI().toString(),
                        level = "standard",
                        type = "wav",
                        sizeBytes = file.length(),
                        expiresInSeconds = 86_400L,
                    ),
                )
            }
        }
    }

    private suspend fun enqueueSmokeTracks() {
        val songs = withContext(Dispatchers.IO) {
            SmokeFrequenciesHz.map { frequency ->
                val file = smokeWavFile(frequency)
                val songId = songIdFor(frequency)
                container.audioCache.registerDebugOverride(
                    songId,
                    SongAudio(
                        url = file.toURI().toString(),
                        level = "standard",
                        type = "wav",
                        sizeBytes = file.length(),
                        expiresInSeconds = 86_400L,
                    ),
                )
                val coverFile = smokeCoverFile(frequency)
                registerSmokeLyrics(songId, frequency)
                Song(
                    id = songId,
                    name = "Smoke ${frequency}Hz",
                    artists = listOf("Debug Smoke"),
                    album = "debug-smoke",
                    cover = coverFile.toURI().toString(),
                    durationMs = SmokeDurationMs,
                    explicit = frequency == 440 || frequency == 523,
                )
            }
        }
        container.playbackConnection.playSongs(songs, startIndex = 0)
    }

    private fun registerSmokeLyrics(songId: Long, frequencyHz: Int) {
        val lines = listOf(
            smokeLine(0L, 4_000L, "NeoMusic Phase 4 Smoke ${frequencyHz}Hz", "NeoMusic 第四阶段本地冒烟测试"),
            smokeLine(4_000L, 8_000L, "Pure Kotlin 2048 FFT Spectrum Active", "纯 Kotlin 2048 点 FFT 频谱已启动"),
            smokeLine(8_000L, 12_000L, "PearMesh Fluid Backdrop Pulsing Live", "PearMesh 流光背景实时律动"),
            smokeLine(12_000L, 16_000L, "Karaoke Word Timing Highlights Smoothly", "逐字歌词高亮与滚动同步"),
            smokeLine(16_000L, 20_000L, "Drag Queue Items To Reorder Anytime", "队列支持随时拖拽重排"),
            smokeLine(20_000L, 24_000L, "Mini Player Expands Into Full Stage", "迷你播放器平滑展开至全屏"),
            smokeLine(24_000L, Lyrics.MAX_TIMESTAMP_MS, "Sing Control Placeholder Ready For P7", "伴奏人声占位按钮静待 P7"),
        )
        container.lyricsRepository.registerDebugLyrics(
            songId,
            Lyrics(
                source = LyricsSource.NETEASE,
                syncLevel = SyncLevel.SYLLABLE,
                lines = lines,
            ),
        )
    }

    private fun smokeLine(
        startMs: Long,
        endMs: Long,
        text: String,
        translation: String,
    ): LyricLine {
        val words = text.split(" ")
        val spanMs = ((endMs.coerceAtMost(SmokeDurationMs) - startMs).coerceAtLeast(1_000L))
        val step = spanMs / words.size.coerceAtLeast(1)
        val syllables = words.mapIndexed { idx, word ->
            val token = if (idx < words.lastIndex) "$word " else word
            val s = startMs + idx * step
            val e = if (idx == words.lastIndex) startMs + spanMs else s + step
            LyricSyllable(text = token, startMs = s, endMs = e)
        }
        return LyricLine(
            startMs = startMs,
            endMs = endMs,
            text = text,
            syllables = syllables,
            translations = listOf(LyricTranslatedText(translation)),
        )
    }

    private fun smokeCoverFile(frequencyHz: Int): File {
        val dir = File(cacheDir, "debug-smoke").apply { mkdirs() }
        val file = File(dir, "cover-$frequencyHz.png")
        if (file.exists() && file.length() > 0L) return file
        val size = 512
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val (c1, c2, accent) = when (frequencyHz) {
            262 -> Triple(0xFF9B2C2C.toInt(), 0xFF1D4E89.toInt(), 0xFFF4A261.toInt())
            294 -> Triple(0xFF1B4332.toInt(), 0xFF52B788.toInt(), 0xFFE9C46A.toInt())
            330 -> Triple(0xFF5A189A.toInt(), 0xFFE07A5F.toInt(), 0xFF4CC9F0.toInt())
            349 -> Triple(0xFF0F4C5C.toInt(), 0xFFE36414.toInt(), 0xFFFB8B24.toInt())
            392 -> Triple(0xFF3D405B.toInt(), 0xFF81B29A.toInt(), 0xFFF2CC8F.toInt())
            440 -> Triple(0xFF6D2E46.toInt(), 0xFFA26769.toInt(), 0xFFD5B9B2.toInt())
            494 -> Triple(0xFF1D3557.toInt(), 0xFF457B9D.toInt(), 0xFFA8DADC.toInt())
            else -> Triple(0xFF2B2D42.toInt(), 0xFF8D99AE.toInt(), 0xFFEF233C.toInt())
        }
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, size.toFloat(), size.toFloat(),
                intArrayOf(c1, c2), null, Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bgPaint)
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                size * 0.62f, size * 0.38f, size * 0.45f,
                intArrayOf(accent, 0x00000000), null, Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(size * 0.62f, size * 0.38f, size * 0.45f, glowPaint)
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 28f
            color = 0x55FFFFFF
        }
        canvas.drawCircle(size * 0.5f, size * 0.5f, size * 0.28f, ringPaint)
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file
    }

    private fun smokeWavFile(frequencyHz: Int): File {
        val dir = File(cacheDir, "debug-smoke").apply { mkdirs() }
        val file = File(dir, "smoke-$frequencyHz.wav")
        if (file.exists() && file.length() > 0L) return file
        val frames = SampleRateHz * (SmokeDurationMs / 1_000L).toInt()
        val dataBytes = frames * 2
        val buffer = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(36 + dataBytes)
        buffer.put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16)
        buffer.putShort(1)
        buffer.putShort(1)
        buffer.putInt(SampleRateHz)
        buffer.putInt(SampleRateHz * 2)
        buffer.putShort(2)
        buffer.putShort(16)
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(dataBytes)
        for (frame in 0 until frames) {
            val sample = round(sin(2.0 * PI * frequencyHz * frame / SampleRateHz) * 8_000).toInt()
            buffer.putShort(sample.coerceIn(-32_768, 32_767).toShort())
        }
        FileOutputStream(file).use { it.write(buffer.array()) }
        return file
    }

    private companion object {
        const val SampleRateHz = 44_100
        const val SmokeDurationMs = 30_000L
        val SmokeFrequenciesHz = listOf(262, 294, 330, 349, 392, 440, 494, 523)
        const val SmokeNeteaseSongId = 186016L

        fun songIdFor(frequencyHz: Int): Long = 990_000L + frequencyHz
    }
}

@Composable
private fun DebugScreen(
    container: AppContainer,
    modifier: Modifier = Modifier,
    onEnqueueSmoke: () -> Unit,
    onEnqueueNetease: () -> Unit,
    onOpenFullPlayer: () -> Unit,
) {
    val connection = container.playbackConnection
    val state by connection.state.collectAsState()
    val queue by connection.queue.collectAsState()
    val infinite by connection.infiniteState.collectAsState()
    val song = state.song

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.White)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        DebugLine("song: ${song?.title.orEmpty()} — ${song?.artist.orEmpty()}")
        DebugLine("id: ${song?.id ?: "-"} uid: ${song?.queueEntryUid ?: "-"}")
        DebugLine("isPlaying: ${state.isPlaying} pendingPlay: ${state.pendingPlay}")
        DebugLine("isBuffering: ${state.isBuffering}")
        DebugLine("position: ${state.positionMs} / ${state.durationMs} ms")
        DebugLine("mode: ${queue.mode} shuffle: ${queue.shuffle}")
        DebugLine("queue entries: ${queue.entries.size} currentIndex: ${queue.currentIndex}")
        DebugLine("infinite: ${queue.infinite} loading: ${infinite.loading} radio: ${queue.radio}")
        DebugLine("error: ${state.error ?: "-"}")

        DebugButton("Enqueue Local Smoke Tracks (8x 30s WAV + Synced Lyrics)", onEnqueueSmoke)
        DebugButton("Enqueue NetEase Track (ID 186016)", onEnqueueNetease)
        DebugButton("Open Full PlayerScreen", onOpenFullPlayer)
        DebugButton(if (state.isPlayingOptimistic) "Pause" else "Play") {
            connection.togglePlayPause()
        }
        DebugButton("Prev") { connection.skipToPrevious() }
        DebugButton("Next") { connection.skipToNext() }
        DebugButton("Seek +10s") { connection.seekBy(10_000L) }
        DebugButton("Cycle Loop Mode (${queue.mode})") {
            connection.setLoopMode(queue.mode.nextLoop())
        }
        DebugButton("Toggle Shuffle (${queue.shuffle})") {
            connection.setShuffle(!queue.shuffle)
        }
        DebugButton("Clear Queue") { connection.clearQueue() }
    }
}

@Composable
private fun DebugLine(text: String) {
    BasicText(text = text, modifier = Modifier.padding(vertical = 2.dp))
}

@Composable
private fun DebugButton(text: String, onClick: () -> Unit) {
    BasicText(
        text = text,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .clickable { onClick() }
            .padding(12.dp),
    )
}
