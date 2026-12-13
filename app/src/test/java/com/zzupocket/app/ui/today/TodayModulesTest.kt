package com.zzupocket.app.ui.today

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 首页模块自定义的解析规则 */
class TodayModulesTest {

    @Test
    fun `无自定义时按默认顺序全可见`() {
        val layout = TodayModules.resolved(emptyList(), emptySet())
        assertEquals(TodayModules.DEFAULT_ORDER, layout.map { it.first })
        assertTrue(layout.all { it.second })
    }

    @Test
    fun `时间轴恒在最前且不可隐藏`() {
        // 用户把时间轴调到最后、并尝试隐藏它
        val layout = TodayModules.resolved(
            listOf(
                TodayModules.TODAY_MODULE_SCHEDULE,
                TodayModules.TODAY_MODULE_GRADES,
                TodayModules.TODAY_MODULE_TIMELINE,
            ),
            setOf(TodayModules.TODAY_MODULE_TIMELINE),
        )
        assertEquals(TodayModules.TODAY_MODULE_TIMELINE, layout.first().first)
        assertTrue(layout.first().second) // 依旧可见
    }

    @Test
    fun `隐藏的模块不再渲染`() {
        val layout = TodayModules.resolved(
            emptyList(),
            setOf(TodayModules.TODAY_MODULE_GRADES, TodayModules.TODAY_MODULE_LIBRARY),
        )
        val visibleIds = layout.filter { it.second }.map { it.first }
        assertFalse(TodayModules.TODAY_MODULE_GRADES in visibleIds)
        assertFalse(TodayModules.TODAY_MODULE_LIBRARY in visibleIds)
        // 其余模块不受影响
        assertTrue(layout.first { it.first == TodayModules.TODAY_MODULE_SCHEDULE }.second)
    }

    @Test
    fun `未知 id 被丢弃、缺省模块按默认顺序补到末尾`() {
        // 用户表是旧版本存下的：混进了不存在的 id 和已删除的模块（电费/校园卡/空教室），
        // 规则 = 只认现版本的 id + 缺省模块按默认顺序**追加到末尾** + 时间轴钉最前。
        val layout = TodayModules.resolved(
            listOf("ghost", "card", "electricity", "rooms", TodayModules.TODAY_MODULE_LIBRARY),
            emptySet(),
        )
        assertEquals(
            listOf(
                TodayModules.TODAY_MODULE_TIMELINE,
                TodayModules.TODAY_MODULE_LIBRARY,
                TodayModules.TODAY_MODULE_EXPRESS,
                TodayModules.TODAY_MODULE_SCHEDULE,
                TodayModules.TODAY_MODULE_GRADES,
                TodayModules.TODAY_MODULE_WATER_ELEC,
                TodayModules.TODAY_MODULE_NET_REPAIR,
            ),
            layout.map { it.first },
        )
    }

    @Test
    fun `重复 id 去重`() {
        val layout = TodayModules.resolved(
            listOf(TodayModules.TODAY_MODULE_GRADES, TodayModules.TODAY_MODULE_GRADES),
            emptySet(),
        )
        assertEquals(
            layout.map { it.first }.count { it == TodayModules.TODAY_MODULE_GRADES },
            1,
        )
    }
}
