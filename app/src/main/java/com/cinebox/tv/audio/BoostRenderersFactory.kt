package com.cinebox.tv.audio

import android.content.Context
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink

/**
 * 在默认渲染工厂基础上注入 [GainAudioProcessor]。
 *
 * media3 1.1.1 的 `DefaultRenderersFactory` 没有公开的 setAudioProcessors，
 * 因此覆盖受保护的 buildAudioSink，用 DefaultAudioSink.Builder 挂上增益处理器。
 * 未额外开启 float/offload，与当前 `DefaultRenderersFactory(context)` 的默认行为一致，
 * 避免在电视盒子上引入额外的音频通路兼容问题。
 */
class BoostRenderersFactory(
    context: Context,
    private val gainProcessor: GainAudioProcessor
) : DefaultRenderersFactory(context) {

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioOffload: Boolean,
        enableAudioFloatOutput: Boolean
    ): AudioSink {
        return DefaultAudioSink.Builder(context)
            .setAudioProcessors(arrayOf(gainProcessor))
            .build()
    }
}
