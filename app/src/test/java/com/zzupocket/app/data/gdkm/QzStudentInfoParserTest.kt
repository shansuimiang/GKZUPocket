package com.zzupocket.app.data.gdkm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 学籍卡片（`/jsxsd/grxx/xsxx`）解析测试，fixture 是 2026-11-28 真实页面。
 *
 * 页面是 `label.layui-form-label` + `input[value]` 结构；老代码按 `tr/td`
 * 配对，在这套页面上抽不到任何字段。
 */
class QzStudentInfoParserTest {

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResourceAsStream("gdkm/$name")!!
            .bufferedReader(Charsets.UTF_8).use { it.readText() }

    @Test
    fun `真实学籍卡片能解析出字段`() {
        val html = fixture("studentinfo-2026.html")
        assertTrue("应识别为学籍卡片页", QzStudentInfoParser.looksLike(html))

        val fields = QzStudentInfoParser.parse(html)
        println("== 字段数：${fields.size}")
        fields.forEach { (k, v) -> println("   $k = $v") }

        val map = fields.toMap()
        assertTrue("字段太少，解析可能失败：${fields.size}", fields.size >= 10)
        assertEquals("张三", map["姓名"])
        assertEquals("男", map["性别"])
        assertEquals("餐旅学院", map["院系"])
        assertEquals("酒店管理与数字化运营", map["专业"])
        assertEquals("26酒店管理与数字化运营1", map["班级"])
        assertEquals("20260000001", map["学号"])
    }

    @Test
    fun `页面不变时字段不重复`() {
        val fields = QzStudentInfoParser.parse(fixture("studentinfo-2026.html"))
        assertEquals("字段名应互不重复", fields.size, fields.distinctBy { it.first }.size)
    }
}
