package com.zzupocket.app.ui.widget

import com.zzupocket.app.ui.widget.WidgetSchedule.WidgetSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 时段划分的边界回归。
 *
 * 这里锁的是用户那句原话的分界线：
 *  · 22:00 ～ 12:00 → 上午；· 12:00 ～ 17:00 → 下午；· 17:00 ～ 22:00 → 晚上。
 * 边界上差一分钟，用户看到的就是"中午十二点的课跑到上午去了"。
 */
class WidgetSlotTest {

    private fun at(hour: Int, minute: Int = 0) = WidgetSlot.at(hour * 60 + minute)

    @Test
    fun morningCoversEarlyHours() {
        assertEquals(WidgetSlot.MORNING, at(0))
        assertEquals(WidgetSlot.MORNING, at(6, 30))
        assertEquals(WidgetSlot.MORNING, at(8, 0))
        assertEquals(WidgetSlot.MORNING, at(11, 59))
    }

    @Test
    fun noonIsTheAfternoonBoundary() {
        // 12:00 整点算下午（上午到 11:59:59 结束）
        assertEquals(WidgetSlot.AFTERNOON, at(12, 0))
        assertEquals(WidgetSlot.AFTERNOON, at(14, 0))
        assertEquals(WidgetSlot.AFTERNOON, at(16, 59))
    }

    @Test
    fun eveningStartsAtSeventeen() {
        assertEquals(WidgetSlot.EVENING, at(17, 0))
        assertEquals(WidgetSlot.EVENING, at(19, 30))
        assertEquals(WidgetSlot.EVENING, at(21, 59))
    }

    @Test
    fun lateNightRollsBackToMorning() {
        // 22:00 之后看的是"明天上午"，所以时段回到 MORNING
        assertEquals(WidgetSlot.MORNING, at(22, 0))
        assertEquals(WidgetSlot.MORNING, at(23, 30))
        assertTrue(WidgetSlot.rollsOver(22 * 60))
        assertTrue(WidgetSlot.rollsOver(23 * 60 + 59))
        assertFalse(WidgetSlot.rollsOver(21 * 60 + 59))
        assertFalse(WidgetSlot.rollsOver(12 * 60))
    }

    @Test
    fun coursesBelongToSlotByStartTime() {
        val morning = WidgetCourse(
            code = "1", name = "早八", place = "教401",
            startMin = 8 * 60, endMin = 9 * 60 + 40, startUnit = 1, endUnit = 2,
        )
        val noon = morning.copy(name = "中午", startMin = 12 * 60, endMin = 13 * 60)
        val dusk = morning.copy(name = "傍晚", startMin = 17 * 60, endMin = 18 * 60)

        assertTrue(WidgetSchedule.inSlot(morning, WidgetSlot.MORNING))
        assertFalse(WidgetSchedule.inSlot(morning, WidgetSlot.AFTERNOON))
        // 12:00 开课算下午
        assertTrue(WidgetSchedule.inSlot(noon, WidgetSlot.AFTERNOON))
        assertFalse(WidgetSchedule.inSlot(noon, WidgetSlot.MORNING))
        // 17:00 开课算晚上
        assertTrue(WidgetSchedule.inSlot(dusk, WidgetSlot.EVENING))

        assertEquals(
            listOf("早八"),
            WidgetSchedule.coursesInSlot(listOf(morning, noon, dusk), WidgetSlot.MORNING).map { it.name },
        )
    }

    @Test
    fun slotWeekLabelReadsNaturally() {
        assertEquals("第 13 周 · 上午", WidgetSchedule.slotWeekLabel(13, WidgetSlot.MORNING))
        assertEquals("第 13 周 · 晚上", WidgetSchedule.slotWeekLabel(13, WidgetSlot.EVENING))
        // 没有周次时只写时段，不要出现「第 0 周」
        assertEquals("下午", WidgetSchedule.slotWeekLabel(null, WidgetSlot.AFTERNOON))
        assertEquals("第 3 周", WidgetSchedule.slotWeekLabel(3, null))
    }

    @Test
    fun keyRoundTrips() {
        WidgetSlot.entries.forEach { slot ->
            assertEquals(slot, WidgetSlot.ofKey(slot.key))
        }
        assertEquals(null, WidgetSlot.ofKey("nope"))
    }

    @Test
    fun chooseSlotKeepsCurrentWhenItStillHasClass() {
        // 15:00（下午），下午 14:00-15:35 这节课还没上完 → 留在下午
        val afternoonClass = course("下午课", 14 * 60, 15 * 60 + 35)
        assertEquals(
            WidgetSlot.AFTERNOON,
            WidgetSchedule.chooseSlot(WidgetSlot.AFTERNOON, listOf(afternoonClass), 15 * 60),
        )
    }

    @Test
    fun chooseSlotAdvancesWhenCurrentSlotIsDone() {
        // 16:50，下午的课都上完了，18:30 还有一节 → 顺到晚上（否则会显示"无课程"）
        val morning = course("早八", 8 * 60, 9 * 60 + 40)
        val afternoon = course("下午课", 14 * 60, 15 * 60 + 35)
        val evening = course("晚课", 18 * 60 + 30, 19 * 60 + 50)
        assertEquals(
            WidgetSlot.EVENING,
            WidgetSchedule.chooseSlot(
                WidgetSlot.AFTERNOON,
                listOf(morning, afternoon, evening),
                16 * 60 + 50,
            ),
        )
    }

    @Test
    fun chooseSlotFallsBackToStartWhenDayIsEmpty() {
        assertEquals(
            WidgetSlot.AFTERNOON,
            WidgetSchedule.chooseSlot(WidgetSlot.AFTERNOON, emptyList(), 13 * 60),
        )
        // 只剩今天上午的课（已上完），下午没有任何课 → 不越界回上午
        val morningOnly = course("早八", 8 * 60, 9 * 60 + 40)
        assertEquals(
            WidgetSlot.AFTERNOON,
            WidgetSchedule.chooseSlot(WidgetSlot.AFTERNOON, listOf(morningOnly), 13 * 60),
        )
    }

    private fun course(name: String, startMin: Int, endMin: Int) = WidgetCourse(
        code = name, name = name, place = "教401",
        startMin = startMin, endMin = endMin, startUnit = 1, endUnit = 2,
    )
}
