package com.zzupocket.app.ui.xuexitong

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.data.xuexitong.NoticeCategory
import com.zzupocket.app.data.xuexitong.XuexitongFormat
import com.zzupocket.app.data.xuexitong.XuexitongNotice
import com.zzupocket.app.ui.components.GlassCard

/**
 * 学习通中心：作业 / 签到 / 公告的只读聚合列表。
 *
 * 与学校教务完全解耦（两套账号）。这里**不代交作业、不代签到**：
 * 点一条只是看全文 + 在本机标已读，真正的提交仍然要去学习通 App。
 *
 * @param onOpenAccount 「未连接」时点按钮去登录
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun XuexitongCenterScreen(
    onBack: () -> Unit,
    onOpenAccount: () -> Unit,
    vm: XuexitongViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var detail by remember { mutableStateOf<XuexitongNotice?>(null) }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Column {
                        Text("学习通", fontWeight = FontWeight.SemiBold)
                        if (state.connected) {
                            Text(
                                text = if (state.unreadCount > 0) {
                                    "${state.account} · ${state.unreadCount} 条未读"
                                } else {
                                    "${state.account} · 全部已读"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { vm.refresh() }, enabled = !state.refreshing) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新")
                    }
                    IconButton(onClick = onOpenAccount) {
                        Icon(Icons.Filled.AccountCircle, contentDescription = "学习通账号")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.refreshing || state.loading) {
                Text(
                    text = if (state.loading) "正在读取学习通…" else "正在刷新…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }
            state.notice?.let { msg ->
                Text(
                    text = "$msg（点一下收起）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { vm.dismissNotice() }
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }

            when {
                !state.connected -> ConnectGuide(onOpenAccount = onOpenAccount)

                state.notices.isEmpty() -> EmptyBlock(
                    loading = state.loading,
                    lastFetchAt = state.lastFetchAt,
                    onRefresh = { vm.refresh() },
                )

                else -> {
                    CategoryFilterRow(selected = state.filter, onPick = vm::setFilter)
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "共 ${state.visible.size} 条",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.weight(1f))
                        if (state.unreadCount > 0) {
                            Text(
                                text = "全部标为已读",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clickable { vm.markAllRead() }
                                    .padding(4.dp),
                            )
                        }
                    }
                    LazyColumn(
                        // 必须吃满剩余高度：Column 里不挂 weight 的话，
                        // 列表会被父级约束裁掉尾部（最后几条永远滚不到）
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.visible, key = { it.id }) { notice ->
                            NoticeRow(
                                notice = notice,
                                onClick = {
                                    vm.markRead(notice)
                                    detail = notice
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    detail?.let { notice ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { detail = null },
            sheetState = sheetState,
        ) {
            NoticeDetail(notice)
        }
    }
}

/** 分类筛选：全部 / 作业 / 签到 / 公告 / 通知 */
@Composable
private fun CategoryFilterRow(
    selected: NoticeCategory?,
    onPick: (NoticeCategory?) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = selected == null,
            onClick = { onPick(null) },
            label = { Text("全部") },
        )
        NoticeCategory.entries.forEach { category ->
            FilterChip(
                selected = selected == category,
                onClick = { onPick(if (selected == category) null else category) },
                label = { Text(category.label) },
            )
        }
    }
}

/** 列表一行：类型徽标 + 标题 + 预览 + 时间 */
@Composable
private fun NoticeRow(notice: XuexitongNotice, onClick: () -> Unit) {
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(Modifier.fillMaxWidth().padding(14.dp)) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CategoryBadge(notice.category)
                    notice.deadline?.let { due ->
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "截止 $due",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    val when_ = when {
                        notice.timeMillis > 0 -> XuexitongFormat.shortTime(notice.timeMillis)
                        else -> notice.timeText
                    }
                    if (when_.isNotBlank()) {
                        Text(
                            text = when_,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = notice.displayTitle.ifBlank { notice.title },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (notice.serverUnread) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val preview = notice.preview
                if (preview.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (notice.senderLabel.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = notice.senderLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
            if (notice.serverUnread) {
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier
                        .padding(top = 6.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.error),
                )
            }
        }
    }
}

/** 详情：接口返回的 content 已是全文，这里不再发请求 */
@Composable
private fun NoticeDetail(notice: XuexitongNotice) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, bottom = 32.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CategoryBadge(notice.category)
            Spacer(Modifier.width(8.dp))
            Text(
                text = notice.senderLabel.ifBlank { "学习通" },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            val when_ = when {
                notice.timeMillis > 0 -> XuexitongFormat.shortTime(notice.timeMillis)
                else -> notice.timeText
            }
            if (when_.isNotBlank()) {
                Text(
                    text = when_,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = notice.displayTitle.ifBlank { notice.title },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        notice.deadline?.let { due ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = "截止时间：$due",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(12.dp))
        val body = XuexitongFormat.cleanContent(
            notice.content,
            notice.title,
            notice.attachmentName,
        )
        Text(
            text = body.ifBlank { "（这条通知没有正文，请到学习通 App 里查看）" },
            style = MaterialTheme.typography.bodyMedium,
        )
        if (notice.attachmentName.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    text = "附件：${notice.attachmentName}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = "本页只做展示，交作业 / 签到请到学习通 App 内完成。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline,
        )
    }
}

/** 未连接：不假装有数据，直接给一条登录引导 */
@Composable
private fun ConnectGuide(onOpenAccount: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                Text(
                    text = "还没有连接学习通",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "用学习通的手机号 / 学号登录后，课程页顶部会自动聚合作业、签到与课程通知。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(14.dp))
                Button(onClick = onOpenAccount) { Text("连接学习通账号") }
            }
        }
    }
}

// 必须是 ColumnScope 扩展：内部用 weight(1f) 吃掉列表区域的剩余高度
@Composable
private fun ColumnScope.EmptyBlock(loading: Boolean, lastFetchAt: Long, onRefresh: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().weight(1f).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (loading) {
            CircularProgressIndicator()
            Spacer(Modifier.height(12.dp))
            Text("正在读取学习通…", style = MaterialTheme.typography.bodySmall)
        } else {
            Text(
                text = "暂无作业与通知",
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (lastFetchAt > 0) {
                    "上次刷新 ${XuexitongFormat.shortTime(lastFetchAt)}"
                } else {
                    "点下面按钮拉取一次"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))
            OutlinedButton(onClick = onRefresh) { Text("刷新") }
        }
    }
}
