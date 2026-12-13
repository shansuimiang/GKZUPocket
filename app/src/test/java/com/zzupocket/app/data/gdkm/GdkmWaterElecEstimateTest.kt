package com.zzupocket.app.data.gdkm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 近 7 天日均和预计可用天数（离线，不访问真实学生数据）。 */
class GdkmWaterElecEstimateTest {

    @Test
    fun `七天记录求日均并向下估算天数`() {
        val result = GdkmWaterElecClient.estimate(
            balance = 35.0,
            days = (1..7).map { day("2026-12-%02d".format(it), 2.0) },
        )

        assertEquals(7, result.week.size)
        assertEquals(2.0, result.dailyAverage!!, 0.0001)
        assertEquals(17, result.estimatedDays)
    }

    @Test
    fun `超过七天只取按日期排序后的最后七条`() {
        val days = (1..10).map { day("2026-12-%02d".format(it), it.toDouble()) }.reversed()
        val result = GdkmWaterElecClient.estimate(balance = 70.0, days = days)

        assertEquals((4..10).map { "2026-12-%02d".format(it) }, result.week.map { it.date })
        assertEquals(7.0, result.dailyAverage!!, 0.0001)
        assertEquals(10, result.estimatedDays)
    }

    @Test
    fun `不足七天按实际记录数计算`() {
        val result = GdkmWaterElecClient.estimate(
            balance = 20.0,
            days = listOf(
                day("2026-12-01", 2.0),
                day("2026-12-02", 4.0),
                day("2026-12-03", 6.0),
            ),
        )

        assertEquals(3, result.week.size)
        assertEquals(4.0, result.dailyAverage!!, 0.0001)
        assertEquals(5, result.estimatedDays)
    }

    @Test
    fun `没有记录时不给日均和预计天数`() {
        val result = GdkmWaterElecClient.estimate(balance = 20.0, days = emptyList())

        assertNull(result.dailyAverage)
        assertNull(result.estimatedDays)
    }

    @Test
    fun `日均为零时不给虚假预计天数`() {
        val result = GdkmWaterElecClient.estimate(
            balance = 20.0,
            days = listOf(day("2026-12-01", 0.0), day("2026-12-02", 0.0)),
        )

        assertEquals(0.0, result.dailyAverage!!, 0.0001)
        assertNull(result.estimatedDays)
    }

    private fun day(date: String, use: Double) =
        GdkmWaterElecClient.DayUse(date = date, weekday = "", use = use)
}
