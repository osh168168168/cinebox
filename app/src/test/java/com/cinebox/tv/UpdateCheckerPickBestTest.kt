package com.cinebox.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 清单源取最大值的口径：
 * 任何一个源返回旧版本都不能挡住别的源报出的新版本（1.8.1 的致命坑就在"第一个成功就停"）。
 */
class UpdateCheckerPickBestTest {

    private fun info(code: Int, name: String = "1.8.$code", apk: String = "https://x/$code.apk") =
        UpdateChecker.Info(code, name, apk, "")

    @Test
    fun `旧版本源不会挡住新版本源`() {
        val cdnOld = "CDN快照" to info(21, "1.8.0")
        val jsdelivrNew = "jsdelivr" to info(23, "1.8.2")
        val picked = UpdateChecker.pickBest(listOf(cdnOld, jsdelivrNew), null)
        assertEquals("jsdelivr", picked?.first)
        assertEquals(23, picked?.second?.versionCode)
    }

    @Test
    fun `先拿到旧版本再拿到新版本要换成新的`() {
        val first = UpdateChecker.pickBest(listOf("CDN快照" to info(21)), null)
        val second = UpdateChecker.pickBest(listOf("raw.github" to info(23)), listOf(first!!))
        assertEquals("raw.github", second?.first)
        assertEquals(23, second?.second?.versionCode)
    }

    @Test
    fun `先拿到新版本再遇到旧版本要保持新的`() {
        val first = UpdateChecker.pickBest(listOf("jsdelivr" to info(23)), null)
        val second = UpdateChecker.pickBest(listOf("CDN快照" to info(17)), listOf(first!!))
        assertEquals("jsdelivr", second?.first)
        assertEquals(23, second?.second?.versionCode)
    }

    @Test
    fun `全部源都失败时返回 null`() {
        assertNull(UpdateChecker.pickBest(emptyList(), null))
    }

    @Test
    fun `apk 为空的清单不算成功`() {
        val emptyApk = "gh-proxy" to info(23, apk = "")
        assertNull(UpdateChecker.pickBest(listOf(emptyApk), null))
    }

    @Test
    fun `版本号相同时保留先出现的源`() {
        val a = "jsdelivr" to info(23)
        val b = "gh-proxy" to info(23)
        assertEquals("jsdelivr", UpdateChecker.pickBest(listOf(a, b), null)?.first)
    }
}
