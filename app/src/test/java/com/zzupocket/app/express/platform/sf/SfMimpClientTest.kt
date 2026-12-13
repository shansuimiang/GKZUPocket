package com.zzupocket.app.express.platform.sf

import org.junit.Assert.assertEquals
import org.junit.Test

class SfMimpClientTest {

    @Test
    fun `服务端续发会话会替换旧值并保留其他Cookie`() {
        val merged = SfMimpClient.mergeCookieHeader(
            "sessionId=old; theme=dark",
            listOf("sessionId=new; Path=/; HttpOnly; Max-Age=14400"),
        )
        assertEquals("sessionId=new; theme=dark", merged)
    }

    @Test
    fun `删除Cookie和新增Cookie都按标准属性处理`() {
        val merged = SfMimpClient.mergeCookieHeader(
            "sessionId=old; theme=dark",
            listOf(
                "sessionId=gone; Path=/; Max-Age=0",
                "route=node2; Path=/; HttpOnly",
            ),
        )
        assertEquals("theme=dark; route=node2", merged)
    }

    @Test
    fun `没有SetCookie时请求头原样保留`() {
        assertEquals(
            "sessionId=old; theme=dark",
            SfMimpClient.mergeCookieHeader("sessionId=old; theme=dark", emptyList()),
        )
    }
}
