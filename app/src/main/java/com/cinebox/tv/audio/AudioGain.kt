package com.cinebox.tv.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log

/**
 * 轻量 PCM 增益：只在播放器输出后做线性放大/衰减，不做压缩、均衡或降噪。
 * 默认 1.0x，避免放大底噪和爆音。
 */
object AudioGain {
    private const val TAG = "CineBoxAudioGain"
    const val DEFAULT_GAIN = 1.0f
    const val MIN_GAIN = 0.5f
    const val MAX_GAIN = 2.0f

    fun clamp(value: Float): Float = value.coerceIn(MIN_GAIN, MAX_GAIN)

    /** 把 16-bit PCM 按增益缩放并限幅；返回实际写入的字节数。 */
    fun applyToPcm16(data: ByteArray, gain: Float): Int {
        if (gain == 1.0f) return data.size
        val g = clamp(gain)
        var i = 0
        while (i + 1 < data.size) {
            val sample = (data[i].toInt() and 0xff) or (data[i + 1].toInt() shl 8)
            val value = sample.toShort().toInt()
            var scaled = Math.round(value * g)
            if (scaled > Short.MAX_VALUE) scaled = Short.MAX_VALUE.toInt()
            if (scaled < Short.MIN_VALUE) scaled = Short.MIN_VALUE.toInt()
            data[i] = (scaled and 0xff).toByte()
            data[i + 1] = ((scaled shr 8) and 0xff).toByte()
            i += 2
        }
        return data.size
    }

    /** 供需要自建 AudioTrack 的扩展使用；当前 ExoPlayer 不经过这里。 */
    fun createTrack(sampleRate: Int, channelConfig: Int): AudioTrack? = try {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(channelConfig)
            .build()
        AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(AudioTrack.getMinBufferSize(sampleRate, channelConfig, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(8192))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    } catch (t: Throwable) {
        Log.w(TAG, "AudioTrack 创建失败", t)
        null
    }
}
