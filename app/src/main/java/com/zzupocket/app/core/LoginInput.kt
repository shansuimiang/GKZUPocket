package com.zzupocket.app.core

/**
 * 登录输入的"体检"。
 *
 * 为什么还需要它（换校之后依然成立）：学校统一认证（`aic.gdkm.edu.cn` 的 ASP.NET 表单）
 * 只接受**半角 ASCII** 的账号密码，而中文输入法在中文/全角状态下打出来的数字和字母是
 * **全角**的（`２０２６` vs `2026`），屏幕上几乎看不出区别。这类输入提交上去，
 * 学校只会回一句含糊的"账号或密码不正确"，用户完全无从理解。
 *
 * 所以必须在**提交之前**拦下来，并且告诉用户"到底是什么字符不对、怎么改"。
 */
object LoginInput {

    /** 输入长度上限（字节）。学号/密码远达不到，纯粹是防"粘贴了整段别的东西" */
    const val MAX_BYTES = 200

    sealed class Issue {
        abstract val message: String

        /** 能否靠"转为半角"修好（只有全角问题可以） */
        open val fixableByWidening: Boolean = false

        /** 全角 ASCII（！…～）或全角空格 —— 几乎一定是输入法状态问题 */
        object FullWidth : Issue() {
            override val message =
                "检测到全角字符（输入法处于中文/全角状态时打出来的）。学校认证只认半角，" +
                    "请切到英文输入法重输，或点下面的「转为半角」"
            override val fixableByWidening = true
        }

        /** 中文等非 ASCII 字符 */
        object NonAscii : Issue() {
            override val message =
                "检测到中文或其他非英文字符。学校认证只接受英文、数字和半角符号；" +
                    "可能是输入法自动联想/自动纠正带进来的，请逐字核对"
        }

        /** 过长 */
        class TooLong(val bytes: Int) : Issue() {
            override val message =
                "输入过长（$bytes 字节，上限 $MAX_BYTES 字节）。请检查是否粘贴了多余内容"
        }
    }

    /** 体检；返回 null 表示可以放心提交 */
    fun inspect(text: String): Issue? {
        if (text.isEmpty()) return null
        val bytes = text.toByteArray(Charsets.UTF_8).size
        if (bytes > MAX_BYTES) return Issue.TooLong(bytes)
        var hasNonAscii = false
        for (ch in text) {
            if (isFullWidthAscii(ch)) return Issue.FullWidth
            if (ch.code > 0x7F) hasNonAscii = true
        }
        return if (hasNonAscii) Issue.NonAscii else null
    }

    /** 全角 ASCII（！= U+FF01 … ～= U+FF5E）与全角空格（U+3000）；**中文不在此列** */
    private fun isFullWidthAscii(ch: Char): Boolean =
        ch.code in 0xFF01..0xFF5E || ch.code == 0x3000

    /**
     * 全角转半角：只动全角 ASCII 和全角空格，**中文原样保留**。
     *
     * 刻意做成"用户点一下才转"，不做自动转换 —— 万一真有人把全角字符设进密码里，
     * 自动转换会把正确的密码改坏。
     */
    fun toHalfWidth(text: String): String = buildString {
        text.forEach { ch ->
            when (val code = ch.code) {
                0x3000 -> append(' ')
                in 0xFF01..0xFF5E -> append((code - 0xFEE0).toChar())
                else -> append(ch)
            }
        }
    }
}
