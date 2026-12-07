package com.zzupocket.app.ui.about

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.zzupocket.app.data.prefs.UiPrefsStore
import kotlinx.coroutines.flow.first

/**
 * 启动时的「每天查一次更新」。
 *
 * 为什么要有节制：
 *  - GitHub 未认证 API 的限额是**每小时 60 次**，每次冷启动都查会白白烧限额；
 *  - 查更新要联网，用户没要的时候不该动流量（这个 App 的其他请求都是用户主动触发的）。
 * 所以间隔 24 小时，时间锚点存在 DataStore（`updateCheckedAt`），失败也算"查过了"。
 *
 * 弹窗策略：同一个版本只弹一次（`updateSkippedTag`）。用户点过「稍后」，
 * 今天之内再进来就不会被同一个弹窗反复糊脸 —— 想看的时候「关于」页随时能手动查。
 */
object AutoUpdateCheck {

    /** 两次自动检查之间的最小间隔 */
    private const val INTERVAL_MS = 24L * 60 * 60 * 1000

    /** 要弹给用户的新版本 */
    data class Prompt(val tag: String, val note: String)

    /**
     * 需要的时候查一次。
     *
     * @return null = 不用打扰用户（离上次不到 24 小时 / 没新版本 / 这个版本已经点了稍后）
     */
    suspend fun maybeCheck(prefs: UiPrefsStore, currentVersion: String): Prompt? {
        val p = prefs.flow.first()
        val now = System.currentTimeMillis()
        if (p.updateCheckedAt > 0 && now - p.updateCheckedAt < INTERVAL_MS) return null

        val info = UpdateChecker.check(currentVersion)
        // 不管有没有新版本都记时间：否则没发版的时候每次启动都要打一次 GitHub
        prefs.setUpdateCheck(now)
        if (!info.hasUpdate) return null

        val tag = info.latestTag?.takeIf { it.isNotBlank() } ?: return null
        if (tag == p.updateSkippedTag) return null
        return Prompt(tag = tag, note = info.note)
    }

    /** 用户点了「稍后」：记住这个 tag，当天不再为它弹窗 */
    suspend fun skip(prefs: UiPrefsStore, tag: String) {
        prefs.setUpdateCheck(System.currentTimeMillis(), skippedTag = tag)
    }
}

/**
 * 发现新版本时的弹窗。
 *
 * 刻意只有两个按钮：「去下载」和「稍后」。不写"忽略这个版本" ——
 * 这个 App 的发版节奏很慢，忽略一次就等于永久不知道。
 */
@Composable
fun UpdateAvailableDialog(
    prompt: AutoUpdateCheck.Prompt,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("发现新版本 ${prompt.tag}") },
        text = {
            Text(
                "当前版本 ${com.zzupocket.app.BuildConfig.VERSION_NAME}。" +
                    "新版本已发布在 GitHub，点「去下载」打开 Release 页面。",
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(onClick = onDownload) { Text("去下载") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("稍后") }
        },
    )
}
