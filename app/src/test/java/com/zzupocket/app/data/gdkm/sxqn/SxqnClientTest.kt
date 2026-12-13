package com.zzupocket.app.data.gdkm.sxqn

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SxqnClientTest {
    private val client = SxqnClient(OkHttpClient())

    @Test
    fun `从隐藏域提取票据并还原HTML实体`() {
        val html = """
            <input value="https://aic.gdkm.edu.cn/SXQN1/api/login/Page_Load?sid=10001&amp;ticket=abc123"
                   type="hidden" id="txt_A8" />
        """.trimIndent()
        assertEquals(
            "https://aic.gdkm.edu.cn/SXQN1/api/login/Page_Load?sid=10001&ticket=abc123",
            client.extractTicketUrl(html),
        )
    }

    @Test
    fun `拒绝非学校票据地址`() {
        val html = """
            <input id="txt_A8" value="https://example.com/SXQN1/api/login/Page_Load?sid=1&ticket=x" />
        """.trimIndent()
        assertNull(client.extractTicketUrl(html))
    }

    @Test
    fun `meta刷新地址也能提取票据`() {
        val html = """
            <meta http-equiv="refresh" content="1;URL='https://aic.gdkm.edu.cn/SXQN1/api/login/Page_Load?sid=10001&amp;ticket=abc123'" />
        """.trimIndent()
        assertEquals(
            "https://aic.gdkm.edu.cn/SXQN1/api/login/Page_Load?sid=10001&ticket=abc123",
            client.extractTicketUrl(html),
        )
    }

    @Test
    fun `票据Cookie必须通过当前学生接口校验`() {
        val ticketUrl = "https://aic.gdkm.edu.cn/SXQN1/api/login/Page_Load?sid=10001&ticket=abc123"
        val responses = ArrayDeque<ResponseStep>().apply {
            add(ResponseStep(SxqnClient.SLOGIN_URL, body = """<input id="txt_A8" value="$ticketUrl" />"""))
            add(ResponseStep(
                ticketUrl,
                code = 302,
                location = "../../studentSide/index.html",
                cookies = listOf(".AspNetCore.Session=sxqn-session; Path=/; HttpOnly"),
            ))
            add(ResponseStep(SxqnClient.STUDENT_INDEX, body = "student"))
            add(ResponseStep(
                "https://aic.gdkm.edu.cn/SXQN1/api/Login/getUserMsg",
                body = """{"code":"200","data":{"cardNum":"10001"}}""",
            ))
        }
        val requests = mutableListOf<Request>()
        val http = OkHttpClient.Builder().followRedirects(false).addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val step = responses.removeFirst()
            assertEquals(step.url, request.url.toString())
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(step.code)
                .message("OK")
                .body(step.body.toResponseBody())
                .apply {
                    step.location?.let { header("Location", it) }
                    step.cookies.forEach { addHeader("Set-Cookie", it) }
                }
                .build()
        }.build()

        val ticket = SxqnClient(http).login("ASP.NET_SessionId=portal")
        assertEquals("10001", ticket.stuCard)
        assertEquals(".AspNetCore.Session=sxqn-session", ticket.cookie)
        assertEquals(SxqnClient.PORTAL_HOME, requests[0].header("Referer"))
        assertTrue(requests[3].header("Cookie").orEmpty().contains(".AspNetCore.Session=sxqn-session"))
        assertTrue(responses.isEmpty())
    }

    @Test
    fun `逐跳Cookie按名称合并`() {
        val merged = client.mergeCookies(
            "old=1; shared=old",
            listOf("shared=new; Path=/; HttpOnly", ".AspNetCore.Session=token; Path=/"),
        )
        assertEquals("old=1; shared=new; .AspNetCore.Session=token", merged)
    }

    private data class ResponseStep(
        val url: String,
        val code: Int = 200,
        val body: String = "",
        val location: String? = null,
        val cookies: List<String> = emptyList(),
    )
}
