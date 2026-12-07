package com.zzupocket.app.data.gdkm

import com.zzupocket.app.data.auth.GdkmCasClient
import com.zzupocket.app.ui.gdkm.StudentInfoViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 广东科贸职业学院教务页面解析的回归测试。
 *
 * HTML 样例按正方（jsxsd）通用结构手写；「未登录跳转」样例来自 2026-11 公网实测
 * （jw.gdkm.edu.cn/jsxsd 未认会话时返回 200 + JS 跳回 aic.gdkm.edu.cn/cas_server）。
 */
class GdkmParsersTest {

    // ── 登录页 / 会话失效识别 ─────────────────────────────────────────────

    @Test
    fun `教务未登录的JS跳转页被识别为登录页`() {
        val html = """
            <html><body><script>
            window.location.href='https://aic.gdkm.edu.cn/cas_server/?service=http%3A%2F%2Fjw.gdkm.edu.cn%2Fjsxsd%2F';
            </script></body></html>
        """.trimIndent()
        assertTrue(GdkmScheduleClient.isLoginPage(html))
        assertEquals(
            "https://aic.gdkm.edu.cn/cas_server/?service=http%3A%2F%2Fjw.gdkm.edu.cn%2Fjsxsd%2F",
            GdkmCasClient.loginRedirectTarget(html),
        )
    }

    @Test
    fun `统一认证表单页被识别为登录页`() {
        val html = """<input id="signupInputUserName" /><input id="signupInputPassword" type="password" />
            <input type="submit" name="btn_login" value="登 录" />"""
        assertTrue(GdkmScheduleClient.isLoginPage(html))
    }

    @Test
    fun `正常课表页不会被误判为登录页`() {
        val html = """<table id="kbtable"><tr><td>大学英语<br>实训楼A-101</td></tr></table>"""
        assertFalse(GdkmScheduleClient.isLoginPage(html))
        assertNull(GdkmCasClient.loginRedirectTarget(html))
    }

    // ── 成绩解析 ─────────────────────────────────────────────────────────

    private val gradesHtml = """
        <select name="kksj">
          <option value="2026-2027-1" selected>2026-2027-1</option>
          <option value="2025-2026-2">2025-2026-2</option>
        </select>
        <table id="dataList">
          <tr><th>序号</th><th>开课学期</th><th>课程名称</th><th>成绩</th><th>学分</th><th>绩点</th><th>课程性质</th><th>考核方式</th></tr>
          <tr><td>1</td><td>2026-2027-1</td><td>大学英语</td><td>88</td><td>3</td><td>3.8</td><td>必修</td><td>考试</td></tr>
          <tr><td>2</td><td>2026-2027-1</td><td>体育</td><td>良好</td><td>1</td><td>3.5</td><td>必修</td><td>考查</td></tr>
        </table>
    """.trimIndent()

    @Test
    fun `成绩表按表头列名解析`() {
        val r = CjcxParser.parse(gradesHtml)
        assertEquals(listOf("2026-2027-1", "2025-2026-2"), r.terms)
        assertEquals("2026-2027-1", r.selectedTerm)
        assertEquals(2, r.grades.size)
        val g = r.grades[0]
        assertEquals("大学英语", g.courseName)
        assertEquals("88", g.score)
        assertEquals("3", g.credit)
        assertEquals("3.8", g.point)
        assertEquals("必修", g.courseType)
        assertEquals("考试", g.examType)
        assertEquals("良好", r.grades[1].score)
    }

    @Test
    fun `没有成绩表时返回空而不是抛异常`() {
        val r = CjcxParser.parse("<html><body>暂无数据</body></html>")
        assertTrue(r.grades.isEmpty())
        assertTrue(r.terms.isEmpty())
    }

    // ── 学籍解析 ─────────────────────────────────────────────────────────

    @Test
    fun `学籍卡片成对字段被抽出`() {
        val html = """
            <table>
              <tr><td>姓名：</td><td>张三</td><td>学号：</td><td>2026010101</td></tr>
              <tr><td>院系：</td><td>信息工程学院</td></tr>
              <tr><td>专业：</td><td>软件技术</td><td>班级：</td><td>软件2601</td></tr>
            </table>
        """.trimIndent()
        val fields = StudentInfoViewModel.parseFields(html)
        assertEquals("张三", fields.first { it.first == "姓名" }.second)
        assertEquals("信息工程学院", fields.first { it.first == "院系" }.second)
        assertEquals("软件2601", fields.first { it.first == "班级" }.second)
    }
}
