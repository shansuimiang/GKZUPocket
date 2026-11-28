package com.zzupocket.app.data.auth

import com.zzupocket.app.core.AppError
import com.zzupocket.app.data.gdkm.GdkmPortals
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * 对着**真实学校站点**跑一遍登录链（只验证"能不能正常走到学校的拒绝/接受分支"）。
 *
 * 默认跳过：只有在环境变量 `GDKM_LIVE=1` 时才执行，避免 CI / 离线机器因为没网而红。
 *
 * 这里刻意用假学号：目的是验证
 * 1. 登录页能被正确解析（`__VIEWSTATE` / 表单 action / 按钮取值都找得到）；
 * 2. 学校返回的"账号或密码错误"能被翻译成 [AppError.BadCredentials]，而不是抛 Parse/Network；
 * 3. AIC 门户的 `xinLogin.ashx` 返回码 `0` 能被识别成 [GdkmAicClient.Rejection.WrongCredentials]。
 *
 * 也就是说：**如果连假账密都走不出人话，真账密也一定登不上。**
 */
class GdkmLiveProbeTest {

    private val live: Boolean = System.getenv("GDKM_LIVE") == "1"

    /** 与 [com.zzupocket.app.core.net.HttpClients.gdkm] 同参数，但不碰 android.util.Log */
    private fun loginClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(false)
        .build()

    @Test
    fun cas_wrongPassword_becomesBadCredentials() = runBlocking {
        assumeTrue("设置 GDKM_LIVE=1 才跑真实网络测试", live)
        val cas = GdkmCasClient(loginClient())
        val thrown = runCatching { cas.login(FAKE_ACCOUNT, FAKE_PASSWORD) }.exceptionOrNull()
        println("CAS 结果：${thrown?.javaClass?.simpleName} / ${thrown?.message}")
        assertTrue("统一认证错误账密应当抛 AppError.BadCredentials，实际 $thrown", thrown is AppError.BadCredentials)
        val message = thrown?.message.orEmpty()
        assertTrue("提示应当是给人看的中文原因，实际：$message", message.contains("密码") || message.contains("账号"))
    }

    @Test
    fun aic_wrongPassword_isRejectedAsWrongCredentials() = runBlocking {
        assumeTrue("设置 GDKM_LIVE=1 才跑真实网络测试", live)
        val aic = GdkmAicClient(loginClient())
        val thrown = runCatching { aic.login(FAKE_ACCOUNT, FAKE_PASSWORD) }.exceptionOrNull()
        println("AIC 结果：${thrown?.javaClass?.simpleName} / ${thrown?.message}")
        assertTrue("AIC 门户错误账密应当抛 RejectedException，实际 $thrown", thrown is GdkmAicClient.RejectedException)
        val rejection = (thrown as GdkmAicClient.RejectedException).rejection
        assertEquals(GdkmAicClient.Rejection.WrongCredentials, rejection)
    }

    @Test
    fun cookieJar_keepsSitesSeparate() {
        val jar = HostCookieJar()
        jar.absorb(
            response(
                url = "https://jw.gdkm.edu.cn/jsxsd/framework/xsMainV.htmlx",
                setCookies = listOf(
                    "JSESSIONID=jw-1; Path=/jsxsd; HttpOnly",
                    "SERVERID_jsxsd=node-a; path=/",
                ),
            ),
        )
        jar.absorb(
            response(
                url = "https://aic.gdkm.edu.cn/log/xinLogin.ashx?action=xinLogin",
                setCookies = listOf("ASP.NET_SessionId=aic-2; path=/; HttpOnly"),
            ),
        )

        val jw = jar.header("jw.gdkm.edu.cn").orEmpty()
        val aic = jar.header(GdkmCasClient.CAS_HOST).orEmpty()
        println("教务 Cookie：$jw")
        println("门户 Cookie：$aic")

        assertTrue("教务桶应当有 JSESSIONID：$jw", jw.contains("JSESSIONID=jw-1"))
        assertTrue("教务桶应当有 SERVERID_jsxsd：$jw", jw.contains("SERVERID_jsxsd=node-a"))
        assertTrue("门户桶应当有自己的会话：$aic", aic.contains("ASP.NET_SessionId=aic-2"))
        assertFalse("门户桶不能混进教务 Cookie：$aic", aic.contains("JSESSIONID"))
        assertFalse("教务桶不能混进门户 Cookie：$jw", jw.contains("ASP.NET_SessionId"))
        assertTrue(jar.names("jw.gdkm.edu.cn").size == 2)
    }

    /** 手工造一条带 `Set-Cookie` 的响应（不为一个纯解析测试引入 MockWebServer） */
    private fun response(url: String, setCookies: List<String>): Response {
        val request = Request.Builder().url(url).build()
        val builder = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body("".toResponseBody(null))
        setCookies.forEach { builder.addHeader("Set-Cookie", it) }
        return builder.build()
    }

    @Test
    fun normalizeScheme_rewritesOnlyGdkmHosts() {
        assertEquals(
            "https://jw.gdkm.edu.cn/jsxsd/framework/xsMainV.htmlx;bzb_jsxsd=abc",
            GdkmCasClient.normalizeScheme("http://jw.gdkm.edu.cn/jsxsd/framework/xsMainV.htmlx;bzb_jsxsd=abc"),
        )
        assertEquals(
            "https://aic.gdkm.edu.cn/cas_server/logout",
            GdkmCasClient.normalizeScheme("http://aic.gdkm.edu.cn/cas_server/logout"),
        )
        // 校外域名原样返回（不能顺手把别人的明文也改了，会被证书校验打回）
        assertEquals("http://example.com/a", GdkmCasClient.normalizeScheme("http://example.com/a"))
    }

    @Test
    fun portals_allHttpsAndOnSchoolHosts() {
        val entries = GdkmPortals.webEntries
        assertTrue("门户入口不该是空的", entries.isNotEmpty())
        entries.forEach { entry ->
            assertTrue("${entry.key} 必须是 https：${entry.url}", entry.url.startsWith("https://"))
            val host = entry.url.substringAfter("https://").substringBefore('/')
            // 校内域名，外加明确知道的第三方服务（宿舍水电在完美校园的域名上）
            assertTrue(
                "${entry.key} 的域名不对：$host",
                ALLOWED_HOSTS.any { host == it || host.endsWith(".$it") },
            )
        }
    }

    private companion object {
        /** 明显不存在的学号：只为了走到学校的"账号或密码错误"分支 */
        const val FAKE_ACCOUNT = "0000000000"
        const val FAKE_PASSWORD = "gdkm-probe-not-a-real-password"

        /** 首页「学校服务」里允许出现的域名：学校自己的 + 完美校园（宿舍水电） */
        val ALLOWED_HOSTS = listOf("gdkm.edu.cn", "17wanxiao.com")
    }
}
