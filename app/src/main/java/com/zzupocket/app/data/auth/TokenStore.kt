package com.zzupocket.app.data.auth

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * 会话存储（广东科贸职业学院）。
 *
 * 登录教务拿到的是一串**网页会话 Cookie**
 * （[gdkmCookie]，形如 `bzb_jsxsd=…; SERVERID_jsxsd=…`），不是 JWT ——
 * 正方 jsxsd 只认 Cookie。
 *
 * 除了会话，还**可选地**存一份密码（[gdkmPassword]），用途只有一个：
 * 会话被服务端清掉时不用用户再手输一遍。它在同一个加密文件里，可以随时关掉并抹除
 * （[autoLoginEnabled] = false → [clearPassword]）。
 *
 * 文件名 `secure_prefs` 与 `res/xml/backup_rules.xml` / `data_extraction_rules.xml`
 * 里的排除项必须一致 —— 会话与密码都不进任何备份。
 */
class TokenStore(context: Context) {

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

    /**
     * 教务（jw.gdkm.edu.cn/jsxsd）的**会话 Cookie**（`k=v; k2=v2` 原样字符串）。
     *
     * 由 [GdkmCasClient] 表单登录后从 `Set-Cookie` 收集；请求课表时整串放进 `Cookie` 头。
     */
    var gdkmCookie: String?
        get() = prefs.getString(KEY_GDKM_COOKIE, null)
        set(value) = prefs.edit().putString(KEY_GDKM_COOKIE, value).apply()

    /** 会话获取时间（毫秒；0 = 从没登录过）。登录状态卡片展示用 */
    var gdkmCookieAt: Long
        get() = prefs.getLong(KEY_GDKM_COOKIE_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_GDKM_COOKIE_AT, value).apply()

    /**
     * **AIC 门户**（aic.gdkm.edu.cn）的会话 Cookie。
     *
     * 与 [gdkmCookie] 分开存是必须的：两边都是 ASP.NET，都会下发叫 `ASP.NET_SessionId`
     * 的 Cookie，压平成一个字典会互相覆盖（现象是"登录成功但课表 401"）。
     */
    var gdkmAicCookie: String?
        get() = prefs.getString(KEY_GDKM_AIC_COOKIE, null)
        set(value) = prefs.edit().putString(KEY_GDKM_AIC_COOKIE, value).apply()

    /** AIC 门户会话获取时间（毫秒） */
    var gdkmAicCookieAt: Long
        get() = prefs.getLong(KEY_GDKM_AIC_COOKIE_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_GDKM_AIC_COOKIE_AT, value).apply()

    /** 最近一次登录走的通道：`cas`（统一认证→教务）或 `aic`（AIC 门户）；诊断页展示 */
    var loginChannel: String?
        get() = prefs.getString(KEY_LOGIN_CHANNEL, null)
        set(value) = prefs.edit().putString(KEY_LOGIN_CHANNEL, value).apply()

    /** 最近一次登录的逐跳摘要（只含 URL 与状态码，不含 Cookie / 密码），排障时复制给开发者 */
    var loginTrace: String?
        get() = prefs.getString(KEY_LOGIN_TRACE, null)
        set(value) = prefs.edit().putString(KEY_LOGIN_TRACE, value).apply()

    /** 登录账号（学号）。推断入学年、诊断页展示用 */
    var account: String?
        get() = prefs.getString(KEY_ACCOUNT, null)
        set(value) = prefs.edit().putString(KEY_ACCOUNT, value).apply()

    /**
     * 记住的密码（**可选**，默认开启；只用于会话过期后自动重登）。
     *
     * 存在 `EncryptedSharedPreferences` 里：值用 AES256-GCM 加密、键用 AES256-SIV 加密，
     * 主密钥在 Android Keystore（硬件支持时在 TEE/StrongBox 里），文件本身在
     * `/data/data/…/shared_prefs/secure_prefs.xml`，不解锁设备读不出明文。
     *
     * 与 [gdkmCookie] 一样被 `backup_rules.xml` / `data_extraction_rules.xml` 排除，
     * 不进云备份。关掉「自动登录」时由 [clearPassword] 立刻抹掉，不留残值。
     */
    var gdkmPassword: String?
        get() = prefs.getString(KEY_GDKM_PASSWORD, null)
        set(value) = prefs.edit().putString(KEY_GDKM_PASSWORD, value).apply()

    /** 是否允许「Cookie 失效时用记住的密码自动重登」，默认开 */
    var autoLoginEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_LOGIN, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_LOGIN, value).apply()

    /** 抹掉记住的密码（关自动登录 / 退出登录时调用） */
    fun clearPassword() {
        prefs.edit().remove(KEY_GDKM_PASSWORD).apply()
    }

    /** 上次登录成功的时间，用于诊断页展示 */
    var lastLoginAt: Long
        get() = prefs.getLong(KEY_LAST_LOGIN, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_LOGIN, value).apply()

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val FILE_NAME = "secure_prefs"
        private const val KEY_GDKM_COOKIE = "gdkm_cookie"
        private const val KEY_GDKM_COOKIE_AT = "gdkm_cookie_at"
        private const val KEY_GDKM_AIC_COOKIE = "gdkm_aic_cookie"
        private const val KEY_GDKM_AIC_COOKIE_AT = "gdkm_aic_cookie_at"
        private const val KEY_LOGIN_CHANNEL = "gdkm_login_channel"
        private const val KEY_LOGIN_TRACE = "gdkm_login_trace"
        private const val KEY_ACCOUNT = "gdkm_account"
        private const val KEY_LAST_LOGIN = "last_login_at"
        private const val KEY_GDKM_PASSWORD = "gdkm_password"
        private const val KEY_AUTO_LOGIN = "auto_login_enabled"
    }
}
