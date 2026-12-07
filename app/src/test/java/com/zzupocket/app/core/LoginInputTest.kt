package com.zzupocket.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 登录输入体检的回归测试。
 *
 * 这些用例钉住的是**真实踩过的坑**：中文输入法全角状态下打出的数字/字母，
 * 以及超长输入 —— 两者都必须被挡住并给出可操作的解释。
 */
class LoginInputTest {

    @Test
    fun `正常半角密码通过`() {
        assertNull(LoginInput.inspect("Abc123!@#"))
        assertNull(LoginInput.inspect("zzu2026"))
        assertNull(LoginInput.inspect(""))
    }

    @Test
    fun `全角数字被判定为全角问题`() {
        // ２０２６ 是全角数字，屏幕上看和 2026 差不多
        val issue = LoginInput.inspect("２０２６abcd")
        assertTrue(issue is LoginInput.Issue.FullWidth)
        assertTrue("全角问题应当可以一键修好", issue!!.fixableByWidening)
    }

    @Test
    fun `全角字母与全角空格也算全角`() {
        assertTrue(LoginInput.inspect("ａｂｃ") is LoginInput.Issue.FullWidth)
        assertTrue(LoginInput.inspect("abc　def") is LoginInput.Issue.FullWidth)
    }

    @Test
    fun `中文被判定为非 ASCII 且不能靠转半角修好`() {
        val issue = LoginInput.inspect("密码abc")
        assertTrue(issue is LoginInput.Issue.NonAscii)
        assertFalse(issue!!.fixableByWidening)
    }

    @Test
    fun `超过长度上限时报过长`() {
        val issue = LoginInput.inspect("a".repeat(LoginInput.MAX_BYTES + 1))
        assertTrue(issue is LoginInput.Issue.TooLong)
        assertEquals(LoginInput.MAX_BYTES + 1, (issue as LoginInput.Issue.TooLong).bytes)
    }

    @Test
    fun `刚好处在上限内不报错`() {
        assertNull(LoginInput.inspect("a".repeat(LoginInput.MAX_BYTES)))
    }

    @Test
    fun `转半角只动全角字符中文保持原样`() {
        assertEquals("2026abc", LoginInput.toHalfWidth("２０２６ａｂｃ"))
        assertEquals("a b", LoginInput.toHalfWidth("a　b"))            // 全角空格 → 半角空格
        assertEquals("密码2026", LoginInput.toHalfWidth("密码２０２６")) // 中文不动
        assertEquals("Abc123!@#", LoginInput.toHalfWidth("Abc123!@#"))  // 半角原样
    }

    @Test
    fun `转半角后能通过体检`() {
        val fullWidth = "２０２６ａｂｃ"
        assertTrue(LoginInput.inspect(fullWidth) is LoginInput.Issue.FullWidth)
        assertNull(LoginInput.inspect(LoginInput.toHalfWidth(fullWidth)))
    }
}
