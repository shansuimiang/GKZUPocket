# 快递功能整合说明（来自 MaShangQu-APP）

把 [MaShangQu-APP](https://github.com/njpemo/MaShangQu-APP)（「码上取」）的取件能力，
并入科贸口袋 GKZU 1.3.1（`com.zzupocket.app`），入口在**首页**。

按需求**只保留四个平台**：拼多多、淘宝、京东、顺丰。如意邻里已从协议层、登录层、
界面与枚举中整体删除，不存在「看得见但点不动」的残留入口。

## 1. 用起来是什么样

- 首页模块列表新增「快递（取件码）」卡片，排在时间轴之后；可在首页右上角「自定义首页模块」
  里上下移动或隐藏。卡片显示上次刷新留下的「N 待取」角标，**首页不联网**。
- 点卡片进入快递页：
  - 待取件 / 运输中 / 已签收 三分区，按驿站分组；
  - 四个平台并行拉取，谁先回来谁先上屏；
  - 跨平台运单号去重 + 字段互补；无码待取件会跨平台补码；
  - 取件码大字展示、一键复制，支持二维码取件；
  - 运单号查询（顺丰 / 圆通 / 其他单号）、手机尾号 4 位验证；
  - 包裹详情懒加载（状态、商品名、完整物流轨迹、收寄信息）；
  - 手动标记「已取出」、跟踪单号；本机短信取件码提取（可选权限）。
- 快递页右上角三个入口：
  - 「身份码」：四平台 CODE128 身份码，单击刷新、双击全屏；「全屏亮码」自动拉满亮度、
    条码旋转 90° 铺满长边；「全部平台码」一屏四码；带服务端到期倒计时与自动重取；
  - 「刷新」：强制重拉四个平台；
  - 「账号」：四平台登录 / 退出 / 登录态总览（原「我的」页的登录部分）。

## 2. 四个平台

| 平台 | 登录方式（与上游一致） | 身份码 |
| --- | --- | --- |
| 拼多多 | App 扫码 → 轮询 → authTicket；54002 二次验证（短信码 / 知识题 / 官方验证页） | 支持 |
| 淘宝 | 手机号 + 短信码；多账号选择；iv 风控 WebView 兜底 | 支持（未激活菜鸟档案时给引导） |
| 京东 | 手机号 + 滑块（WebView 截 vt）+ 短信码；可粘贴 `pt_key` / `pin` | 支持 |
| 顺丰 | 手机号 + 极验 v4 四件套 + 短信码；可粘贴 `YJY-Auth` | 支持 |

如意邻里（图形码 + 短信，圆通件）已删除：`platform/ryll/` 整个目录、`Platform.RYLL`
枚举值、账号页登录表单、快递页取件码来源与界面分支、身份码平台切换项全部移除。
圆通单号（`YT` + 13 位）仍可在快递页查询，走**拼多多 → 淘宝**出码。

## 3. 代码落点

新增（`app/src/main/java/com/zzupocket/app/express/`）：

```
ExpressPlatforms.kt              手动 DI：4 个适配器
ExpressRepository.kt             登录态仓库 + 单例容器（加密落盘、巡检、日志）
ExpressViewModel.kt              列表 / 三分区 / 去重 / 补码 / 详情 / 查询 / 短信码
core/model/Models.kt             平台、凭据、包裹、详情等模型（Platform 仅 4 个值）
core/model/AggFormats.kt         多平台身份码聚合编码策略（协议工具）
core/network/Net.kt              OkHttp 客户端
core/storage/CredentialStore.kt  EncryptedSharedPreferences 加密存储
platform/api/…                   PlatformAdapter 接口、日志、调试开关
platform/pdd|taobao|jd|sf/…      四平台协议实现（上游原样搬运，仅去 Hilt、换包名）
sms/SmsCodeExtractor.kt          本机短信取件码提取
ui/ExpressScreen.kt              快递页
ui/ExpressAccountScreen.kt       四平台账号页
ui/ExpressAccountViewModel.kt    登录控制器（短信 / 扫码 / 极验 / 多账号 / 风控）
ui/ExpressIdCodeScreen.kt        身份码页（四平台、全屏亮码、全部平台码）
ui/ExpressIdCodeViewModel.kt     身份码拉取 / 倒计时 / 到期重取
ui/ExpressBarcode.kt             CODE128 / QR 渲染（zxing + LruCache）
ui/ExpressHomeCard.kt            首页入口卡（GlassCard 风格，带待取角标）
```

另外：`app/src/main/assets/sf_geetest.html`（顺丰极验页，必需）。

改动（宿主 App）：

| 文件 | 改动 |
| --- | --- |
| `app/build.gradle.kts` | 新增 `zxing:core:3.5.3`、`webkit:1.11.0`、`okhttp-logging` |
| `app/src/main/AndroidManifest.xml` | 新增 `READ_SMS`（可选权限，拒绝则跳过短信取件码） |
| `ui/today/TodayModules.kt` | 新增 `express` 模块（默认顺序第 2、可隐藏、可调序） |
| `ui/today/TodayScreen.kt` | 渲染 `ExpressHomeCard`，新增 `onOpenExpress` |
| `ui/nav/AppNav.kt` | 新增 `express` / `express_account` / `express_id_code` 三条路由 |

## 4. 依赖与权限

宿主原有的 Compose M3、OkHttp、kotlinx-serialization、security-crypto、coroutines 全部复用。
只补三项：

- `com.google.zxing:core:3.5.3`：身份码 / 取件码条码渲染；
- `androidx.webkit:webkit:1.11.0`：顺丰极验页需要 `WebViewAssetLoader` 提供 https origin；
- `io.coil-kt:coil-compose:2.6.0`：包裹缩略图 / 详情图 / 拼多多二次验证的图片选项；
- `com.squareup.okhttp3:logging-interceptor`（随 OkHttp 4.12.0）：debug 包请求日志。

`READ_SMS` 是**运行期可选权限**：没授权时「短信取件码」区块不出现，其余功能不受影响。

## 5. 验证情况

- `gradlew :app:compileDebugKotlin`：通过，0 error；
- `gradlew :app:assembleDebug`：通过，产出可安装 APK（仅本地验证，未随包交付）；
- 协议层与上游逐文件比对：四个 Adapter 仅相差「去 `@Inject` / 换包名」，业务逻辑零改动；
- 全仓检索无 `ryll` / `Ryll` / `如意邻里` 的功能代码（只剩说明「已移除」的注释）。

**未做**：真机/模拟器手动点测（不在本环境执行安装）、release 包 R8 验证。

## 6. 已知风险

- 这些平台都没有公开取件码接口，上游走的是 App 私有协议并带
  反爬 / 风控（anti-content、mtop sign、极验、jcap）。平台改版时登录或查询可能失效，
  这是协议本身的固有风险。
- 删除如意邻里后，圆通件的轨迹详情不再展示，只能查取件码（拼多多 → 淘宝兜底）。
- 凭据只存本机 `EncryptedSharedPreferences`（AES256-GCM + Keystore），不上传任何服务器。
