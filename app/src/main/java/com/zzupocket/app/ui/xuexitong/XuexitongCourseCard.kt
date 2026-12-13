package com.zzupocket.app.ui.xuexitong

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zzupocket.app.data.xuexitong.NoticeCategory
import com.zzupocket.app.data.xuexitong.XuexitongNotice
import com.zzupocket.app.ui.components.GlassCard

/**
 * 课程页顶部的「学习通中心」卡片。
 *
 * 布局按用户给的效果图：**整宽圆角白卡**，四段式 ——
 * ```
 * 未连接                        ●   ← 状态标签 + 右缘未读圆点
 * 连接学习通，自动聚合作业与课…      ▍  ← 一行加粗主标题 + 红色竖条
 * [暂无待办]              展开中心 › ← 左侧计数胶囊 + 右侧展开入口
 * ```
 * 未连接时主标题是引导文案，连接后换成最近一条待办的标题；点击整卡展开中心。
 *
 * @param notices 已连接时传入待办列表（调用方已按未读 + 时间排序）
 * @param connected 是否已登录学习通
 */
@Composable
fun XuexitongCourseCard(
    connected: Boolean,
    notices: List<XuexitongNotice>,
    unreadCount: Int,
    /** 真实待办条数（[notices] 可能只是前几条摘要，不能拿它的 size 当总数） */
    todoCount: Int = unreadCount,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val headline = if (!connected) {
        "连接学习通，自动聚合作业与课程通知"
    } else if (notices.isEmpty()) {
        "学习通已连接，暂无新的作业与通知"
    } else {
        notices.first().displayTitle.ifBlank { "学习通有新的课程通知" }
    }
    val badge = when {
        !connected -> "未连接"
        todoCount > 0 -> "${notices.firstOrNull()?.category?.label ?: "待办"} · $todoCount 条待处理"
        unreadCount > 0 -> "$unreadCount 条未读"
        else -> "已连接 · 暂无待办"
    }

    GlassCard(modifier = modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpen)
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                // ── 第 1 行：状态标签 ──────────────────────────────────
                Text(
                    text = if (connected) "已连接" else "未连接",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))

                // ── 第 2 行：主标题（一行省略，与截图一致）──────────────
                Text(
                    text = headline,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(12.dp))

                // ── 第 3 行：左侧计数胶囊 + 右侧展开 ────────────────────
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CountChip(
                        text = when {
                            !connected -> "暂无待办"
                            todoCount > 0 -> "$todoCount 条待办"
                            unreadCount > 0 -> "$unreadCount 条未读"
                            else -> "暂无待办"
                        },
                        // 有真实待办时用主题色，否则保持中性灰（别让"暂无"看着像警告）
                        highlight = connected && (todoCount > 0 || unreadCount > 0),
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "展开中心",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // ── 右缘：未读圆点 + 红色竖条（截图里的视觉信号）──────────
            Spacer(Modifier.width(12.dp))
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.width(18.dp),
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            if (connected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                        ),
                )
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .width(4.dp)
                        .height(30.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            if (connected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                        ),
                )
            }
        }
    }
}

/** 卡片里的小胶囊（截图左下的「暂无待办」） */
@Composable
private fun CountChip(text: String, highlight: Boolean) {
    val bg = if (highlight) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
    }
    val fg = if (highlight) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1)
    }
}

/** 类型徽标：作业 / 签到 / 公告 / 通知 */
@Composable
fun CategoryBadge(category: NoticeCategory, modifier: Modifier = Modifier) {
    val color = when (category) {
        NoticeCategory.HOMEWORK -> MaterialTheme.colorScheme.error
        NoticeCategory.SIGNIN -> MaterialTheme.colorScheme.tertiary
        NoticeCategory.ANNOUNCEMENT -> MaterialTheme.colorScheme.primary
        NoticeCategory.OTHER -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            category.label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
        )
    }
}
