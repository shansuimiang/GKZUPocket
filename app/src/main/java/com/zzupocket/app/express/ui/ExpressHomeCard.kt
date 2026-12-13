package com.zzupocket.app.express.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.zzupocket.app.ui.components.GlassCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 首页「快递」入口卡片（TodayScreen 的模块列表里直接渲染）。
 *
 * 容器用宿主 App 统一的 [GlassCard]，和成绩 / 图书馆 / 宿舍水电那几张卡是同一套观感。
 *
 * 设计要点：**不创建 ExpressViewModel**，因此首页不会触发任何网络请求；
 * 角标数量来自快递页上一次刷新写入的本地缓存（见 ExpressViewModel 的 home_wait_count），
 * 点击后进入独立快递页，由快递页自己刷新。
 *
 * @param onOpen 点击卡片跳转快递页
 */
@Composable
fun ExpressHomeCard(
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "快递",
    subtitle: String = "顺丰 · 淘宝 · 拼多多 · 京东 取件码聚合",
) {
    val context = LocalContext.current
    // 从快递页返回首页时重读一次：角标是快递页刷新后写进 SharedPreferences 的
    var badge by remember(context) { mutableStateOf(readHomeBadge(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { badge = readHomeBadge(context) }

    GlassCard(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(42.dp)
                    .background(
                        MaterialTheme.colorScheme.primaryContainer,
                        RoundedCornerShape(14.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Inventory2,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (badge.count > 0) {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier
                                .background(
                                    MaterialTheme.colorScheme.primary,
                                    RoundedCornerShape(9.dp),
                                )
                                .padding(horizontal = 7.dp, vertical = 1.dp),
                        ) {
                            Text(
                                "${badge.count} 待取",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                    }
                }
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (badge.updatedAt > 0) {
                    Text(
                        "更新于 ${fmt(badge.updatedAt)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

private data class HomeBadge(val count: Int, val updatedAt: Long)

private fun readHomeBadge(context: Context): HomeBadge {
    // 与 ExpressViewModel 的 PREFS_NAME 保持一致；读不到就当没有角标
    val prefs = context.getSharedPreferences("express_tracked", Context.MODE_PRIVATE)
    return HomeBadge(
        count = prefs.getInt("home_wait_count", 0),
        updatedAt = prefs.getLong("home_updated_at", 0L),
    )
}

private fun fmt(ts: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(ts))
