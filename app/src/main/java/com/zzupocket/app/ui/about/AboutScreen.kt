package com.zzupocket.app.ui.about

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.zzupocket.app.BuildConfig
import com.zzupocket.app.R
import com.zzupocket.app.ui.components.GlassCard
import kotlinx.coroutines.launch

/**
 * 「关于」页：**这个 App 是什么、去哪下新版本、代码从哪来、怎么用你的数据**。
 *
 * 顺序按使用频率排：先放 App 身份（图标 / 名字 / 版本 / 作者）与三个操作入口
 * （检查更新、开源许可、第三方仓库下载），再放简介与警示类长文本。
 *
 * 广东科贸职业学院版：所有数据直接来自学校系统
 * （aic.gdkm.edu.cn 统一身份认证 / jw.gdkm.edu.cn 教务），没有自建服务器。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("关于") },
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
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppIdentity()

            UpdateCard()

            LinkRow(
                title = "开源许可",
                subtitle = "GitHub@3beuml-ZZUPocket 提供开源代码",
                onClick = { openUrl(context, UpdateChecker.OPEN_SOURCE_URL) },
            ) {
                AppIconBadge(size = 32.dp)
            }

            LinkRow(
                title = "第三方仓库下载",
                subtitle = "123 云盘备用下载（国内更快）",
                onClick = { openUrl(context, UpdateChecker.THIRD_PARTY_URL) },
            ) {
                Icon(
                    Icons.Filled.Download,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }

            AboutCard("简介") {
                Text(
                    text = "把广东科贸职业学院分散的网页系统（统一身份认证、教务课表、成绩、学籍、" +
                        "图书馆、缴费）整理成一个原生 Android App。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            AboutCard("数据与隐私") {
                Bullet("不保存你的密码。密码只提交给学校的登录页，本机仅保存加密后的会话 Cookie。")
                Bullet("课表、成绩缓存、专注记录等数据只存在本机数据库，没有自建服务器，也不会上传。")
                Bullet("退出登录会清除本机会话；卸载 App 会一并清掉所有本地数据。")
                Bullet("只读接口：不做选课退课，缴费在学校原版网页里完成，App 不经手支付。")
            }

            AboutCard("数据从哪来") {
                Bullet("登录一：广东科贸职业学院统一身份认证（aic.gdkm.edu.cn/cas_server），票据换教务会话。")
                Bullet("登录二：AIC 智能校园门户（aic.gdkm.edu.cn/log/eight）；统一认证被拒时才走这条。")
                Bullet("课表 / 成绩 / 学籍：教务系统（jw.gdkm.edu.cn/jsxsd），按学校页面解析。")
                Bullet("考试 / 培养方案 / 评教 / 选课 / 空教室 / 改密：直接打开学校原版页面，会话已带进网页。")
                Bullet("图书馆 / 校园统一支付平台 / 宿舍水电：内嵌学校与完美校园原版网页。")
            }

            AboutCard("警示与说明") {
                Bullet("本 App 为个人学习工具，与学校官方无关；数据以学校系统显示为准。")
                Bullet("学校系统改版时会尽力跟进；解析异常会在界面上明确提示，不会静默出错。")
                Bullet("除「检查更新」会读 GitHub 的公开版本号外，App 不向学校以外的服务器发送任何内容。")
                Bullet("请勿把本 App 用于选课抢课、刷课等违反校纪的用途。")
            }

            Text(
                text = "版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 24.dp),
            )
        }
    }
}

/** 图标 + 名字 + 版本 + 作者，居中的身份块。 */
@Composable
private fun AppIdentity() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AppIconBadge(size = 84.dp)
        Spacer(Modifier.height(2.dp))
        Text("GKZU", style = MaterialTheme.typography.headlineSmall)
        Text(
            text = "版本 ${BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = "作者 XuShan",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 把自适应图标拆成「底色块 + 前景矢量」画出来。
 *
 * `R.mipmap.ic_launcher` 是 adaptive-icon XML，Compose 的 `painterResource` 吃不了
 * （它不是 Bitmap/Vector），所以直接取它的两层资源自己拼。
 */
@Composable
private fun AppIconBadge(size: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.24f))
            .background(colorResource(R.color.ic_launcher_background)),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            modifier = Modifier.size(size),
        )
    }
}

/** 检查更新卡片：右边一颗按钮，状态全写在同一行副标题里。 */
@Composable
private fun UpdateCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("等 XuShan 佛系更新") }
    var newTag by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }

    GlassCard(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("检查更新", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when {
                busy -> CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.dp,
                )

                // 有新版就去 Release 页下载；检查失败也给个网页入口 —— GitHub API 在
                // 国内经常连不上，这时候用户自己去看一眼比只看一行报错有用。
                newTag != null || failed -> OutlinedButton(
                    onClick = { openUrl(context, UpdateChecker.RELEASES_PAGE) },
                ) {
                    Text(if (newTag != null) "去下载" else "去网页看")
                }

                else -> OutlinedButton(
                    onClick = {
                        busy = true
                        scope.launch {
                            val info = UpdateChecker.check(BuildConfig.VERSION_NAME)
                            newTag = if (info.hasUpdate) info.latestTag else null
                            failed = info.latestTag == null
                            note = info.note
                            busy = false
                        }
                    },
                ) {
                    Text("检查")
                }
            }
        }
    }
}

/** 一行「图标 + 标题 + 副标题 + 箭头」的跳转入口。 */
@Composable
private fun LinkRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    GlassCard(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            icon()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AboutCard(title: String, content: @Composable () -> Unit) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            content()
        }
    }
}

@Composable
private fun Bullet(text: String) {
    Text(
        text = "· $text",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** 没有浏览器/链接格式坏了也不能崩，直接吞掉。 */
private fun openUrl(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    runCatching { context.startActivity(intent) }
}
