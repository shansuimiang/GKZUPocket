# 科贸口袋 · GKZU

广东科贸职业学院（GDKM）的 Android 校园助手。把学校分散的几套网页系统整理成一个原生 App：
统一身份认证登录、教务课表、成绩、学籍、宿舍水电、网络报修，加上专注计时、桌面课表小组件等纯本地功能。

> 个人学习作品，**与学校官方无关**。数据一律以学校系统显示为准。
> 不保存密码，不经过任何第三方服务器（`README` 下方「隐私」一节把话说清楚）。

本仓库改编自 [3beuml/ZZUPocket](https://github.com/3beuml/ZZUPocket)（MIT），把原项目的接口层整体换成了广东科贸职业学院的，并重做了课表/成绩/学籍的解析与界面。原项目的版权声明保留在 [LICENSE](LICENSE)。

## 功能

| 模块 | 数据来源 | 形态 |
| --- | --- | --- |
| 登录 | `aic.gdkm.edu.cn/cas_server`（统一身份认证，ASP.NET 表单） | 原生 |
| 课表（周视图 / 今日时间线 / 桌面小组件） | `jw.gdkm.edu.cn/jsxsd/xskb/xskb_list.do`（正方教务，新版 `qz-weeklyTable`） | 原生解析 |
| 成绩查询 | `/jsxsd/kscj/cjcx_list`（JSON，按学期切换） | 原生解析 |
| 学籍信息 | `/jsxsd/grxx/xsxx`（layui 卡片表单） | 原生解析 |
| 当前教学周 | `/jsxsd/framework/xsMainV.htmlx`（`headerShowTime`） | 原生解析 |
| 宿舍水电 | 完美校园 `SWAEServlet`（`getstuindexpage` / `getbindroom`） | 原生解析 |
| 教务系统完整版（考试 / 培养方案 / 评教 / 选课 / 空教室） | 内嵌学校原版网页，自动带入会话 | WebView |
| AIC 智能校园 | `aic.gdkm.edu.cn/wxaic/...`（微信 OAuth） | 微信转场页 |
| 网络报修 | `xsbx.gdkm.edu.cn`（校内站，走 WebVPN + 统一认证） | WebView |
| 图书馆 / 校园统一支付平台 | 学校原版网页 | WebView |
| 专注计时 / 课表壁纸 / 课程提醒 | 纯本地（Room + WorkManager） | 原生 |
| 快递取件码 / 身份码（拼多多 · 淘宝 · 京东 · 顺丰） | 四平台 App 私有协议，登录态只加密存本机 | 原生 |

> 快递功能由 [MaShangQu-APP](https://github.com/njpemo/MaShangQu-APP) 整合而来，
> 入口在「首页 → 快递」。按需求只保留四个平台（**不含如意邻里**），细节见 [docs/express.md](docs/express.md)。

### 桌面小组件

| 组件 | 尺寸 | 内容 |
| --- | --- | --- |
| 下一节课 | 2×2 | 本节 + 下一节（今天上完了就顶明天） |
| 今明课表 | 4×2 | 左今天、右明天，整天一起列 |
| 一周课表 | 4×5 | 按节次对齐的 7 天网格 |
| 今日课程 | 4×2 | 左「正在上课 / 下一节」+ 进度，右当天全部；**点一下切换看哪一节** |

- 22:00 之后整块顺延到明天；今天明天整天都没课（周末/小长假）时，顺延到第一个有课的日子，列头写真实日期。
- 课程提醒：可设提前 5/10/15/20/30 分钟，通知栏显示课程名 + 教室 + 时间段。只在有课那天排下一个闹钟。

### 作息

学校是 **6 个大节 / 12 个小节**，一个大节含两个小节：

| 大节 | 小节 | 时间 |
| --- | --- | --- |
| 第一大节 | 01、02 | 08:30–10:00 |
| 第二大节 | 03、04 | 10:20–11:50 |
| 第三大节 | 05、06 | 14:00–15:20 |
| 第四大节 | 07、08 | 15:30–16:50 |
| 第五大节 | 09、10 | 18:30–19:50 |
| 第六大节 | 11、12 | 20:00–21:20 |

教务给的是小节号（`[1-4节]`），落库前统一折算成大节号（`(n+1)/2`），界面上永远 6 行。

## 隐私

- **不保存密码**。登录时账密只发往学校统一认证；本机只加密保存会话 Cookie（`EncryptedSharedPreferences`）。
- **没有自建服务器**。所有请求直连 `*.gdkm.edu.cn` / 完美校园；没有统计 SDK、没有崩溃上报。
- **仓库里没有任何人的身份凭据**。宿舍水电那条链接靠 `openid` + 学号认人，属于「谁拿到都能查你家用电」的凭据，所以代码里只放学校参数，每人自己长按卡片粘贴一次自己的链接；测试用的姓名/学号/身份证号/教师名全部是替换过的假数据。
- 会话 Cookie 失效后 App 会明确提示重新登录（学校会话没有自动续期）。

## 构建

环境：Android Studio（AGP 8.7.3）、JDK **21**（Gradle 8.14 不支持 JDK 25，Android Studio 自带 JBR 是 25，需另指一个 21）、Android SDK 36、minSdk 31。

```bash
# 1. SDK 路径（不要提交）
echo 'sdk.dir=/path/to/Android/Sdk' > local.properties

# 2. 编译 / 装到真机
./gradlew :app:assembleDebug
./gradlew :app:installDebug

# 3. 单元测试（287 例，纯离线）
./gradlew :app:testDebugUnitTest
```

- 依赖走阿里云镜像（见 `settings.gradle.kts`）。
- 界面只有中文，`resConfigs("zh")` 把其它语言资源裁掉，`assembleRelease` 开 R8 + 资源压缩，体积约 6 MB。
- 没有 `keystore.properties` 时 release 包用 debug 签名（**只能自己装**，不能上应用市场）。要正式签名就在仓库根放 `keystore.properties`（已 gitignore）：

```properties
storeFile=/绝对路径/release.jks
storePassword=…
keyAlias=…
keyPassword=…
```

- 真实网络用例默认跳过，需要时用环境变量开：

```powershell
$env:GDKM_LIVE='1'
$env:GDKM_LIVE_ACCOUNT='学号'
$env:GDKM_LIVE_PASSWORD='密码'
$env:GDKM_WATER_URL='https://xqh5.17wanxiao.com/userwaterelec/index.html#/login?openid=…&outid=…'
./gradlew :app:testDebugUnitTest
```

> 学校连续多次密码错误会**锁定 30 分钟**，别拿真账号反复试。

## 目录

```
app/src/main/java/com/zzupocket/app/
  core/        依赖容器、网络（OkHttp + 限速 + 安全日志）、错误类型、登录输入校验
  data/auth/   统一认证登录（CAS 表单 + AIC 门户双通道）、Cookie 分域、TokenStore
  data/gdkm/   学校接口客户端与解析器（课表 / 成绩 / 学籍 / 水电 / 门户清单）
  data/db/     Room（课程、节次、专注、能耗…）与迁移
  data/repo/   仓库层（课表同步、今日视图、冲突处理）
  domain/      纯逻辑（作息表、冲突、周次换算）—— 单测主战场
  ui/          Compose 界面：today / schedule / gdkm / campus / widget / settings …
  ui/widget/   桌面小组件（RemoteViews 渲染 + 时段/顺延/提醒）
docs/          接口契约与实测坑（改校园相关代码前先读）
tools/         小组件预览图生成脚本
```

接口细节、实测结论与已知的坑都在
[docs/interfaces/广东科贸职业学院接口契约.md](docs/interfaces/广东科贸职业学院接口契约.md)（共 14 节），
文档索引见 [docs/README.md](docs/README.md)。

## 已知限制

- 学校页面一改版，解析就会失效；App 会明确报「数据解析异常 / 页面结构可能变了」，不会静默显示空课表。
- 只适配广东科贸职业学院。换学校要改 `data/gdkm/` 与 `domain/DefaultPeriods.kt`。
- 内嵌网页（支付、WebVPN）可能限制校园网 IP，以学校实际返回为准。
- 未在平板 / 折叠屏上做专门适配。

## 免责声明

本项目仅供学习交流，不提供任何形式的担保。使用它访问学校系统产生的后果由使用者自负；
请遵守学校的信息系统使用规定，不要高频请求（教务有频率限制与锁定策略）。
如果学校或相关方认为本项目不妥，请联系删除。

## 许可

[MIT](LICENSE)。改编自 [3beuml/ZZUPocket](https://github.com/3beuml/ZZUPocket)。
