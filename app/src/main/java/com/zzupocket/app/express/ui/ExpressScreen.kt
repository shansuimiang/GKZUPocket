package com.zzupocket.app.express.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.zzupocket.app.express.ExpressTab
import com.zzupocket.app.express.ExpressUiState
import com.zzupocket.app.express.ExpressViewModel
import com.zzupocket.app.express.StationGroup
import com.zzupocket.app.express.core.model.ExpressDetail
import com.zzupocket.app.express.core.model.ExpressItem
import com.zzupocket.app.express.core.model.ExpressStatus
import com.zzupocket.app.express.core.model.PickupCode
import com.zzupocket.app.express.core.model.Platform
import com.zzupocket.app.express.core.model.TrackPoint
import com.zzupocket.app.express.sms.SmsCodeExtractor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 平台标识色（仅用于小圆点/徽标，跟随项目 Material3 主题，不引入第三方品牌资源） */
private fun Platform.badgeColor(): Color = when (this) {
    Platform.PDD -> Color(0xFFE02E24)
    Platform.TAOBAO -> Color(0xFFFF5000)
    Platform.JD -> Color(0xFFE1251B)
    Platform.SF -> Color(0xFF1B1B1B)
}

/**
 * 快递页（原 MaShangQu `ExpressScreen` 的等价实现）。
 *
 * 差异说明（其余功能一致）：
 * - 入口由宿主 App 导航提供，返回键走 [onBack]；
 * - 账号登录收敛到右上角「账号」入口（原为底部「我的」页），登录能力不减；
 * - 商品图/入库图不加载网络图片（宿主未引入图片库），改用平台色占位图标。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpressScreen(
    onBack: () -> Unit,
    onOpenAccount: () -> Unit,
    onOpenIdCode: () -> Unit = {},
    viewModel: ExpressViewModel = viewModel(),
) {
    val ui by viewModel.ui.collectAsState()
    val context = LocalContext.current
    val copy: (String) -> Unit = rememberCopy(context)
    var waybill by remember { mutableStateOf("") }
    var suffixInput by remember { mutableStateOf("") }

    LaunchedEffectOnce { viewModel.loadSmsPickups() }

    Scaffold { inner ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(inner)
                .background(MaterialTheme.colorScheme.background),
        ) {
            ExpressHeader(
                onBack = onBack,
                onRefresh = { viewModel.refresh(force = true) },
                onOpenAccount = onOpenAccount,
                onOpenIdCode = onOpenIdCode,
                loading = ui.loading,
            )

            // 运单号查询
            OutlinedTextField(
                value = waybill,
                onValueChange = { waybill = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                placeholder = { Text("输入运单号查取件码（顺丰 / 圆通等）") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    Row {
                        if (waybill.isNotEmpty()) {
                            IconButton(onClick = { waybill = "" }) {
                                Icon(Icons.Filled.Close, contentDescription = "清空")
                            }
                        }
                        TextButton(
                            onClick = {
                                viewModel.lookupByTrackingNo(waybill)
                            },
                            enabled = waybill.isNotBlank() && !ui.searching,
                        ) { Text("查询") }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = { viewModel.lookupByTrackingNo(waybill) },
                ),
            )

            // 未登录提示
            if (ui.loggedInPlatforms.isEmpty()) {
                Card(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    ),
                ) {
                    Row(
                        Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("还没登录快递平台", fontWeight = FontWeight.SemiBold)
                            Text(
                                "登录后可自动汇总顺丰 / 淘宝 / 拼多多 / 京东的包裹与取件码",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                        Button(onClick = onOpenAccount) { Text("去登录") }
                    }
                }
            } else if (ui.loggedInPlatforms.size < 4) {
                val missing = listOf(Platform.SF, Platform.TAOBAO, Platform.PDD, Platform.JD)
                    .filterNot { it in ui.loggedInPlatforms }
                    .joinToString("、") { it.label }
                Text(
                    "未登录：$missing（可点右上角账号补充）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }

            // 查询结果
            ui.searchResult?.let { code ->
                PickupCodeCard(code = code, copy = copy, onClose = viewModel::clearSearchResult)
            }
            ui.searchNotice?.let { notice ->
                if (ui.needSuffixFor == null) {
                    Text(
                        notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                    )
                }
            }
            if (ui.searching) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }

            // 分段 tabs
            SegmentTabs(
                current = ui.tab,
                counts = ExpressTab.entries.associateWith { ui.countOf(it) },
                onSelect = viewModel::setTab,
            )

            // 平台筛选
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Platform.entries.forEach { p ->
                    FilterChip(
                        selected = p in ui.platformFilter,
                        onClick = { viewModel.togglePlatformFilter(p) },
                        label = { Text(p.label) },
                    )
                }
            }

            when {
                ui.loading && ui.currentGroups.isEmpty() -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator() }

                // 未登录时上面已经有「去登录」卡片了，这里不再叠一条同样意思的错误 + 重试
                ui.error != null && ui.currentGroups.isEmpty() && ui.loggedInPlatforms.isNotEmpty() -> Column(
                    Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        ui.error ?: "未知错误",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = { viewModel.refresh(force = true) }) { Text("重试") }
                }

                ui.currentGroups.isEmpty() -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Filled.Inventory2,
                            contentDescription = null,
                            Modifier.size(44.dp),
                            tint = MaterialTheme.colorScheme.outline,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            when (ui.tab) {
                                ExpressTab.WAIT -> "暂无待取件包裹"
                                ExpressTab.TRANSIT -> "暂无运输中的包裹"
                                ExpressTab.PICKED -> "暂无已签收包裹"
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                else -> LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    // 短信取件码（仅在待取件分段顶部展示）
                    if (ui.tab == ExpressTab.WAIT && ui.smsPickups.isNotEmpty()) {
                        item {
                            Text(
                                "短信取件码（本机提取）",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 4.dp),
                            )
                        }
                        items(ui.smsPickups, key = { "sms-${it.id}" }) { p ->
                            SmsPickupRow(
                                pickup = p,
                                picked = p.id in ui.smsPickedIds,
                                copy = copy,
                                onPicked = { viewModel.markSmsPicked(p.id) },
                                onDelete = { viewModel.deleteSmsPickup(p.id) },
                            )
                        }
                        item { Spacer(Modifier.height(8.dp)) }
                    }

                    ui.currentGroups.forEach { group ->
                        item(key = "g-${group.stationName}") {
                            StationHeader(group)
                        }
                        items(group.items, key = { "${it.platform.name}-${it.id}" }) { item ->
                            ExpressItemRow(
                                item = item,
                                copy = copy,
                                onMarkPicked = { viewModel.markPicked(item) },
                                onOpenDetail = { viewModel.loadDetail(item) },
                                showMarkPicked = ui.tab == ExpressTab.WAIT,
                            )
                        }
                    }
                }
            }
        }
    }

    // 详情弹窗
    ui.detailFor?.let { item ->
        ExpressDetailSheet(
            item = item,
            detail = ui.detail,
            loading = ui.detailLoading,
            error = ui.detailError,
            onDismiss = viewModel::dismissDetail,
        )
    }

    // 手机尾号验证
    ui.needSuffixFor?.let { no ->
        AlertDialog(
            onDismissRequest = viewModel::dismissSuffix,
            title = { Text("验证收件手机尾号") },
            text = {
                Column {
                    Text("运单 $no 不在列表中，请输入收件手机后 4 位：")
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = suffixInput,
                        onValueChange = { v -> suffixInput = v.filter { it.isDigit() }.take(4) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.lookupWithSuffix(suffixInput)
                        suffixInput = ""
                    },
                ) { Text("查询") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissSuffix) { Text("取消") }
            },
        )
    }
}

@Composable
private fun ExpressHeader(
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenAccount: () -> Unit,
    onOpenIdCode: () -> Unit,
    loading: Boolean,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
        }
        Column(Modifier.weight(1f)) {
            Text("快递", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "多平台取件码聚合",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (loading) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        }
        IconButton(onClick = onRefresh) {
            Icon(Icons.Filled.Refresh, contentDescription = "刷新")
        }
        IconButton(onClick = onOpenIdCode) {
            Icon(Icons.Filled.QrCode2, contentDescription = "身份码")
        }
        IconButton(onClick = onOpenAccount) {
            Icon(Icons.Filled.AccountCircle, contentDescription = "账号")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SegmentTabs(
    current: ExpressTab,
    counts: Map<ExpressTab, Int>,
    onSelect: (ExpressTab) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ExpressTab.entries.forEach { tab ->
            val selected = tab == current
            Surface(
                onClick = { onSelect(tab) },
                shape = RoundedCornerShape(12.dp),
                color = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.weight(1f),
            ) {
                Column(
                    Modifier.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        tab.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "${counts[tab] ?: 0}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun StationHeader(group: StationGroup) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Filled.LocationOn,
            contentDescription = null,
            Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            group.stationName,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "${group.items.size} 件",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ExpressItemRow(
    item: ExpressItem,
    copy: (String) -> Unit,
    onMarkPicked: () -> Unit,
    onOpenDetail: () -> Unit,
    showMarkPicked: Boolean,
) {
    Card(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .clickable(onClick = onOpenDetail),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ExpressThumb(imageUrl = item.imageUrl, platform = item.platform, size = 44.dp)
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier
                        .size(8.dp)
                        .background(item.platform.badgeColor(), CircleShape),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    item.platform.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    statusLabel(item.status),
                    style = MaterialTheme.typography.labelSmall,
                    color = when (item.status) {
                        ExpressStatus.WAIT_PICKUP -> MaterialTheme.colorScheme.primary
                        ExpressStatus.PICKED, ExpressStatus.TIMEOUT -> MaterialTheme.colorScheme.outline
                        else -> MaterialTheme.colorScheme.tertiary
                    },
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                item.summary ?: item.trackingNo ?: "包裹",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            item.trackingNo?.let { no ->
                if (no != item.summary) {
                    Text(
                        "运单 $no",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item.stationAddress?.let { addr ->
                Text(
                    addr,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // 取件码（大字，可直接给店员看）
            val code = item.pickupCode
            if (!code.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        code,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { copy(code) }) {
                        Icon(
                            Icons.Filled.ContentCopy,
                            contentDescription = "复制取件码",
                            Modifier.size(20.dp),
                        )
                    }
                }
                if (item.pickupCodeSource != null) {
                    Text(
                        "取自 ${item.pickupCodeSource!!.label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (item.status == ExpressStatus.WAIT_PICKUP) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "暂无取件码，可点开详情或下拉刷新重试",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            ItemMetaRow(item)

            if (showMarkPicked) {
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onMarkPicked) {
                        Icon(Icons.Filled.Check, contentDescription = null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("标记已取出")
                    }
                }
            }
        }
    }
}

@Composable
private fun ItemMetaRow(item: ExpressItem) {
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA) }
    val parts = buildList {
        item.arrivedAt?.let { add("到站 ${fmt.format(Date(it))}") }
        item.fetchDeadline?.let { add("最迟取件 ${fmt.format(Date(it))}") }
    }
    if (parts.isEmpty()) return
    Spacer(Modifier.height(4.dp))
    Text(
        parts.joinToString(" · "),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun statusLabel(status: ExpressStatus): String = when (status) {
    ExpressStatus.WAIT_PICKUP -> "待取件"
    ExpressStatus.IN_TRANSIT -> "运输中"
    ExpressStatus.PICKED -> "已签收"
    ExpressStatus.TIMEOUT -> "已超时"
    ExpressStatus.UNKNOWN -> "未知"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpressDetailSheet(
    item: ExpressItem,
    detail: ExpressDetail?,
    loading: Boolean,
    error: String?,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ExpressThumb(
                    imageUrl = detail?.goodsImage ?: item.imageUrl,
                    platform = item.platform,
                    size = 48.dp,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        detail?.goodsName ?: item.summary ?: "包裹详情",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "运单 ${detail?.trackingNo ?: item.trackingNo ?: "-"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            when {
                loading -> Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                ) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }

                detail == null -> Column {
                    Text(
                        error ?: "该包裹暂不支持物流详情",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        buildString {
                            appendLine("状态：${statusLabel(item.status)}")
                            appendLine("驿站：${item.station}")
                            appendLine("取件码：${item.pickupCode ?: "暂无"}")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                else -> Column {
                    detail.statusDesc?.let {
                        Text(it, style = MaterialTheme.typography.titleSmall)
                    }
                    val facts = buildList {
                        detail.courier?.let { add("承运：$it") }
                        detail.fromTo?.let { add(it) }
                        detail.sender?.let { add("寄件人：$it") }
                        detail.receiver?.let { add("收件人：$it") }
                    }
                    facts.forEach {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    TrackTimeline(detail.tracks)
                }
            }
        }
    }
}

/**
 * 包裹缩略图：有图走 Coil（与上游一致），没图降级成平台色圆角块 + 平台首字，
 * 不占位、不闪烁。
 */
