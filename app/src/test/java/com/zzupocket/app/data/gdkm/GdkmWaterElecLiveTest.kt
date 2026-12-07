package com.zzupocket.app.data.gdkm

import com.zzupocket.app.data.gdkm.GdkmWaterElecClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * 宿舍水电的真实网络用例。
 *
 * 完美校园的 servlet 只要链接里的 openid + 学号就能查（不登录、不微信），所以这条用例
 * 不会消耗学校的登录次数、不会触发 30 分钟锁定。
 *
 * 但仓库里**不存任何人的 openid / 学号**（那是别人一扫就能查你家用电的凭据），
 * 所以这两条用例都只从环境变量读链接、缺了就跳过：
 *
 * ```
 * $env:GDKM_LIVE='1'
 * $env:GDKM_WATER_URL='https://xqh5.17wanxiao.com/userwaterelec/index.html#/login?openid=…&outid=…'
 * ```
 */
class GdkmWaterElecLiveTest {

    private val client = GdkmWaterElecClient(
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build(),
    )

    private fun liveUrl(): String? =
        System.getenv("GDKM_WATER_URL")?.takeIf { it.isNotBlank() }

    @Test
    fun session_fromEnvLink() {
        val url = liveUrl()
        assumeTrue("没有设置 GDKM_WATER_URL，跳过真实水电链接用例", url != null)
        val session = client.sessionOf(url!!)
        assertNotNull("链接里应该能解析出 openid 和学号", session)
        println("== 链接解析：account=${session!!.account} customer=${session.customerCode}")
        assertTrue(session.openid.isNotBlank())
        assertTrue(session.customerCode == "3126")
    }

    @Test
    fun fetch_realRoom() = runBlocking {
        assumeTrue(System.getenv("GDKM_LIVE") == "1")
        val url = liveUrl()
        assumeTrue("没有设置 GDKM_WATER_URL，跳过真实房间查询", url != null)
        val session = client.sessionOf(url!!)
        assertNotNull(session)
        val s = client.fetch(session!!)
        println("== 房间=${s.roomName} 剩余=${s.balance} 度 今日=${s.todayUse} 累计购=${s.totalBought}")
        println("== 在线=${s.online} 设备=${s.deviceStatus} 更新=${s.updatedAt}")
        s.week.forEach { println("   周用量 ${it.date} ${it.weekday} = ${it.use}") }
        assertTrue("房间名不应该为空", s.roomName.isNotBlank())
        assertTrue("剩余电量不该是负数", s.balance >= 0.0)
    }
}
