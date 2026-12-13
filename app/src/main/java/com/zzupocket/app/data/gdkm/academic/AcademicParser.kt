package com.zzupocket.app.data.gdkm.academic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

data class AcademicRecord(
    val title: String,
    val fields: List<Pair<String, String>>,
)

data class AcademicResult(
    val records: List<AcademicRecord>,
    val count: Int = records.size,
    val notice: String? = null,
)

data class BuildingOption(val id: String, val name: String)

data class EmptyClassroomOptions(
    val termId: String,
    val periodModeId: String,
)

data class ClassroomRecord(
    val name: String,
    val seats: String,
    val type: String,
    val free: Boolean,
)

data class EmptyClassroomResult(
    val rooms: List<ClassroomRecord>,
    val occupiedCount: Int,
)

/** 将学校不一致的 JSON / HTML 响应整理成原生页面可渲染的数据。 */
object AcademicParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseJson(body: String, feature: AcademicFeature): AcademicResult {
        val root = json.parseToJsonElement(body)
        val rows: List<JsonObject>
        val count: Int
        val notice: String?
        when (root) {
            is JsonObject -> {
                val code = root.primitive("code")?.toIntOrNull() ?: 0
                val serverMessage = root.primitive("msg")
                    ?.takeUnless { it.isBlank() || it == "0" }
                if (code != 0) {
                    throw IllegalArgumentException(serverMessage ?: "教务接口返回业务错误码 $code")
                }
                rows = ((root["data"] as? JsonArray) ?: JsonArray(emptyList()))
                    .mapNotNull { it as? JsonObject }
                count = root.primitive("count")?.toIntOrNull() ?: rows.size
                notice = serverMessage
            }
            is JsonArray -> {
                rows = root.mapNotNull { it as? JsonObject }
                count = rows.size
                notice = null
            }
            else -> throw IllegalArgumentException("教务返回的数据结构无法识别")
        }

