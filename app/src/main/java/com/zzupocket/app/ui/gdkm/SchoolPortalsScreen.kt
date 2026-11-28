package com.zzupocket.app.ui.gdkm

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.data.gdkm.GdkmPortals
import com.zzupocket.app.data.prefs.UiPrefs
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.nav.DOCK_CLEARANCE

/**
 * 教务 / 校园门户的**网页直达**入口列表（广东科贸职业学院）。
 *
 * 为什么要有这一页：正方 jsxsd 的功能有二十多个（考试、评教、选课、培养方案、空教室…），
 * 每个都写原生解析器不现实 —— 学校发版一次全部要跟着改。这里换个思路：
 * **把 App 里已经登录好的会话 Cookie 灌进内嵌浏览器，直接打开学校原版页面**。
 * 功能一个不少，学校改版也不会把 App 改崩，代价只是界面是学校原样网页。
 *
 * 原生页（课表 / 成绩 / 学籍）不在这页出现 —— 它们在「更多」里，走的是解析后的原生界面。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchoolPortalsScreen(
    onBack: () -> Unit,
    onOpen: (GdkmPortals.Entry) -> Unit,
) {
    // 「显示描述」是全局偏好：关掉后副标题全部收起，只留标题
    val prefs by AppGraph.uiPrefsStore.flow.collectAsStateWithLifecycle(initialValue = UiPrefs())

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("教务与校园门户") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(bottom = DOCK_CLEARANCE),
        ) {
            SectionTitle("教务系统（正方）")
            GlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Column {
                    GdkmPortals.academicWeb.forEach { entry ->
                        WebEntryRow(entry, prefs.showDescriptions, onOpen)
                    }
                }
            }

            SectionTitle("AIC 智能校园")
            GlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Column {
                    GdkmPortals.portalWeb.forEach { entry ->
                        WebEntryRow(entry, prefs.showDescriptions, onOpen)
                    }
                }
            }

            Text(
                "这些页面直接打开学校原版网站，用的是 App 里已经登录的会话；" +
                    "如果显示要重新登录，说明会话过期了，回「账号」重新登录一次即可。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 6.dp),
    )
}

@Composable
private fun WebEntryRow(
    entry: GdkmPortals.Entry,
    showDescriptions: Boolean,
    onOpen: (GdkmPortals.Entry) -> Unit,
) {
    ListItem(
        headlineContent = { Text(entry.title) },
        // 受「显示描述」开关控制：关掉后整行收成单行高度，不留空白
        supportingContent = if (showDescriptions) {
            {
                Text(
                    entry.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            null
        },
        leadingContent = {
            Icon(
                Icons.Filled.OpenInBrowser,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        trailingContent = {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
            )
        },
        modifier = Modifier.clickable { onOpen(entry) },
    )
}
