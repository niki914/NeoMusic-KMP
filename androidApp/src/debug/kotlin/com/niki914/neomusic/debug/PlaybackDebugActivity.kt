package com.niki914.neomusic.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.niki914.neomusic.app.AppContainer
import com.niki914.neomusic.data.model.Song
import com.niki914.neomusic.data.model.SongAudio
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import androidx.lifecycle.lifecycleScope
import kotlin.math.PI
import kotlin.math.round
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PlaybackDebugActivity : ComponentActivity() {

    private val container: AppContainer by lazy { AppContainer.get(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restoreExistingSmokeOverrides()
        setContent {
            DebugScreen(
                container = container,
                onEnqueueSmoke = { lifecycleScope.launch { enqueueSmokeTracks() } },
                onEnqueueNetease = { container.playbackConnection.playSong(SmokeNeteaseSongId) },
            )
        }
    }

    private fun restoreExistingSmokeOverrides() {
        val dir = File(cacheDir, "debug-smoke")
        for (frequency in SmokeFrequenciesHz) {
            val file = File(dir, "smoke-$frequency.wav")
            if (file.isFile && file.length() > 0L) {
                container.audioCache.registerDebugOverride(
                    songIdFor(frequency),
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
                container.audioCache.registerDebugOverride(
                    songIdFor(frequency),
                    SongAudio(
                        url = file.toURI().toString(),
                        level = "standard",
                        type = "wav",
                        sizeBytes = file.length(),
                        expiresInSeconds = 86_400L,
                    ),
                )
                Song(
                    id = songIdFor(frequency),
                    name = "Smoke ${frequency}Hz",
                    artists = listOf("Debug Smoke"),
                    album = "debug-smoke",
                    durationMs = SmokeDurationMs,
                )
            }
        }
        container.playbackConnection.playSongs(songs, startIndex = 0)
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
        val SmokeFrequenciesHz = listOf(440, 523, 659)
        const val SmokeNeteaseSongId = 186016L

        fun songIdFor(frequencyHz: Int): Long = 990_000L + frequencyHz
    }
}

@Composable
private fun DebugScreen(
    container: AppContainer,
    onEnqueueSmoke: () -> Unit,
    onEnqueueNetease: () -> Unit,
) {
    val connection = container.playbackConnection
    val state by connection.state.collectAsState()
    val queue by connection.queue.collectAsState()
    val infinite by connection.infiniteState.collectAsState()
    val song = state.song

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        DebugLine("song: ${song?.title.orEmpty()} — ${song?.artist.orEmpty()}")
        DebugLine("id: ${song?.id ?: "-"} uid: ${song?.queueEntryUid ?: "-"}")
        DebugLine("cover: ${song?.cover ?: "-"}")
        DebugLine("isPlaying: ${state.isPlaying} pendingPlay: ${state.pendingPlay}")
        DebugLine("isBuffering: ${state.isBuffering}")
        DebugLine("position: ${state.positionMs} / ${state.durationMs} ms")
        DebugLine("mode: ${queue.mode} shuffle: ${queue.shuffle}")
        DebugLine("queue entries: ${queue.entries.size} currentIndex: ${queue.currentIndex}")
        DebugLine("infinite: ${queue.infinite} loading: ${infinite.loading} radio: ${queue.radio}")
        DebugLine("error: ${state.error ?: "-"}")

        DebugButton("Enqueue Local Smoke Tracks (3x 30s WAV)", onEnqueueSmoke)
        DebugButton("Enqueue NetEase Track (ID 186016)", onEnqueueNetease)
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
