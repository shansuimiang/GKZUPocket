package com.zzupocket.app.data.gdkm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 「今天是第几周」的解析。
 *
 * 用真机抓下来的主框架页（104 KB）当 fixture：`headerShowTime` 里就是学校自己的口径。
 * 这条链路以前是空的 —— 课表页只有 1..30 周的下拉，没有"现在第几周"，
 * 于是 App 一直显示「第 1 周」而学校已经是第 13 周。
 */
class GdkmCurrentWeekTest {

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("gdkm/$name")) {
            "找不到测试资源 gdkm/$name"
        }.use { it.readBytes().toString(Charsets.UTF_8) }

    @Test
    fun mainFrame_givesSchoolWeekAndTerm() {
        val week = GdkmScheduleClient.parseCurrentWeek(fixture("main-frame.html"))
        checkNotNull(week) { "真实主框架页里应该能读到第几周" }
        assertEquals(13, week.week)
        assertEquals("2026-2027-1", week.term)
    }

    @Test
    fun weekWithoutTerm_stillParsed() {
        val week = GdkmScheduleClient.parseCurrentWeek("<span>第 7 周</span>")
        assertEquals(7, week?.week)
        assertNull(week?.term)
    }

    @Test
    fun termForm_isPreferred() {
        // 页面里同时有日历弹层的「第3周」时，必须认带学期的那一处
        val html = "<div>第3周</div><span id=\"headerShowTime\">2026-2027-1 第13周</span>"
        assertEquals(13, GdkmScheduleClient.parseCurrentWeek(html)?.week)
    }

    @Test
    fun noWeek_returnsNull() {
        assertNull(GdkmScheduleClient.parseCurrentWeek("<html><body>请重新登录</body></html>"))
    }

    @Test
    fun absurdWeek_rejected() {
        assertNull(GdkmScheduleClient.parseCurrentWeek("第 99 周"))
    }
}
