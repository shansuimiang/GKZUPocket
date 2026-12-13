package com.zzupocket.app.ui.gdkm.academic

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.DonutLarge
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.Grade
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.MiscellaneousServices
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.data.gdkm.academic.AcademicCategory
import com.zzupocket.app.data.gdkm.academic.AcademicFeature
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.nav.DOCK_CLEARANCE

private data class AcademicEntry(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
)

/** 教务原生入口首页：分类胶囊 + 圆角卡片，不使用学校网页作为内容页。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AcademicScreen(
    onOpenLogin: () -> Unit,
    onOpenGrades: () -> Unit,
    onOpenStudentInfo: () -> Unit,
    onOpenEmptyClassroom: () -> Unit,
    onOpenSxqn: () -> Unit,
    onOpenFeature: (AcademicFeature) -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf(AcademicCategory.GRADES) }
    var loggedIn by remember { mutableStateOf(AppGraph.authRepository.isLoggedIn()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        loggedIn = AppGraph.authRepository.isLoggedIn()
    }

    Scaffold(topBar = { TopAppBar(title = { Text("教务") }) }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 16.dp, end = 16.dp, top = 8.dp, bottom = DOCK_CLEARANCE,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AcademicCategory.entries.forEach { category ->
                        FilterChip(
                            selected = selected == category,
                            onClick = { selected = category },
                            shape = CircleShape,
                            leadingIcon = {
                                Icon(category.icon(), contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            label = { Text(category.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        )
                    }
                }
            }

            if (!loggedIn) {
                item {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("登录后查询本人教务数据", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "成绩、考试和学籍等信息只从学校教务系统读取，查询结果在原生页面展示。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(onClick = onOpenLogin) { Text("去登录") }
                        }
                    }
                }
            }

            item {
                val entries = buildList {
                    when (selected) {
                        AcademicCategory.GRADES -> add(
                            AcademicEntry("课程成绩", "各学期成绩、平均分、绩点与学分", Icons.Filled.Grade, onOpenGrades),
                        )
                        AcademicCategory.CLASSROOM -> add(
                            AcademicEntry("空教室查询", "按校区、教学楼、周次和节次查询", Icons.Filled.MeetingRoom, onOpenEmptyClassroom),
                        )
                        AcademicCategory.PROFILE -> add(
                            AcademicEntry("学籍卡片", "学号、院系、专业、班级和学籍状态", Icons.Filled.AccountCircle, onOpenStudentInfo),
                        )
                        AcademicCategory.SXQN -> add(
                            AcademicEntry(
                                "十项全能成长报告",
                                "成长总分、五育积分、分项排名、积分动态与参与活动",
                                Icons.Filled.WorkspacePremium,
                                onOpenSxqn,
                            ),
                        )
                        else -> Unit
                    }
                    AcademicFeature.entries.filter { it.category == selected }.forEach { feature ->
                        add(AcademicEntry(feature.title, feature.subtitle, selected.icon()) { onOpenFeature(feature) })
                    }
                }
                AcademicSectionCard(selected = selected, entries = entries)
            }
            item { Spacer(Modifier.height(4.dp)) }
        }
    }
}

@Composable
private fun AcademicSectionCard(selected: AcademicCategory, entries: List<AcademicEntry>) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        selected.icon(),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(27.dp),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(selected.label, style = MaterialTheme.typography.titleLarge)
                    Text(
                        selected.description(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            entries.forEach { entry ->
                ListItem(
                    headlineContent = { Text(entry.title) },
                    supportingContent = {
                        Text(
                            entry.subtitle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    leadingContent = {
                        Icon(entry.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    },
                    trailingContent = {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.outline,
                        )
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clip(MaterialTheme.shapes.medium).clickable(onClick = entry.onClick),
                )
            }
        }
    }
}

private fun AcademicCategory.icon(): ImageVector = when (this) {
    AcademicCategory.GRADES -> Icons.Filled.EmojiEvents
    AcademicCategory.EXAMS -> Icons.Filled.EventAvailable
    AcademicCategory.CREDITS -> Icons.Filled.DonutLarge
    AcademicCategory.CLASSROOM -> Icons.Filled.MeetingRoom
    AcademicCategory.PROFILE -> Icons.Filled.School
    AcademicCategory.SXQN -> Icons.Filled.WorkspacePremium
    AcademicCategory.SERVICES -> Icons.Filled.MiscellaneousServices
}

private fun AcademicCategory.description(): String = when (this) {
    AcademicCategory.GRADES -> "成绩与等级考试 · 原生只读查询"
    AcademicCategory.EXAMS -> "考试安排与调停课信息"
    AcademicCategory.CREDITS -> "学分进度、培养计划与毕业情况"
    AcademicCategory.CLASSROOM -> "空教室、授课安排与借用记录"
    AcademicCategory.PROFILE -> "学籍卡片、预警和异动记录"
    AcademicCategory.SXQN -> "第二课堂成长积分 · 五育报告与活动记录"
    AcademicCategory.SERVICES -> "选课结果、考勤、教材、缴费与通知"
}
