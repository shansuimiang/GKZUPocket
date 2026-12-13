package com.zzupocket.app.data.gdkm

import com.zzupocket.app.data.gdkm.academic.AcademicFeature
import com.zzupocket.app.data.gdkm.academic.AcademicParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AcademicParserTest {

    @Test
    fun `exam json accepts numeric code and removes internal ids`() {
        val result = AcademicParser.parseJson(
            """
            {"code":0,"msg":"","count":1,"data":[{
              "kw0410id":"private-id","kskcmc":"高等数学","kssj":"2026-12-20 09:00",
              "js_mc":"A201","zwh":"18"
            }]}
            """.trimIndent(),
            AcademicFeature.EXAM_PLAN,
        )
        assertEquals(1, result.count)
        assertEquals("高等数学", result.records.single().title)
        assertTrue(result.records.single().fields.contains("考场" to "A201"))
        assertFalse(result.records.single().fields.any { it.first.contains("id", true) })
    }

    @Test
    fun `string zero code and empty list are successful empty result`() {
        val result = AcademicParser.parseJson(
            """{"code":"0","msg":"0","count":0,"data":[]}""",
            AcademicFeature.STATUS_CHANGES,
        )
        assertEquals(0, result.count)
        assertTrue(result.records.isEmpty())
    }

    @Test
    fun `academic progress parses div grid instead of requiring table`() {
        val result = AcademicParser.parseHtml(
            """
            <div class="total-list">
              <div class="list-header-tr">
                <div class="header-th-cell">课程体系</div>
                <div class="header-th-cell">要求学分</div>
                <div class="header-th-cell">已修学分</div>
                <div class="header-th-cell">还需学分</div>
              </div>
              <div class="list-tr">
                <div class="list-td-cell">公共必修课</div>
                <div class="list-td-cell">32</div>
                <div class="list-td-cell">28</div>
                <div class="list-td-cell">4</div>
              </div>
            </div>
            """.trimIndent(),
            AcademicFeature.ACADEMIC_PROGRESS,
        )
        assertEquals("公共必修课", result.records.single().title)
        assertEquals("已修学分" to "28", result.records.single().fields[1])
    }

    @Test
    fun `calendar renders native records from html table`() {
        val result = AcademicParser.parseHtml(
            """
            <table>
              <tr><th>周次</th><th>星期一</th><th>星期二</th></tr>
              <tr><td>第1周</td><td>09月01日</td><td>09月02日</td></tr>
            </table>
            """.trimIndent(),
            AcademicFeature.TEACHING_CALENDAR,
        )
        assertEquals("第1周", result.records.single().title)
        assertEquals("星期二" to "09月02日", result.records.single().fields.last())
    }

    @Test
    fun `empty classroom matrix uses trailing metadata and blank slot`() {
        val result = AcademicParser.parseEmptyClassrooms(
            """
            [
              [{"djdymc":"第一大节"}],1,7,["一","星期一"],
              [
                ["A101",null,"room-id","(50/50)","多媒体"],
                ["A102","<iconpark-icon name='shangke'></iconpark-icon>","room-id-2","(40/40)","多媒体"]
              ],
              1,[],"1"
            ]
            """.trimIndent(),
        )
        assertEquals("A101", result.rooms.single().name)
        assertEquals(1, result.occupiedCount)
    }

    @Test
    fun `empty options read hidden defaults`() {
        val options = AcademicParser.parseEmptyOptions(
            """
            <input name="xnxqh" value="2026-2027-1">
            <input name="kbjcmsid" value="period-mode">
            """.trimIndent(),
        )
        assertEquals("2026-2027-1", options.termId)
        assertEquals("period-mode", options.periodModeId)
    }
}