@Composable
private fun ExpressThumb(imageUrl: String?, platform: Platform, size: Dp) {
    val accent = platform.badgeColor()
    if (!imageUrl.isNullOrBlank()) {
        AsyncImage(
            model = imageUrl,
            contentDescription = null,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(10.dp)),
            contentScale = ContentScale.Crop,
        )
    } else {
        Box(
            Modifier
                .size(size)
                .clip(RoundedCornerShape(10.dp))
                .background(accent.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                platform.label.first().toString(),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = accent,
            )
        }
    }
}

@Composable
private fun TrackTimeline(tracks: List<TrackPoint>) {
    if (tracks.isEmpty()) {
        Text(
            "暂无物流轨迹",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Column {
        tracks.forEachIndexed { index, track ->
            Row(Modifier.fillMaxWidth()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier
                            .size(if (index == 0) 10.dp else 7.dp)
                            .background(
                                if (index == 0) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant,
                                CircleShape,
                            ),
                    )
                    if (index != tracks.lastIndex) {
                        Box(
                            Modifier
                                .width(1.dp)
                                .height(38.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant),
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.padding(bottom = 10.dp)) {
                    Text(
                        track.opName ?: track.description ?: "物流更新",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (index == 0) FontWeight.SemiBold else FontWeight.Normal,
                    )
                    track.description?.takeIf { it != track.opName }?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    track.opTime?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PickupCodeCard(code: PickupCode, copy: (String) -> Unit, onClose: () -> Unit) {
    Card(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${code.platform.label} · ${code.expressId}",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = "关闭", Modifier.size(18.dp))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    code.code,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { copy(code.code) }) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "复制")
                }
            }
            if (!code.qrContent.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                ExpressQrImage(
                    content = code.qrContent,
                    modifier = Modifier
                        .size(140.dp)
                        .align(Alignment.CenterHorizontally),
                )
                Text(
                    "扫码取件",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }
        }
    }
}

@Composable
private fun SmsPickupRow(
    pickup: SmsCodeExtractor.SmsPickup,
    picked: Boolean,
    copy: (String) -> Unit,
    onPicked: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    pickup.code,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (picked) MaterialTheme.colorScheme.outline
                    else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                AssistChip(onClick = { copy(pickup.code) }, label = { Text("复制") })
            }
            Text(
                listOfNotNull(
                    pickup.carrier.takeIf { it.isNotBlank() },
                    pickup.station.takeIf { it.isNotBlank() },
                ).joinToString(" · ").ifBlank { "短信取件" },
                style = MaterialTheme.typography.labelMedium,
            )
            Text(
                pickup.content,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = onDelete) { Text("删除") }
                if (!picked) TextButton(onClick = onPicked) { Text("已取") }
            }
        }
    }
}

@Composable
private fun rememberCopy(context: Context): (String) -> Unit {
    val cm = remember(context) {
        context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    }
    return remember(cm) {
        { text: String ->
            cm.setPrimaryClip(ClipData.newPlainText("取件码", text))
            Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
        }
    }
}

/** 首帧只执行一次（避免重复扫描短信） */
@Composable
private fun LaunchedEffectOnce(block: () -> Unit) {
    androidx.compose.runtime.LaunchedEffect(Unit) { block() }
}

/** 空态占位图标（列表为空时区分解读：有包裹但被筛选掉） */
@Suppress("unused")
private val EmptyPlaceholder = Icons.Filled.LocalShipping
