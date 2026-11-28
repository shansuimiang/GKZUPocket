package com.zzupocket.app.data.gdkm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 用**真实抓下来的页面**（2026-11-28，账号 20260000001）验证课表解析。
 *
 * 这份 fixture 是新版正方（assets_newL / qz-weeklyTable）模板 —— 老解析器完全
 * 认不出来（没有 kbtable、没有 kbcontent），所以必须留一份真实样本做回归。
 */
class QzTimetableParserTest {

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResourceAsStream("gdkm/$name")!!.readBytes().toString(Charsets.UTF_8)

    @Test
    fun `真实课表页能解析出课程`() {
        val html = fixture("timetable-2026-2027-1.html")
        assertTrue("fixture 里应该有 qz-weeklyTable", QzTimetableParser.looksLike(html))

        val result = XskbParser.parse(html)

        println("== 学期: ${result.termName}  学年: ${result.schoolYear}  最大周: ${result.maxWeek}")
        println("== 课程数: ${result.courses.size}")
        result.courses
            .sortedWith(compareBy({ it.weekday }, { it.startUnit }))
            .forEach {
                println(
                    "   周${it.weekday} ${it.startUnit}-${it.endUnit}节  ${it.name}" +
                        "  老师=${it.teacher}  地点=${it.room}  周=${it.weeks}",
                )
            }

        assertEquals("2026-2027-1", result.termName)
        assertEquals("2026-2027", result.schoolYear)
        assertEquals(19, result.maxWeek)
        assertTrue("课程数应 >= 13，实际 ${result.courses.size}", result.courses.size >= 13)

        val names = result.courses.map { it.name }.toSet()
        listOf("大学英语", "新媒体运营", "体育", "管理学基础").forEach {
            assertTrue("缺少课程「$it」，实际=$names", names.contains(it))
        }

        result.courses.forEach {
            assertTrue("星期越界: ${it.name} ${it.weekday}", it.weekday in 1..7)
            assertTrue("节次越界: ${it.name} ${it.startUnit}-${it.endUnit}", it.startUnit in 1..12 && it.endUnit in it.startUnit..12)
            assertTrue("周次为空: ${it.name}", it.weeks.isNotEmpty())
            assertTrue("周次越界: ${it.name} ${it.weeks}", it.weeks.all { w -> w in 1..25 })
            assertTrue("教师/教室都没解析出来: ${it.name}", !it.teacher.isNullOrBlank() || !it.room.isNullOrBlank())
        }

        // 细节核对：老师:教师甲;时间:4,11-18周[1-4节];地点:教学楼(教401)
        val xmt = result.courses.filter { it.name == "新媒体运营" }
        assertTrue(xmt.isNotEmpty())
        val one = xmt.first { it.startUnit == 1 && it.endUnit == 4 }
        assertEquals("教师甲", one.teacher)
        assertEquals("教401", one.room)
        assertTrue("周次应含 4 与 11..18，实际 ${one.weeks}", one.weeks.contains(4) && one.weeks.containsAll((11..18).toList()))
    }
}
