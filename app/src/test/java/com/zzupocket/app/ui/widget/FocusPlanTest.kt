package com.zzupocket.app.ui.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「今日课程」组件的判定回归。
 *
 * 用户给的样子是"左边正在上哪一节 + 还剩多久，右边今天全部课"，
 * 所以这里锁四件事：
 *  · 正在上课 / 下一节 / 今天上完了 三种胶囊文案；
 *  · 剩余时间是"还剩"还是"还有…上课"不能写反；
 *  · 点组件切到某节之后，左栏和右栏高亮都跟着那个人走（不是回到"现在"）；
 *  · 空课表 / 没同步过课表 两种"没内容"要分开。
 */
class FocusPlanTest {

    private fun at(hour: Int, minute: Int = 0) = hour * 60 + minute

    private fun course(name: String, startMin: Int, endMin: Int, place: String = "教401") =
        WidgetCourse(
            code = name,
            name = name,
            place = place,
            startMin = startMin,
            endMin = endMin,
            startUnit = 1,
            endUnit = 2,
        )

    /** 08:30-10:00 大学英语 / 14:00-15:35 马克思主义 */
    private val english = course("大学英语", at(8, 30), at(10, 0), "第二公共教学C317")
    private val marx = course("马克思主义", at(14, 0), at(15, 35), "实训楼B-302")
    private val day = listOf(english, marx)

    private fun plan(nowMin: Int, courses: List<WidgetCourse> = day, selectedIndex: Int = -1) =
        WidgetSchedule.focusPlan(
            hasSchedule = true,
            week = 13,
            courses = courses,
            nowMin = nowMin,
            selectedIndex = selectedIndex,
            headerText = "今天",
            weekLabelOverride = WidgetSchedule.weekLabel(13),
        )

    @Test
    fun onAirShowsRemainingMinutes() {
        // 08:40，大学英语正在上（08:30-10:00）
        val p = plan(at(8, 40))
        assertEquals("正在上课", p.chipText)
        assertTrue(p.chipActive)
        assertEquals("大学英语", p.courseName)
        assertEquals("第二公共教学C317", p.place)
        assertEquals("还剩 80 分钟", p.remainText)
        // 10/90 ≈ 11%
        assertEquals(11, p.progressPercent)
        assertEquals("第 13 周", p.weekText)
        assertEquals("今天", p.headerText)
    }

    @Test
    fun betweenClassesPointsAtTheNextOne() {
        // 10:30 课间，下一节 14:00
        val p = plan(at(10, 30))
        assertEquals("下一节 14:00", p.chipText)
        assertFalse(p.chipActive)
        assertEquals("马克思主义", p.courseName)
        assertEquals("还有 210 分钟上课", p.remainText)
        assertEquals(0, p.progressPercent)
    }

    @Test
    fun afterLastClassSaysFinished() {
        // 16:00，两节都上完了
        val p = plan(at(16, 0))
        assertEquals("今日已结束", p.chipText)
        assertFalse(p.chipActive)
        // 没有"现在"可跟时就停在这一天最后一节上
        assertEquals("马克思主义", p.courseName)
        assertEquals("已下课", p.remainText)
        assertEquals(100, p.progressPercent)
    }

    @Test
    fun tappingCyclesToAnotherCourse() {
        // 08:40 正在上第一节，但用户点了一下 → 看第二节
        val p = plan(at(8, 40), selectedIndex = 1)
        assertEquals("马克思主义", p.courseName)
        assertEquals("还有 320 分钟上课", p.remainText)
        assertEquals(0, p.progressPercent)
        // 胶囊仍然描述"此刻在不在上课"，不跟着选中项变 —— 否则点一下就说自己在未来的课上
        assertEquals("正在上课", p.chipText)
        assertTrue(p.chipActive)
        // 右栏高亮跟着选中项走
        assertEquals(listOf("大学英语", "马克思主义"), p.rows.map { it.name })
        assertEquals(listOf(false, true), p.rows.map { it.isNow })
    }

    @Test
    fun selectionOutOfRangeFallsBackToNow() {
        val p = plan(at(8, 40), selectedIndex = 9)
        assertEquals("大学英语", p.courseName)
        assertEquals(listOf(true, false), p.rows.map { it.isNow })
    }

    @Test
    fun emptyDayIsNotTheSameAsNotSynced() {
        val empty = plan(at(9, 0), courses = emptyList())
        assertFalse(empty.hasOverlay)
        assertEquals("今天没课", empty.chipText)
        assertEquals("0 节", empty.countText)
        assertTrue(empty.rows.isEmpty())
        assertEquals("无课程", empty.emptyText)

        // 还没同步过课表：整块盖一层说明，不能写「无课程」骗人
        val notSynced = WidgetSchedule.focusPlan(
            hasSchedule = false,
            week = null,
            courses = emptyList(),
            nowMin = at(9, 0),
        )
        assertTrue(notSynced.hasOverlay)
        assertEquals("还没有课表数据", notSynced.overlayTitle)
    }

    @Test
    fun countAndRowTimesCoverTheWholeDay() {
        val p = plan(at(8, 40))
        assertEquals("2 节", p.countText)
        assertEquals(listOf("08:30", "14:00"), p.rows.map { it.timeText })
    }

    @Test
    fun hiddenPlaceIsNotPrinted() {
        // 设置里关掉地点时，左栏那行地点要让出来（不能留一行空白）
        val p = plan(at(8, 40), courses = listOf(english.copy(hidePlace = true), marx))
        assertEquals("", p.place)
    }
}
