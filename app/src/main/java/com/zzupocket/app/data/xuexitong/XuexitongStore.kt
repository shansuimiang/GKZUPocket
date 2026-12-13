package com.zzupocket.app.data.xuexitong

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 学习通凭据与本地缓存的落盘处。
 *
 * 单独一个 `EncryptedSharedPreferences` 文件（`secure_xuexitong`），**不与学校教务
 * 的 `secure_prefs` 混用**：两套账号体系（学校统一认证 vs 超星手机号）互不相干，
 * 混在一起会让"退出教务"顺手把学习通也清掉。
 *
 * ⚠️ 文件名必须与 `res/xml/backup_rules.xml` / `data_extraction_rules.xml` 的排除项
 * 一致 —— 密码不进任何云备份与换机迁移。
 *
 * Cookie 与通知列表一起存：服务端每次响应都可能续期 Cookie，只有跟着缓存一起落盘，
 * 下次冷启动才能直接用旧会话，而不是每次都要求重登。
 */
class XuexitongStore(
    context: Context,
    private val json: Json,
) {

    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    /** 登录用的账号（手机号或学号，学习通允许两种） */
    fun account(): String = prefs.getString(KEY_ACCOUNT, null).orEmpty()

    /** 记住的密码：只有它才能做到"会话过期后静默重登" */
    fun password(): String? = prefs.getString(KEY_PASSWORD, null)

    fun hasCredentials(): Boolean = account().isNotBlank() && password() != null

    fun saveLogin(account: String, password: String) {
        prefs.edit()
            .putString(KEY_ACCOUNT, account)
            .putString(KEY_PASSWORD, password)
            .putLong(KEY_LOGIN_AT, System.currentTimeMillis())
            .apply()
    }

    fun loginAt(): Long = prefs.getLong(KEY_LOGIN_AT, 0L)

    /** 用户主动关闭「记住密码」：只抹密码，保留账号与当前会话 */
    fun forgetPassword() {
        prefs.edit().remove(KEY_PASSWORD).apply()
    }

    // ---------------------------------------------------------------- Cookie

    fun cookies(): List<StoredCookie> = decode(prefs.getString(KEY_COOKIES, null))

    fun saveCookies(cookies: List<StoredCookie>) {
        prefs.edit()
            .putString(KEY_COOKIES, json.encodeToString(cookies))
            .apply()
    }

    // ----------------------------------------------------------- 通知与已读

    fun notices(): List<XuexitongNotice> = decode(prefs.getString(KEY_NOTICES, null))

    fun saveNotices(notices: List<XuexitongNotice>) {
        prefs.edit()
            .putString(KEY_NOTICES, json.encodeToString(notices))
            .apply()
    }

    fun lastFetchAt(): Long = prefs.getLong(KEY_LAST_FETCH, 0L)

    fun setLastFetchAt(ts: Long) {
        prefs.edit().putLong(KEY_LAST_FETCH, ts).apply()
    }

    /**
     * 本机已读集合。
     *
     * 服务端没有可靠的"标记已读"回写接口（改服务端状态还可能影响官方 App 的角标），
     * 所以已读只在本机覆盖：下次抓取仍按服务端未读为准，但本机标记过的不再计入未读。
     */
    fun localReadIds(): Set<String> =
        prefs.getStringSet(KEY_READ_IDS, emptySet()).orEmpty()

    fun markRead(ids: Collection<String>) {
        if (ids.isEmpty()) return
        prefs.edit().putStringSet(KEY_READ_IDS, localReadIds() + ids).apply()
    }

    /** 首次抓取只建基线：把当时的全部未读当成"历史"，不弹成新消息 */
    fun baselineDone(): Boolean = prefs.getBoolean(KEY_BASELINE, false)

    fun setBaselineDone() {
        prefs.edit().putBoolean(KEY_BASELINE, true).apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private inline fun <reified T> decode(raw: String?): List<T> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<T>>(raw) }.getOrDefault(emptyList())
    }

    private companion object {
        const val FILE_NAME = "secure_xuexitong"
        const val KEY_ACCOUNT = "xt_account"
        const val KEY_PASSWORD = "xt_password"
        const val KEY_LOGIN_AT = "xt_login_at"
        const val KEY_COOKIES = "xt_cookies"
        const val KEY_NOTICES = "xt_notices"
        const val KEY_LAST_FETCH = "xt_last_fetch"
        const val KEY_READ_IDS = "xt_read_ids"
        const val KEY_BASELINE = "xt_baseline_done"
    }
}
