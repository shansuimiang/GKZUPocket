package com.zzupocket.app.data.xuexitong

import android.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 学习通（超星）登录表单的字段加密。
 *
 * `passport2.chaoxing.com/fanyalogin` 不认明文账号密码：`uname` / `password` 都必须
 * 是 **AES-128-CBC + PKCS#7 填充 → Base64** 的结果，而且 key 与 iv 是同一个固定串
 * `u2oh6Vu^HWe4_AES`（网页端 `login.js` 里写死的，不是随机盐）。
 *
 * 因为是固定 key，这里没有任何秘密可藏 —— 它只是协议的一部分。真正的秘密是密码本身，
 * 只存在 `EncryptedSharedPreferences` 里（见 [XuexitongStore]），且不进任何备份。
 *
 * 用 [Cipher] 的 `AES/CBC/PKCS5Padding`：在 Android 上它对 AES 就是 PKCS#7，
 * 与服务端一致。
 */
internal object XuexitongCrypto {

    private const val KEY = "u2oh6Vu^HWe4_AES"

    /** 明文 → 服务端期望的 Base64 密文；失败返回空串（调用方当成"输入不可用"处理） */
    fun encrypt(raw: String): String = runCatching {
        val keyBytes = KEY.toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(keyBytes, "AES"),
            IvParameterSpec(keyBytes),
        )
        Base64.encodeToString(cipher.doFinal(raw.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }.getOrDefault("")
}
