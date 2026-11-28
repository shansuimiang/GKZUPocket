package com.zzupocket.app.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 作息表必须跟学校教务系统课表页左列逐字一致，否则网格行数、时刻、组件都在骗人。
 *
 * 学校口径：6 个大节，每大节 2 个小节，共 12 小节。
 */
class DefaultPeriodsTest {

    @Test
    fun 作息表是六行大节() {
        val periods = defaultPeriods()
        assertEquals(BIG_SECTION_COUNT, periods.size)
        assertEquals(listOf(1, 2, 3, 4, 5, 6), periods.map { it.indexNo })
        assertEquals(
            listOf("第一大节", "第二大节", "第三大节", "第四大节", "第五大节", "第六大节"),
            periods.map { it.nameZh },
        )
    }

    @Test
    fun 每个大节的时刻与教务页一致() {
        val clock = defaultPeriods().map { it.startText to it.endText }
        assertEquals(
            listOf(
                "08:30" to "10:00",
                "10:20" to "11:50",
                "14:00" to "15:20",
                "15:30" to "16:50",
                "18:30" to "19:50",
                "20:00" to "21:20",
            ),
            clock,
        )
    }

    @Test
    fun 大节按上午下午晚上分组() {
        assertEquals(
            listOf("MORNING", "MORNING", "AFTERNOON", "AFTERNOON", "EVENING", "EVENING"),
            defaultPeriods().map { it.dayPart },
        )
    }

    @Test
    fun 小节号折算成大节号() {
        // 1-2 → 1、3-4 → 2、5-6 → 3、7-8 → 4、9-10 → 5、11-12 → 6
        assertEquals(
            listOf(1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6),
            (1..SMALL_SECTION_COUNT).map { bigSectionOf(it) },
        )
        assertEquals(0, bigSectionOf(0))
        assertEquals(0, bigSectionOf(-3))
        // 越界的小节号仍然收在大节范围内，不能画出 7 行
        assertEquals(BIG_SECTION_COUNT, bigSectionOf(99))
    }

    @Test
    fun 两个大节的课折算后跨两行() {
        // 教务写 [1-4节] = 第 1、2 大节
        assertEquals(1 to 2, bigSectionOf(1) to bigSectionOf(4))
        // 教务写 [11-12节] = 第 6 大节
        assertEquals(6 to 6, bigSectionOf(11) to bigSectionOf(12))
    }
}
