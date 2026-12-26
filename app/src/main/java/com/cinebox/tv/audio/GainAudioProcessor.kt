package com.cinebox.tv.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * 固定增益 + 软限幅的 PCM16 音频处理器。
 *
 * 为什么不用响度归一化：不同源的响度差异大，实时 EBU R128/峰值归一化在电视盒子上
 * 兼容性与性能都不稳定，还可能把正常源反复推拉。这里采用更可控的方案：
 *  - 按用户设定的倍数做线性增益（1.0x ~ 3.0x）；
 *  - 超过 0.9 归一化幅度后用平滑曲线饱和到 ±1，拐点导数连续，避免硬削波的毛刺和破音；
 *  - 只处理 16bit PCM；其它格式直接抛 UnhandledAudioFormatException，由 ExoPlayer 跳过本处理器，
 *    保证不影响正常出声。
 */
class GainAudioProcessor(
    private val gainProvider: () -> Float
) : AudioProcessor {

    private var output: ByteBuffer = ByteBuffer.allocate(0)
    private var active = false
    private var endOfStream = false

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT ||
            inputAudioFormat.sampleRate <= 0 ||
            inputAudioFormat.channelCount <= 0
        ) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        active = true
        return inputAudioFormat
    }

    override fun isActive(): Boolean = active

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        // 正常情况下 sink 会在再次 queueInput 前取空上一帧；若仍有剩余，先压缩保留，
        // 容量不足则扩容，避免覆盖尚未消费的字节。
        if (output.hasRemaining()) output.compact()
        if (output.capacity() < output.position() + remaining) {
            val grown = ByteBuffer.allocate(output.position() + remaining)
            output.flip()
            grown.put(output)
            output = grown
        }

        val gain = AudioGain.clamp(gainProvider())
        val sampleCount = remaining / 2
        for (i in 0 until sampleCount) {
            val pcm = inputBuffer.getShort().toInt()
            val amplified = pcm / 32768f * gain
            val limited = softLimit(amplified)
            output.putShort((limited * 32767f).toInt().toShort())
        }
        output.flip()
    }

    override fun queueEndOfStream() {
        endOfStream = true
    }

    override fun getOutput(): ByteBuffer = output

    override fun isEnded(): Boolean = endOfStream && !output.hasRemaining()

    override fun flush() {
        endOfStream = false
        output = ByteBuffer.allocate(0)
    }

    override fun reset() {
        active = false
        endOfStream = false
        output = ByteBuffer.allocate(0)
    }

    /**
     * 软限幅：|x| <= KNEE 时原样保留（不压缩正常音量）；超过 KNEE 后平滑趋近 ±1。
     * t/(1+t) 在 t=0 处导数为 1，与线性段无缝衔接。
     */
    private fun softLimit(x: Float): Float {
        val ax = abs(x)
        if (ax <= KNEE) return x
        val t = (ax - KNEE) / (1f - KNEE)
        val saturated = KNEE + (1f - KNEE) * (t / (1f + t))
        return if (x < 0f) -saturated else saturated
    }

    private companion object {
        const val KNEE = 0.9f
    }
}
