package com.zzupocket.app.data.gdkm

import com.zzupocket.app.data.gdkm.GdkmWaterElecClient
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 完美校园链接的身份解析（离线，不联网） */
class GdkmWaterElecLinkTest {

    private val client = GdkmWaterElecClient(OkHttpClient())

    @Test
    fun `学校给的链接把参数放在井号后面`() {
        val url = "https://xqh5.17wanxiao.com/userwaterelec/index.html#/login" +
            "?openid=o-DEMO-openid-0000000000&customerid=3126" +
            "&name=%E5%BC%A0%E4%B8%89&outid=20260000001&cmd=login"
        val s = client.sessionOf(url)!!
        assertEquals("20260000001", s.account)
        assertEquals("o-DEMO-openid-0000000000", s.openid)
        assertEquals("3126", s.customerCode)
        assertEquals("张三", s.name)
    }

    @Test
    fun `普通 query 也能解析`() {
        val url = "https://xqh5.17wanxiao.com/userwaterelec/index.html" +
            "?openid=abc&account=111&customerid=9999"
        val s = client.sessionOf(url)!!
        assertEquals("111", s.account)
        assertEquals("abc", s.openid)
        assertEquals("9999", s.customerCode)
    }

    @Test
    fun `没有 openid 就不是水电链接`() {
        assertNull(client.sessionOf("https://xqh5.17wanxiao.com/userwaterelec/index.html?outid=20260000001"))
        assertNull(client.sessionOf("https://jw.gdkm.edu.cn/jsxsd/framework/xsMainV.htmlx"))
    }

    @Test
    fun `缺 customerid 时用科贸的学校代码`() {
        val s = client.sessionOf("https://x/?openid=a&outid=b")!!
        assertEquals("3126", s.customerCode)
    }
}
