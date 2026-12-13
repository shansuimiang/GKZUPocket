package com.zzupocket.app.data.gdkm.sxqn

import com.zzupocket.app.core.AppError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SxqnParserTest {

    @Test
    fun `成长报告兼容数字与字符串并解析五育明细`() {
        val body = """
            {
              "code": 200,
              "data": {
                "stuName": "测试学生",
                "stuCard": "10001",
                "className": "测试班",
                "baseScore": "2.50",
                "totalScore": 18,
                "schoolSort": "3/100",
                "collegeSort": "2/30",
                "njSort": "1/20",
                "majorSort": "1/10",
                "classSort": "1/5",
                "zy": {
                  "bonus": "5.5",
                  "deduction": 0,
                  "total": "5.5",
                  "scoreLine": 4,
                  "warning": "已满足置换学分",
                  "sxqnDetails": [{
                    "name": "sxqn-test",
                    "type": "智育",
                    "boOrde": "加分",
                    "note": "阅读活动",
                    "score": "5.5"
                  }]
                }
              }
            }
        """.trimIndent()

        val report = SxqnParser.report(SxqnParser.envelope(body), "fallback")
        assertEquals(18.0, report.totalScore, 0.001)
        assertEquals(2.5, report.baseScore, 0.001)
        assertEquals("1/20", report.gradeSort)
        assertEquals(1, report.aspects.size)
        val aspect = report.aspects.single()
        assertEquals("智育", aspect.label)
        assertEquals(5.5, aspect.score, 0.001)
        assertTrue(aspect.passed)
        assertEquals("阅读活动", aspect.items.single().note)
        assertEquals(5.5, aspect.items.single().score, 0.001)
    }

    @Test
    fun `中文字段排名动态和活动可空分数`() {
        val scores = SxqnParser.scores(SxqnParser.envelope("""
            {"code":"200","data":[{
              "类型":"总分","分值":"12.50","全校排名":"2","全校人数":"80",
              "学院排名":"1","学院人数":"20","年级排名":"3","年级人数":"40",
              "专业排名":"1","专业人数":"10","班级排名":"1","班级人数":"5"
            }]}
        """.trimIndent()))
        assertEquals("总分", scores.single().type)
        assertEquals(12.5, scores.single().score, 0.001)
        assertEquals("40", scores.single().gradeTotal)

        val dynamics = SxqnParser.dynamics(SxqnParser.envelope("""
            {"code":200,"data":[{
              "teaName":"测试教师","teaDepart":"图书馆","type":"积分导入",
              "detailName":"阅读项目","activityName":"阅读活动","score":"5",
              "createTime":"11/24/2026 11:02:01.123",
              "note":"表现良好，<b>给予 5 积分</b>。&nbsp;继续加油"
            }]}
        """.trimIndent()))
        assertEquals("测试教师（图书馆）", dynamics.single().by)
        assertEquals("11/24/2026 11:02:01", dynamics.single().time)
        assertEquals("表现良好，给予 5 积分。 继续加油", dynamics.single().note)

        val activities = SxqnParser.activities(SxqnParser.envelope("""
            {"code":200,"data":[{
              "id":"a1","activityTheme":"校园活动","activeModule":"美育",
              "activeTime":"2026-11-04T00:00:00","checkStuta":"审核通过",
              "isEvaluate":"未评分","score":null
            }]}
        """.trimIndent()))
        assertEquals("2026-11-04", activities.single().time)
        assertNull(activities.single().score)
    }

    @Test
    fun `空对象与空正文按会话失效处理而不是空列表`() {
        assertThrows(AppError.ReLoginRequired::class.java) { SxqnParser.envelope("") }
        assertThrows(AppError.ReLoginRequired::class.java) { SxqnParser.envelope("{}") }
        assertThrows(AppError.ReLoginRequired::class.java) {
            SxqnParser.envelope("<html><body>login</body></html>")
        }
    }

    @Test
    fun `业务错误保留服务端消息`() {
        val error = assertThrows(AppError.Server::class.java) {
            SxqnParser.envelope("""{"code":500,"msg":"服务暂不可用"}""")
        }
        assertEquals(500, error.code)
        assertEquals("服务暂不可用", error.message)
    }

    @Test
    fun `登录失败业务码触发换票据而不是显示空数据`() {
        assertThrows(AppError.ReLoginRequired::class.java) {
            SxqnParser.envelope("""{"code":"500","msg":"登陆失败,请校验卡号密码"}""")
        }
        assertThrows(AppError.ReLoginRequired::class.java) {
            SxqnParser.envelope("""{"code":"1001","msg":"登录超时！"}""")
        }
    }
}
