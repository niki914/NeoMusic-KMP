package com.niki914.neomusic.data

import android.content.Context
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

class PlaybackStore(
    private val file: File,
    scope: CoroutineScope,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    constructor(context: Context, scope: CoroutineScope) : this(File(context.filesDir, "playback/state.json"), scope)

    private val json = Json { ignoreUnknownKeys = true }
    private val pending = Channel<PlaybackSnapshot>(Channel.CONFLATED)

    init {
        scope.launch(ioDispatcher) {
            for (snapshot in pending) {
                try {
                    write(snapshot)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                }
            }
        }
    }

    fun save(snapshot: PlaybackSnapshot) {
        pending.trySend(snapshot)
    }

    fun saveNow(snapshot: PlaybackSnapshot) {
        write(snapshot)
        pending.trySend(snapshot)
    }

    @Synchronized // githooks:ignore monitor-lock
    fun read(): PlaybackSnapshot? = try {
        if (!file.isFile) {
            null
        } else {
            val text = file.readText(Charsets.UTF_8)
            val saved = json.decodeFromString<SavedPlayback>(text)
            if (saved.version == 1) saved.playback.validated() else null
        }
    } catch (_: Exception) {
        null
    }

    @Synchronized // githooks:ignore monitor-lock
    private fun write(snapshot: PlaybackSnapshot) {
        val directory = file.parentFile ?: file.absoluteFile.parentFile!!
        check(directory.isDirectory || directory.mkdirs()) { "无法创建播放状态目录" }
        val bytes = json.encodeToString(SavedPlayback.serializer(), SavedPlayback(1, snapshot)).toByteArray(Charsets.UTF_8)
        // WHY: single synchronized writer owns the shared .tmp name; concurrent writers would need unique temp names
        val tmp = File(directory, "${file.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    @Serializable
    private data class SavedPlayback(val version: Int, val playback: PlaybackSnapshot)
}