        val records = rows.mapIndexed { index, row -> row.toRecord(feature, index) }
        return AcademicResult(records = records, count = count, notice = notice)
    }

    fun parseHtml(body: String, feature: AcademicFeature): AcademicResult {
        val document = Jsoup.parse(body)
        val records = when (feature) {
            AcademicFeature.ACADEMIC_PROGRESS -> progressRecords(document)
            else -> tableRecords(document)
        }
        return AcademicResult(records)
    }

    private fun JsonObject.toRecord(feature: AcademicFeature, index: Int): AcademicRecord {
        val mappings = feature.fields.ifEmpty {
            entries
                .filter { (key, value) -> value.isDisplayable() && !key.isInternalId() }
                .map { AcademicField(it.key, it.key) }
        }
        val values = mappings.mapNotNull { field ->
            val value = primitive(field.key)?.cleanText()?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            field to value
        }
        val titleMapping = mappings.firstOrNull()
        val title = values.firstOrNull { it.first.key == titleMapping?.key }?.second
            ?: values.firstOrNull()?.second
            ?: "第 ${index + 1} 条"
        val detailFields = values.mapNotNull { (field, value) ->
            if (field.key == titleMapping?.key) null else field.label to value
        }
        return AcademicRecord(title = title, fields = detailFields)
    }

    private fun progressRecords(document: org.jsoup.nodes.Document): List<AcademicRecord> {
        val headers = document.select(".total-list .header-th-cell").map(Element::text)
        val records = document.select(".total-list .list-tr").mapNotNull { row ->
            val cells = row.select(".list-td-cell").map { it.text().cleanText() }
            if (cells.isEmpty()) return@mapNotNull null
            val fields = cells.drop(1).mapIndexedNotNull { index, value ->
                val label = headers.getOrNull(index + 1) ?: "项目 ${index + 2}"
                if (value.isBlank()) null else label to value
            }
            AcademicRecord(cells.first(), fields)
        }
        return records.ifEmpty { tableRecords(document) }
    }

    private fun tableRecords(document: org.jsoup.nodes.Document): List<AcademicRecord> {
        val table = document.select("table").maxByOrNull { it.select("tr").size } ?: return emptyList()
        val rows = table.select("tr")
        if (rows.isEmpty()) return emptyList()
        val headerRow = rows.firstOrNull() ?: return emptyList()
        val headers = headerRow.select("th,td").map(::cellText)
        val dataRows = if (headerRow.select("th").isNotEmpty()) rows.drop(1) else rows
        return dataRows.mapNotNull { row ->
            val cells = row.select("th,td").map(::cellText)
            if (cells.isEmpty() || cells.all(String::isBlank)) return@mapNotNull null
            val fields = cells.drop(1).mapIndexedNotNull { index, value ->
                val label = headers.getOrNull(index + 1)
                    ?.takeIf { it.isNotBlank() }
                    ?: "项目 ${index + 2}"
                if (value.isBlank()) null else label to value
            }
            AcademicRecord(cells.first(), fields)
        }
    }

    private fun cellText(cell: Element): String {
        val own = cell.text().cleanText()
        if (own.isNotBlank()) return own
        return cell.selectFirst("input[value]")?.attr("value")?.cleanText().orEmpty()
    }

    fun parseEmptyOptions(html: String): EmptyClassroomOptions {
        val doc = Jsoup.parse(html)
        fun formValue(name: String): String {
            val input = doc.selectFirst("input[name=$name], input[id=$name]")?.attr("value")
            if (!input.isNullOrBlank()) return input
            val select = doc.selectFirst("select[name=$name], select[id=$name]")
            return select?.selectFirst("option[selected]")?.attr("value")
                ?: select?.selectFirst("option[value]")?.attr("value")
                ?: ""
        }
        return EmptyClassroomOptions(
            termId = formValue("xnxqh"),
            periodModeId = formValue("kbjcmsid"),
        )
    }

    fun parseBuildings(body: String): List<BuildingOption> {
        val root = json.parseToJsonElement(body)
        val array = when (root) {
            is JsonArray -> root
            is JsonObject -> root["data"] as? JsonArray
            else -> null
        } ?: return emptyList()
        return array.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val id = obj.primitive("dm")?.cleanText().orEmpty()
            val name = obj.primitive("dmmc")?.cleanText().orEmpty()
            if (id.isBlank() || name.isBlank()) null else BuildingOption(id, name)
        }
    }

    fun parseEmptyClassrooms(body: String): EmptyClassroomResult {
        val root = json.parseToJsonElement(body) as? JsonArray
            ?: throw IllegalArgumentException("空教室接口返回的数据结构无法识别")
        val matrix = root.getOrNull(4) as? JsonArray ?: JsonArray(emptyList())
        val rooms = matrix.mapNotNull { element ->
            val row = element as? JsonArray ?: return@mapNotNull null
            if (row.size < 5) return@mapNotNull null
            val name = row[0].displayText()
            if (name.isBlank()) return@mapNotNull null
            // 行尾固定是教室编号、座位数、类型；中间所有槽位为空才表示空闲。
            val slots = row.subList(1, row.size - 3)
            val free = slots.all { it.displayText().isBlank() }
            ClassroomRecord(
                name = name,
                seats = row[row.size - 2].displayText(),
                type = row.last().displayText(),
                free = free,
            )
        }
        return EmptyClassroomResult(
            rooms = rooms.filter(ClassroomRecord::free),
            occupiedCount = rooms.count { !it.free },
        )
    }

    private fun JsonObject.primitive(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content

    private fun JsonElement.isDisplayable(): Boolean =
        this is JsonPrimitive && this !is JsonNull && content.isNotBlank()

    private fun JsonElement.displayText(): String =
        if (this is JsonPrimitive && this !is JsonNull) content.cleanText() else ""

    private fun String.isInternalId(): Boolean {
        val lower = lowercase()
        return lower == "id" || lower.endsWith("id") || lower.endsWith("ids") || lower.contains("guid")
    }

    private fun String.cleanText(): String =
        replace("&nbsp;", " ").replace('\u00a0', ' ').trim()
}
