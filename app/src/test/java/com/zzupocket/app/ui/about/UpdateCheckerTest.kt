package com.zzupocket.app.ui.about

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 版本号比较：只保证「从 GitHub 读到的 tag 比当前新」这件事判断正确。
 *
 * 真实场景里 tag 会带 `v` 前缀，也可能带 `-beta` 后缀，所以这两点必须过。
 */
class UpdateCheckerTest {

    @Test
    fun parts_ignoresPrefixAndSuffix() {
        assertEquals(listOf(1, 2, 3), UpdateChecker.parts("v1.2.3"))
        assertEquals(listOf(1, 2, 3), UpdateChecker.parts("1.2.3-beta.1"))
        assertEquals(listOf(2, 0), UpdateChecker.parts("V2.0"))
        assertEquals(listOf(0), UpdateChecker.parts("不是版本号"))
    }

    @Test
    fun newer_patchAndMinor() {
        assertTrue(UpdateChecker.isNewer("v1.1.1", "1.1.0"))
        assertTrue(UpdateChecker.isNewer("1.2.0", "1.1.0"))
        assertTrue(UpdateChecker.isNewer("2.0.0", "1.99.99"))
    }

    @Test
    fun sameVersionIsNotNewer() {
        assertFalse(UpdateChecker.isNewer("1.1.0", "1.1.0"))
        assertFalse(UpdateChecker.isNewer("v1.1.0", "1.1.0"))
        assertFalse(UpdateChecker.isNewer("1.1", "1.1.0"))
    }

    @Test
    fun olderTagIsNotNewer() {
        assertFalse(UpdateChecker.isNewer("1.0.9", "1.1.0"))
        assertFalse(UpdateChecker.isNewer("v0.38.3", "1.1.0"))
    }

    @Test
    fun numericNotLexicalComparison() {
        assertTrue(UpdateChecker.isNewer("1.10.0", "1.9.9"))
        assertTrue(UpdateChecker.compareVersions("1.10.0", "1.9.9") > 0)
        assertTrue(UpdateChecker.compareVersions("1.9.9", "1.10.0") < 0)
        assertEquals(0, UpdateChecker.compareVersions("1.1.0", "v1.1.0"))
    }
}
