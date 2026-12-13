package com.zzupocket.app.data.gdkm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 成绩 JSON 接口（`/jsxsd/kscj/cjcx_list`）解析测试。
 *
 * fixture 说明：
 *  - `grades-empty.json`：2026-11-28 真实账号拿到的响应（新生第一学期还没录成绩）。
 *  - `grades-sample.json`：按 `cjcx_frm` 表头字段手写的两条样例，用来验证字段映射。
 */
class QzGradeParserTest {

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResourceAsStream("gdkm/$name")!!
            .bufferedReader(Charsets.UTF_8).use { it.readText() }

    @Test
    fun `真实空响应不算错误`() {
        val body = fixture("grades-empty.json")
        val outcome = QzGradeParser.parse(body)
        println("== 空响应 code=${outcome.code} count=${outcome.count} hint=${outcome.hint}")
        assertTrue("应识别为 JSON", QzGradeParser.looksLikeJson(body))
        assertEquals(0, outcome.code)
        assertEquals(0, outcome.count)
        assertTrue("空响应不该有成绩", outcome.result.grades.isEmpty())
    }

    @Test
    fun `样例成绩字段映射正确`() {
        val outcome = QzGradeParser.parse(fixture("grades-sample.json"), "2026-2027-1")
        val grades = outcome.result.grades
        assertEquals(2, grades.size)
        assertEquals(2, outcome.count)

        val first = grades[0]
        println("== ${first.courseName} ${first.score} 学分=${first.credit} 绩点=${first.point} 性质=${first.courseType} 考核=${first.examType}")
        assertEquals("新媒体运营", first.courseName)
        assertEquals("88", first.score)
        assertEquals("2026-2027-1", first.term)
        assertEquals("3.0", first.credit)
        assertEquals("3.8", first.point)
        assertEquals("专业核心课", first.courseType)
        assertEquals("考查", first.examType)

        // 等级制成绩：zcjstr 是「优秀」，不能拿裸分 95 覆盖它
        assertEquals("优秀", grades[1].score)
        assertEquals(listOf("2026-2027-1"), outcome.result.terms)
    }

    @Test
    fun `非 JSON 响应会被识别出来`() {
        assertTrue(!QzGradeParser.looksLikeJson("<html><body>login</body></html>"))
        val outcome = QzGradeParser.parse("<html></html>")
        assertEquals(-1, outcome.code)
        assertTrue(outcome.result.grades.isEmpty())
    }

    @Test
    fun `官方GPA汇总兼容字符串和数字`() {
        val body = """
            {
              "code":0, "count":0, "data":[],
              "pjxfjd":3.76, "pjcj":"88.20", "sxzxf":42.5, "sxms":"15",
              "tjsj":"2026-12-11 00:30:00", "pjxfjdts":"以学校统计口径为准"
            }
        """.trimIndent()
        val summary = QzGradeParser.parse(body).summary
        assertEquals("3.76", summary.gpa)
        assertEquals("88.20", summary.average)
        assertEquals("42.5", summary.credits)
        assertEquals("15", summary.courseCount)
        assertEquals("2026-12-11 00:30:00", summary.statisticsAt)
        assertEquals("以学校统计口径为准", summary.note)
        assertTrue(summary.hasMetrics)
    }

    @Test
    fun `没有官方汇总字段时保持空卡状态`() {
        val summary = QzGradeParser.parse(fixture("grades-empty.json")).summary
        assertTrue(!summary.hasMetrics)
        assertEquals(null, summary.gpa)
        assertEquals("统计规则发生改变或未计算时，需重新统计。", summary.note)
    }
}
