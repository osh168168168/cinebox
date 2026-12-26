package com.cinebox.tv.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * 固定增益 + 软限幅的 PCM 音频处理器。
 *
 * 增益由设置页实时提供；1.0x 是原始音量，不做任何逐样本改写。
 * 只处理 16-bit PCM，其他格式直接透传。
 */
class GainAudioProcessor(private val gainProvider: () -> Float) : AudioProcessor {
    private var outputBuffer: ByteBuffer = ByteBuffer.allocate(0)
    private var pendingGain = 1f

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        pendingGain = AudioGain.clamp(gainProvider())
        return inputAudioFormat
    }

    override fun isActive(): Boolean = true

    override fun queueInput(inputBuffer: ByteBuffer) {
        val gain = AudioGain.clamp(gainProvider())
        // 1.0x 是原始音量：直接透传 PCM，不逐样本运算，也不改变音频格式。
        if (gain <= 1.0001f) {
            output.put(inputBuffer)
            output.flip()
            return
        }
        val remaining = inputBuffer.remaining()
        if (outputBuffer.capacity() < remaining) {
            outputBuffer = ByteBuffer.allocate(remaining)
        }
        val sampleCount = remaining / 2
        repeat(sampleCount) {
            val pcm = inputBuffer.short()
            val amplified = pcm.toFloat() * gain
            // 软限幅：超过 0.95 后用 tanh 曲线压缩，避免硬削波产生刺耳爆音。
            val limited = if (kotlin.math.abs(amplified) > 0.95f * Short.MAX_VALUE) {
                val normalized = amplified / Short.MAX_VALUE
                (kotlin.math.tanh(normalized) * Short.MAX_VALUE).toFloat()
            } else {
                amplified
            }
            outputBuffer.putShort(
                min(Short.MAX_VALUE.toFloat(), max(-Short.MAX_VALUE.toFloat(), limited))
                    .toInt().toShort()
            )
        }
        outputBuffer.flip()
    }

    override fun getOutput(): ByteBuffer = outputBuffer

    override fun endOfStream() {}

    override fun flush() {
        outputBuffer.clear()
        pendingGain = AudioGain.DEFAULT_GAIN
    }

    override fun reset() {
        outputBuffer.clear()
        pendingGain = AudioGain.DEFAULT_GAIN
    }
}
