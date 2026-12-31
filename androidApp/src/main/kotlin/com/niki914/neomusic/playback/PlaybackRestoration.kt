package com.niki914.neomusic.playback

import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.niki914.neomusic.data.PlaybackSnapshot
import com.niki914.neomusic.data.model.PlayMode
import com.niki914.neomusic.data.model.PlaybackQueue

@OptIn(UnstableApi::class)
internal fun Player.restorePlayback(snapshot: PlaybackSnapshot) {
    if (mediaItemCount != 0) return
    if (snapshot.queue.entries.isEmpty()) return
    val queue = snapshot.queue
    setMediaItems(queue.entries.map { it.toMediaItem() }, queue.currentIndex, snapshot.positionMs)
    repeatMode = queue.repeatMode()
}

internal fun PlaybackQueue.repeatMode(): Int = when (mode) {
    PlayMode.SEQUENTIAL -> Player.REPEAT_MODE_OFF
    PlayMode.REPEAT_ALL -> Player.REPEAT_MODE_ALL
    PlayMode.REPEAT_ONE -> Player.REPEAT_MODE_ONE
}
