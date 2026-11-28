package com.zzupocket.app.data.gdkm

import com.zzupocket.app.data.auth.GdkmCasClient
import com.zzupocket.app.core.net.HttpClients
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * **端到端真机链路验证**：用真实账号登录 → 取课表/成绩/学籍 → 用 App 自己的解析器解析。
 *
 * 这是最有价值的一条测试：它走的代码和 App 运行时**完全一样**（`GdkmCasClient` →
 * `GdkmScheduleClient` → `XskbParser`/`QzGradeParser`/`QzStudentInfoParser`），
 * 只是把 Android 的 SharedPreferences 换成了直接传 Cookie 字符串。
 *
 * 默认跳过（学校有 30 分钟锁定与登录风控，不能进 CI）。手动跑：
 * ```
 * $env:GDKM_LIVE=1
 * $env:GDKM_LIVE_ACCOUNT='学号'
 * $env:GDKM_LIVE_PASSWORD='密码'
 * gradlew :app:testDebugUnitTest --tests '*GdkmLiveDataTest*'
 * ```
 * 凭证只从环境变量读，**不落盘、不进仓库**。
 */
class GdkmLiveDataTest {

    private val live: Boolean = System.getenv("GDKM_LIVE") == "1"
    private val account: String? = System.getenv("GDKM_LIVE_ACCOUNT")
    private val password: String? = System.getenv("GDKM_LIVE_PASSWORD")

    /** 与 HttpClients.gdkm 同参数（Android 的 Log 拦截器不能用在 JVM 单测里） */
    private fun client(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(false)
        .build()

    private fun ready() {
        assumeTrue("设置 GDKM_LIVE=1 才跑真实网络测试", live)
        assumeTrue("需要 GDKM_LIVE_ACCOUNT / GDKM_LIVE_PASSWORD", !account.isNullOrBlank() && !password.isNullOrBlank())
    }

    @Test
    fun 真实账号登录后课表成绩学籍都能解析() = runBlocking {
        ready()
        val http = client()
        val cas = GdkmCasClient(http)
        val session = cas.login(account!!, password!!)
        val cookie = session.jwCookie
        assertTrue("必须拿到教务会话", !cookie.isNullOrBlank())
        val cookieNames = cookie!!.split(';').map { it.substringBefore('=').trim() }
        println("== 登录成功，教务 Cookie 名：$cookieNames")

        // 1) 课表
        val schedule = GdkmScheduleClient(http)
        val html = schedule.fetchTimetableHtml(cookie)
        println("== 课表页 ${html.length} 字符，新版结构=${QzTimetableParser.looksLike(html)}")
        val parsed = XskbParser.parse(html)
        println("== 学期=${parsed.termName} 学年=${parsed.schoolYear} 最大周=${parsed.maxWeek} 课程=${parsed.courses.size}")
        parsed.courses.take(5).forEach {
            println("   周${it.weekday} ${it.startUnit}-${it.endUnit}节 ${it.name} 老师=${it.teacher} 地点=${it.room} 周=${it.weeks}")
        }
        assertTrue("课表必须解析出课程，实际 ${parsed.courses.size}", parsed.courses.isNotEmpty())
        assertEquals("学期必须是 2026-2027-1 这种格式", true, parsed.termName?.matches(Regex("""\d{4}-\d{4}-\d""")) == true)

        // 1.5) 当前周次：主框架页右上角「2026-2027-1 第13周」是学校自己的口径
        val week = schedule.fetchCurrentWeek(cookie)
        println("== 教务当前周：${week?.week} 学期=${week?.term}")
        assertTrue("主框架页必须能读到当前周次", week != null && week.week in 1..30)

        // 2) 成绩（JSON 接口）
        val gradeClient = GdkmGradeClient(http)
        val json = gradeClient.fetchGradesJson(cookie)
        val outcome = QzGradeParser.parse(json, parsed.termName)
        println("== 成绩 code=${outcome.code} count=${outcome.count} 解析=${outcome.result.grades.size}")
        assertTrue("成绩接口必须返回 JSON", QzGradeParser.looksLikeJson(json))
        assertEquals("成绩接口业务码应为 0", 0, outcome.code)

        // 3) 学籍
        val infoHtml = gradeClient.fetchStudentInfoHtml(cookie)
        val fields = QzStudentInfoParser.parse(infoHtml)
        println("== 学籍 ${infoHtml.length} 字符，字段 ${fields.size} 个")
        fields.take(6).forEach { (k, v) -> println("   $k = $v") }
        assertTrue("学籍必须解析出字段", fields.size >= 5)
    }
}
