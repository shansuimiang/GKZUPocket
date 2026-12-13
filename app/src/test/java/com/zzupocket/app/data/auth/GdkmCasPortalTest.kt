package com.zzupocket.app.data.auth

import com.zzupocket.app.core.AppError
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.ArrayDeque

/** 不访问真实学校服务器，用逐跳响应验证文档中的 CAS → AicLogin 登录协议。 */
class GdkmCasPortalTest {

    @Test
    fun portalLoginUsesAicLoginAndReturnsFusionPortalCookie() = runBlocking {
        val script = Script(
            Step(GdkmCasClient.PORTAL_LOGIN_URL, body = loginForm()),
            Step(
                GdkmCasClient.PORTAL_LOGIN_URL,
                code = 302,
                location = "https://aic.gdkm.edu.cn/cas_server/AicLogin?ticket=ST-test",
                cookies = listOf("CAS_SessionId=cas-new; Path=/; HttpOnly"),
            ),
            Step(
                "https://aic.gdkm.edu.cn/cas_server/AicLogin?ticket=ST-test",
                code = 302,
                location = "/xsgl/xs/index/index.aspx",
                cookies = listOf("ASP.NET_SessionId=portal-new; Path=/; HttpOnly"),
            ),
            Step(
                "https://aic.gdkm.edu.cn/xsgl/xs/index/index.aspx",
                code = 302,
                location = "/xsgl/xs/default/Default.aspx",
            ),
            Step("https://aic.gdkm.edu.cn/xsgl/xs/default/Default.aspx", body = "学生信息系统"),
        )
        val session = GdkmCasClient(script.client).loginPortal("10001", "secret")

        assertTrue(session.established)
        assertTrue(session.cookie.orEmpty().contains("CAS_SessionId=cas-new"))
        assertTrue(session.cookie.orEmpty().contains("ASP.NET_SessionId=portal-new"))
        assertEquals(GdkmCasClient.PORTAL_HOME_PATH, session.landingUrl?.substringAfter("aic.gdkm.edu.cn"))
        assertEquals("POST", script.requests[1].method)
        assertTrue(script.requests[2].header("Cookie").orEmpty().contains("CAS_SessionId=cas-new"))
        assertTrue(script.requests[4].header("Cookie").orEmpty().contains("ASP.NET_SessionId=portal-new"))
        script.assertFinished()
    }

    @Test
    fun existingCasCookieCanUpgradeWithoutPassword() = runBlocking {
        val script = Script(
            Step(
                GdkmCasClient.PORTAL_LOGIN_URL,
                code = 302,
                location = "https://aic.gdkm.edu.cn/cas_server/AicLogin?ticket=ST-reuse",
            ),
            Step(
                "https://aic.gdkm.edu.cn/cas_server/AicLogin?ticket=ST-reuse",
                code = 302,
                location = "/xsgl/xs/index/index.aspx",
                cookies = listOf("ASP.NET_SessionId=portal-reused; Path=/; HttpOnly"),
            ),
            Step(
                "https://aic.gdkm.edu.cn/xsgl/xs/index/index.aspx",
                code = 302,
                location = "/xsgl/xs/default/Default.aspx",
            ),
            Step("https://aic.gdkm.edu.cn/xsgl/xs/default/Default.aspx", body = "学生信息系统"),
        )
        val session = GdkmCasClient(script.client).portalFromCas("CAS_SessionId=cas-existing")

        assertTrue(session.cookie.orEmpty().contains("ASP.NET_SessionId=portal-reused"))
        assertTrue(script.requests.first().header("Cookie").orEmpty().contains("CAS_SessionId=cas-existing"))
        assertTrue(script.requests.none { it.method == "POST" })
        script.assertFinished()
    }

    @Test
    fun expiredCasCookieDoesNotCreateFakePortalSession() {
        val script = Script(Step(GdkmCasClient.PORTAL_LOGIN_URL, body = loginForm()))
        assertThrows(AppError.ReLoginRequired::class.java) {
            runBlocking {
                GdkmCasClient(script.client).portalFromCas("CAS_SessionId=expired")
            }
        }
        script.assertFinished()
    }

    private fun loginForm(): String = """
        <form action="${GdkmCasClient.PORTAL_LOGIN_URL}" method="post">
          <input name="__VIEWSTATE" value="view-state" />
          <input name="__VIEWSTATEGENERATOR" value="generator" />
          <input name="__EVENTVALIDATION" value="validation" />
          <input name="signupInputUserName" />
          <input name="signupInputPassword" />
          <input name="btn_login" value="登录" />
        </form>
    """.trimIndent()

    private data class Step(
        val url: String,
        val code: Int = 200,
        val body: String = "",
        val location: String? = null,
        val cookies: List<String> = emptyList(),
    )

    private class Script(vararg steps: Step) {
        private val remaining = ArrayDeque(steps.toList())
        val requests = mutableListOf<Request>()

        val client: OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .addInterceptor { chain ->
                val request = chain.request()
                requests += request
                if (remaining.isEmpty()) {
                    throw AssertionError("Unexpected request: ${request.method} ${request.url}")
                }
                val step = remaining.removeFirst()
                assertEquals(step.url, request.url.toString())
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(step.code)
                    .message(if (step.code in 300..399) "Found" else "OK")
                    .body(step.body.toResponseBody())
                    .apply {
                        step.location?.let { header("Location", it) }
                        step.cookies.forEach { addHeader("Set-Cookie", it) }
                    }
                    .build()
            }
            .build()

        fun assertFinished() {
            assertTrue("Unconsumed scripted responses: ${remaining.size}", remaining.isEmpty())
        }
    }
}
