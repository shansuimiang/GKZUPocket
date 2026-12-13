package com.zzupocket.app.data.gdkm

import com.zzupocket.app.core.AppError
import com.zzupocket.app.data.auth.GdkmCasClient
import com.zzupocket.app.data.gdkm.academic.AcademicFeature
import com.zzupocket.app.data.gdkm.academic.AcademicFormat
import com.zzupocket.app.data.gdkm.academic.AcademicMethod
import com.zzupocket.app.data.gdkm.academic.AcademicParser
import com.zzupocket.app.data.gdkm.academic.AcademicResult
import com.zzupocket.app.data.gdkm.academic.BuildingOption
import com.zzupocket.app.data.gdkm.academic.EmptyClassroomOptions
import com.zzupocket.app.data.gdkm.academic.EmptyClassroomResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** 教务只读查询客户端。所有响应都在客户端解析，页面不加载学校 WebView。 */
class GdkmAcademicClient(private val client: OkHttpClient) {

    suspend fun fetch(
        cookie: String,
        feature: AcademicFeature,
        term: String,
    ): AcademicResult {
        val params = LinkedHashMap(feature.params)
        feature.termParameter?.let { params[it] = term }
        val body = request(
            cookie = cookie,
            path = feature.path,
            params = params,
            method = feature.method,
            ajax = feature.format == AcademicFormat.JSON,
            what = feature.title,
        )
        return try {
            when (feature.format) {
                AcademicFormat.JSON -> AcademicParser.parseJson(body, feature)
                AcademicFormat.HTML -> AcademicParser.parseHtml(body, feature)
            }
        } catch (e: AppError) {
            throw e
        } catch (e: Throwable) {
            throw AppError.Parse("教务${feature.title}数据格式异常：${e.message ?: "学校页面可能已改版"}", e)
        }
    }

    suspend fun emptyClassroomOptions(cookie: String): EmptyClassroomOptions {
        val html = request(
            cookie = cookie,
            path = "/jsxsd/kbxx/jsjy_query",
            method = AcademicMethod.GET,
            ajax = false,
            what = "空教室查询设置",
        )
        return AcademicParser.parseEmptyOptions(html)
    }

    suspend fun buildings(cookie: String, campusId: String): List<BuildingOption> {
        val body = request(
            cookie = cookie,
            path = "/jsxsd/kbxx/jsjy_processAjax",
            params = mapOf("xqid" to campusId, "requestType" to "jxl"),
            method = AcademicMethod.GET,
            ajax = true,
            what = "教学楼列表",
        )
        return AcademicParser.parseBuildings(body)
    }

    suspend fun queryEmptyClassrooms(
        cookie: String,
        options: EmptyClassroomOptions,
        campusId: String,
        buildingId: String,
        week: Int,
        weekday: Int,
        period: String,
    ): EmptyClassroomResult {
        val body = request(
            cookie = cookie,
            path = "/jsxsd/kbxx/jsjy_query2",
            params = linkedMapOf(
                "xnxqh" to options.termId,
                "jyms" to "0",
                "kbjcmsid" to options.periodModeId,
                "xqbh" to campusId,
                "jxqbh" to "",
                "jxlbh" to buildingId,
                "jsbh" to "",
                "jslx" to "",
                "bjfh" to "PQ==",
                "rnrs" to "",
                "yx" to "",
                "selectZc" to week.toString(),
                "selectXq" to weekday.toString(),
                "selectJc" to period,
                "startdate" to "",
                "enddate" to "",
                "syjs0601id" to "",
                "typewhere" to "jszq",
                "qsxq" to "1",
            ),
            method = AcademicMethod.POST,
            ajax = true,
            what = "空教室",
        )
        return try {
            AcademicParser.parseEmptyClassrooms(body)
        } catch (e: Throwable) {
            throw AppError.Parse("空教室数据格式异常：${e.message ?: "学校页面可能已改版"}", e)
        }
    }

    private suspend fun request(
        cookie: String,
        path: String,
        params: Map<String, String> = emptyMap(),
        method: AcademicMethod,
        ajax: Boolean,
        what: String,
    ): String = withContext(Dispatchers.IO) {
        if (cookie.isBlank()) throw AppError.ReLoginRequired("还没有登录教务")
        val base = "${GdkmCasClient.JW_BASE}$path"
        val request = when (method) {
            AcademicMethod.GET -> {
                val url = base.toHttpUrl().newBuilder().apply {
                    params.forEach { (key, value) -> addQueryParameter(key, value) }
                }.build()
                Request.Builder().url(url).get()
            }
            AcademicMethod.POST -> {
                val form = FormBody.Builder().apply {
                    params.forEach { (key, value) -> add(key, value) }
                }.build()
                Request.Builder().url(base).post(form)
            }
        }
            .header("User-Agent", GdkmCasClient.UA)
            .header("Cookie", cookie)
            .header("Referer", "${GdkmCasClient.JW_BASE}/jsxsd/framework/xsMainV.htmlx")
            .header(
                "Accept",
                if (ajax) "application/json, text/javascript, */*; q=0.01"
                else "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            )
            .apply { if (ajax) header("X-Requested-With", "XMLHttpRequest") }
            .build()

        val response = try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            throw AppError.Network("连不上教务${what}接口：${e.message ?: "网络不可用"}", e)
        }
        response.use { r ->
            if (r.code == 401 || r.code == 403 || r.code in 300..399) {
                throw AppError.ReLoginRequired("教务会话已失效，请重新登录")
            }
            if (r.code !in 200..299) {
                throw AppError.Network("教务${what}接口返回 HTTP ${r.code}")
            }
            val body = r.body?.string().orEmpty()
            if (body.isBlank()) throw AppError.Parse("教务${what}接口返回了空内容")
            if (GdkmScheduleClient.isLoginPage(body)) {
                throw AppError.ReLoginRequired("教务会话已失效，请重新登录")
            }
            body
        }
    }
}
