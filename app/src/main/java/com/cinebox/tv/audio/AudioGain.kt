package com.cinebox.tv.audio

/** 音量增强的可调范围与默认值（固定增益 + 软限幅方案，不做响度归一化） */
object AudioGain {
    /** 最小增益：1.0x 即原始音量，不放大 */
    const val MIN_GAIN = 1.0f

    /** 最大增益：3.0x，配合软限幅保护，避免推到爆音/破音 */
    const val MAX_GAIN = 3.0f

    /** 默认增益：1.0x 即原始音量，不做自动放大，避免杂音/破音 */
    const val DEFAULT_GAIN = 1.0f

    /** 滑块步进：0.1x */
    const val STEP = 0.1f

    /** SeekBar 最大进度（(MAX-MIN)/STEP） */
    const val SEEK_MAX = ((MAX_GAIN - MIN_GAIN) / STEP).toInt()

    fun clamp(value: Float): Float = value.coerceIn(MIN_GAIN, MAX_GAIN)

    fun progressOf(gain: Float): Int =
        ((clamp(gain) - MIN_GAIN) / STEP).toInt().coerceIn(0, SEEK_MAX)

    fun gainOf(progress: Int): Float =
        clamp(MIN_GAIN + progress.coerceIn(0, SEEK_MAX) * STEP)
}
