package com.niki914.neomusic.playback

import android.content.Context
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink

@UnstableApi
class AudioRenderersFactory internal constructor(
    context: Context,
    private val loudness: LoudnessAudioProcessor,
    private val outputAccounting: PlaybackOutputAccounting? = null,
    private val extraProcessors: List<AudioProcessor> = emptyList(),
) : DefaultRenderersFactory(context) {

    // WHY: DefaultAudioProcessorChain appends Sonic itself; an explicit Sonic would duplicate speed handling
    protected override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink {
        val processors = listOf<AudioProcessor>(loudness) + extraProcessors +
            listOfNotNull(outputAccounting?.boundary)
        val builder = DefaultAudioSink.Builder(context)
            .setAudioProcessors(processors.toTypedArray())
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioOutputPlaybackParameters(enableAudioTrackPlaybackParams)
        outputAccounting?.let { accounting ->
            builder.setAudioOutputProvider(accounting.wrapProvider(AudioTrackAudioOutputProvider.Builder(context).build()))
        }
        val sink = builder.build()
        return outputAccounting?.wrapSink(sink) ?: sink
    }
}
