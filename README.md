# 狼的提问箱 · Android 客户端

原生 Kotlin + Jetpack Compose 的 TamaBox Android 客户端：**不再用 WebView 套壳，也不打包网页静态资源**。
所有业务数据都通过长期设备密钥（`Authorization: Bearer`）直连服务端原生 JSON API（`/api/v1/client/**`），
与 Windows 客户端（`tamabox-client`）使用同一套接口与语义。后台仍保留 SSE 实时通知、前台服务与 WorkManager 兜底。

> 当前状态：原生 API 重构完成——原生提问箱、回答（Markdown + 单图）、追问回答、私聊、投票管理、探索、
> 数据洞察、账号/站点设置、设备密钥与两步验证、`.tbkey` 导入与扫码授权、系统分享提问（复制文字/保存图片后用
> 系统浏览器打开提问页）、深链直达、应用锁与防截屏、检查更新与 APK 安装均已接通；SSE/轮询通知保持原样。

## 与 Windows 客户端的对齐关系

| 模块 | Windows 客户端（Go + Win32） | Android 客户端（Kotlin + Compose） |
|---|---|---|
| 数据通道 | `native_api.go` / `explore_api.go` / `insights_api.go` | `core/ClientApi.kt`（`Authorization: Bearer` + JSON，无 Cookie / CSRF / WebView） |
| 密钥文件与站点校验 | `main.go` `parseKeyFile` / `validateServerURL` | `core/KeyFile.kt`（规则一致，含单测） |
| 多站点配置 | `store.go` `profileManager` | `core/ProfileStore.kt` `ProfileManager`（Keystore AES-256-GCM 加密） |
| 登录 | `.tbkey` 导入 / 扫码授权 | 同样支持 `.tbkey` 导入与扫码授权（不再提供内嵌网页登录） |
| 提问箱 | `ui_questions_windows.go` | `ui/QuestionsUi.kt`：筛选 / 搜索 / 分页 / 回答 / 追问 / 置顶 / 已读 / 私密 / 删除 |
| 私聊 | `ui_chats_windows.go` | `ui/ChatsUi.kt`：会话列表、消息、图片、发送、拉黑、删除 |
| 投票 | `ui_votes_windows.go` | `ui/VotesUi.kt`：列表、新建/编辑、发布/结束/删除、结果、CSV 导出 |
| 探索 | `ui_explore_windows.go` | `ui/ExploreInsightsUi.kt`：搜索、排序、分页、换一批推荐、热门标签、公开投票 |
| 数据洞察 | `ui_insights_windows.go` | `ui/ExploreInsightsUi.kt`：今日/7 天/30 天/累计、漏斗、趋势、时段、结论 |
| 设置与安全 | `ui_settings_windows.go` | `ui/SettingsUi.kt`：资料/主题/私聊/功能开关/防护/标签/设备密钥/TOTP/改密/注销 |
| 新提问通知 | `notifications.go` | `core/NotificationPoller.kt` + 前台服务（SSE 优先 + 10s 轮询降级 + 15 分钟兜底） |
| 版本检查 / 更新 | `api.go` + `download.go` | `core/ApiClient.kt` + `core/UpdateManager.kt`（APK + SHA-256 + FileProvider） |

## 目录结构

```
app/src/main/java/one/shiroko/tamabox/client/
├── TamaBoxApplication.kt        # 应用级单例：ProfileManager / ApiClient / ClientApi / BaselineStore
├── MainActivity.kt              # Compose 宿主、权限与深链/分享/通知 Intent、生物识别、防截屏
├── core/
│   ├── KeyFile.kt               # 密钥解析、server URL 校验、外链白名单
│   ├── ProfileStore.kt          # Keystore AES-GCM、ProfileStoreFile v2、ProfileManager
│   ├── ClientApi.kt             # 原生 JSON API：profile/questions/chats/votes/settings/keys/TOTP/insights/explore
│   ├── ApiClient.kt             # 公共端点：扫码 / 通知 / SSE / 版本检查
│   ├── NotificationPoller.kt    # SSE + 降级轮询 + 基线持久化 + 401 失效语义
│   ├── VoteResultsFormatter.kt  # 投票结果 JSON → 可读文本
│   ├── ExportFiles.kt           # CSV / 图片 / .tbkey 写入系统下载目录
│   ├── BaselineStore.kt         # SharedPreferences 基线 / 偏好
│   └── UpdateManager.kt         # APK 下载（镜像 + SHA-256）+ FileProvider 安装
├── service/                     # 通知渠道、前台服务、15 分钟兜底 Worker、开机恢复
└── ui/
    ├── AppController.kt         # 原生导航、登录/站点/通知/更新/应用锁状态与 API 编排
    ├── TamaBoxApp.kt            # 入口路由、底部导航、引导/扫码/分享提问/应用锁
    ├── QuestionsUi.kt           # 提问列表与详情（回答/追问/管理）
    ├── ChatsUi.kt               # 私聊列表与消息页
    ├── VotesUi.kt               # 投票列表、详情、新建/编辑
    ├── ExploreInsightsUi.kt     # 探索与数据洞察
    ├── SettingsUi.kt            # 我的（站点账号设置）+ 客户端设置 + 站点管理
    ├── CommonUi.kt              # 图片加载、Markdown 渲染、通用卡片/筛选组件
    ├── QrScanner.kt             # CameraX + ZXing 本地扫码
    └── TamaBoxTheme.kt          # 站点同款主色
```

## 已实现功能

- **完全原生、无 WebView**：移除 `WebView`、`CookieManager` 会话桥、`androidx.webkit` 依赖、JS 注入脚本、
  下载桥与 `assets/baseline` 静态镜像；APK 不再携带站点 CSS/JS/图片/字体等网页资源。
- **原生 JSON API**：所有私有接口使用 `Authorization: Bearer <设备密钥>`，不读写 Cookie、不需要 Session / CSRF；
  错误体透传服务端 `error` / `message`，401 才判定密钥失效并只移除失效站点（503/断网保留密钥），与桌面端一致。
- **提问箱**：搜索、状态（已回答/待回答）、类型（公开/私密）、已读（已读/未读）、被举报、排序（最新/最早）、
  分页加载；统计卡片（全部/已回答/未读）。详情页支持 Markdown 渲染、图片、回答（文本 + 单图 multipart）、
  追问回答、标记已读/未读、置顶、私密/公开、下一个未读、删除。
- **私聊**：会话分页与未读状态（已拉黑/已关闭/消息数），消息页气泡展示文本与图片，发送文本/单图，拉黑/取消拉黑，删除会话。
- **投票管理**：状态筛选与分页；新建/编辑（单选/多选/评分/排序/表单，可见范围、投票人范围、结果公开时机、
  自定义补充、收集上限、起止时间、选项、表单字段）；发布、结束、删除、查看结果、导出 CSV 到下载目录。
- **探索**：搜索箱主/标签、最新/最早排序、分页、热门标签、推荐箱主「换一批」；点击其他箱主或公开投票在原生访客模式打开。
- **数据洞察**：今日/7 天/30 天/累计的浏览/访客/提问/回答与环比、处理漏斗、关键比率、30 天趋势、24 小时时段、服务端结论。
- **账号与站点设置**：名称、介绍、语言、邮件通知、Telegram Chat ID、站点主题；私聊上限；
  提问/私聊/投票功能启用与收集上限、重置计数；审核严格度、防骚扰（仅注册用户提问）、屏蔽词、页面/提问密码、标签与首页展示；
  修改密码、注销账号。
- **设备与两步验证**：设备密钥列表与撤销、导出新 `.tbkey`（写入下载目录）、撤销全部其他设备；
  TOTP 绑定密钥与二维码、确认开启、关闭、重新生成恢复码（恢复码只展示一次，请离线保存）。
- **Android 客户端设置**：后台监听开关、锁屏隐藏通知、应用锁（生物识别/锁屏密码）、禁止截屏与最近任务预览、
  电池优化与通知权限入口、应用信息入口、检查更新 → 下载（镜像回退 + SHA-256）→ 系统安装器、站点管理/添加/重新登录、扫码打开提问箱。
- **登录**：`.tbkey` 文件导入、系统分享 `.tbkey`、扫码授权登录（2 秒轮询、过期/拒绝/已使用等边界、可在浏览器打开确认页）；
  不再提供内嵌网页登录。
- **系统分享提问**：分享文字/图片到客户端，选择站点后复制文字到剪贴板（图片压缩至 ≤1600px JPEG 并保存到下载目录），
  用系统浏览器打开该站点公开提问页，由浏览器粘贴提交；客户端内不加载网页。
- **访客模式（无需登录/设备密钥）**：App Links 或 `tamabox://open?url=...` 指向他人的提问箱时，不再提示「尚未在本客户端登录」或跳回引导页，而是进入原生访客页：
  查看箱主资料、公开已回答问题（置顶优先、分页、Markdown 回答与单图）、公开投票（五种题型、结果可见性）以及提问/追问。
  支持页面访问密码、提问密码、匿名提问（可选单图与回执邮箱）、匿名投票（本地匿名指纹防重）、举报；
  验证码可用站点配置的 `math` 或 `altcha` 在原生界面完成，`recaptcha`/`turnstile`/`gocaptcha`/`goslide` 等仅网页可完成的类型会保持只读并提供「在浏览器中打开」。
  匿名提问 token 仅保存在本机应用私有目录，用于回看自己的私密/未回答提问与继续追问；匿名 Cookie 独立持久化，与箱主设备密钥隔离。
- **深链直达**：`tamabox://open?url=...`、App Links `https://<host>/_/{domain}/{questionId}` 与 `/vote/{token}`
  匹配到本机同一箱主的设备密钥时走箱主原生页面；匹配不到时自动进入访客模式（提问箱/单题/投票）；只有非提问箱链接才交给外部浏览器。
  通知点击按 `profile_id + target_url` 切站点并直达题目。
- **通知**：SSE 优先（Bearer + Last-Event-ID）、失败降级 10 秒轮询与指数退避重连；每站点独立通知渠道、
  锁屏隐私、通知点击直达；前台服务 + WorkManager 15 分钟兜底（与 SSE 共用基线，按题目 ID 去重）。
- **安全与系统适配**：Keystore AES-256-GCM 保存多站点密钥；应用锁；FLAG_SECURE；Android 15+ edge-to-edge 避让；
  Android 13+ 通知权限请求；Android 9 及以下导出文件写入应用专属下载目录。
- **单元测试**：密钥解析/地址校验、多站点存储与 v1 迁移、更新包校验、二维码解码、导出文件名清洗、投票结果格式化，
  以及访客深链路由、math/ALTCHA 验证码求解、访客 API 解析与访客投票提交载荷（`testDebugUnitTest` 通过）。

## 界面与交互（1.0.2 起重设计）

- 采用暖白纸面 / 深墨底的编辑式视觉语言：细描边卡片、统一圆角与留白、主色只用于选中态和关键操作；内置矢量图标替代汉字图标。
- 底部导航使用图标 + 文字：提问 / 私聊 / 投票 / 探索 / 我的；各页统一使用带标题、副标题和图标操作的顶部栏。
- 提问页只保留搜索框、筛选入口和三段式状态（全部 / 待回答 / 已回答）；类型、已读状态、排序、被举报等次级筛选收进底部面板，通过「筛选」一次性应用，不再长期占据屏幕。
- 提问详情默认只读展示提问与回答；回答编辑器默认收起，通过「写回答 / 编辑回答」展开；置顶、私密、已读、下一个未读、删除等操作收进右上角「更多」菜单，避免按钮行被横向截断。
- 私聊消息按气泡对齐显示，打开会话自动滚动到最新消息；输入栏改为紧凑的单行输入框 + 图片按钮 + 发送图标，图片选择与字数提示不再长期占用空间。
- 投票结果使用结构化卡片与进度条渲染（选项、评分、排名、自定义补充、表单字段、文本回答），表单字段缺失的百分比会按有效回答数补算；投票操作收进「更多」菜单。
- 「我的」改为聚合首页：顶部展示头像、名称、站点标识与数据洞察入口，下方按「账号与站点 / 客户端」分组列出设置入口，点击进入独立子页面（账号资料、私聊设置、功能管理、安全与防护、设备与两步验证、账号与安全、客户端与通知、关于与入口）。
- 数据洞察改为 2×2 概览卡 + 关键比率 + 处理漏斗 + 完整 30 天 / 24 小时柱状图 + 数据结论；大数字不再相互挤压。
- 回答、追问回答与私聊输入框支持本地草稿自动保存（按站点与题目/会话隔离），离开页面或异常退出后重新进入可恢复，提交成功后自动清除。
- 首屏站点资料与提问列表并行请求以缩短冷启动等待；提问搜索框清空时立即恢复全部结果，筛选/搜索生效时顶部显示「当前 x 条 · 全部 y 条」。
- 探索页排序、热门标签与搜索支持快速切换：旧请求会被取消，只应用最后一次筛选结果；清空搜索框同时清除生效筛选。

## 构建

要求：JDK 17+（本仓库在 JDK 25 下验证）、Android SDK（`platforms;android-37.2`、`build-tools;37.0.0`）。
Gradle 9.6.0；AGP 9.5.3（内置 Kotlin）、Compose BOM 2026.12.00、minSdk 26、targetSdk 36、compileSdk 37.2。

```bash
# 本地调试（Debug 允许 10.0.2.2 / localhost 明文）
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest

# 发布（环境变量或仓库根 keystore.properties 提供签名）
./gradlew :app:assembleRelease
```

`local.properties` 写 `sdk.dir=...`，不入库。

## 发布签名准备（GitHub Actions）

Release 构建需要签名密钥，通过 4 个 GitHub 仓库 secrets 注入（**不会从 Gitea 同步**，需在 GitHub 仓库单独配置）。
用 `scripts/gen-release-keystore.sh` 一次生成 keystore 并导出全部所需值：

```bash
./scripts/gen-release-keystore.sh
./scripts/gen-release-keystore.sh ./release-keystore/tamabox-release.jks
KEYSTORE_PASSWORD='...' KEY_PASSWORD='...' KEY_ALIAS='tamabox' \
  ./scripts/gen-release-keystore.sh ./release-keystore/tamabox-release.jks
```

在 GitHub 仓库 **Settings → Secrets and variables → Actions → New repository secret** 逐项添加：

| Secret | 说明 |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | keystore 的 Base64 文本 |
| `ANDROID_KEYSTORE_PASSWORD` | keystore 库密码 |
| `ANDROID_KEY_ALIAS` | 密钥别名（默认 `tamabox`） |
| `ANDROID_KEY_PASSWORD` | 密钥密码 |

脚本会输出 SHA-256 证书指纹，填到服务端 `conf/app.ini` 的 `[client] android_cert_fingerprints`
（无冒号格式即可），否则 Android App Links 验证不过。

**重要**：`*.jks` / `keystore.properties` 已被 `.gitignore` 排除；请离线备份 keystore。签名证书一旦发布不能更换。

## 服务端配合

客户端依赖 `TamaBox` 服务端（当前主线的 `internal/route/route.go`）已提供的原生接口，无需为本次 Android 重构再改服务端：

- 登录：`POST /api/v1/client/scan/start`、`GET /api/v1/client/scan/{code}`（一次性下发 `.tbkey`）。
- 提问：`GET/POST /api/v1/client/profile`、`/questions`、`/questions/{id}`、`/answer`、`/follow-ups/{id}/answer`、
  `read|unread|pin|next-unread|private|public|delete`。
- 私聊：`/chats`、`/chats/{token}`、`/messages`、`/block`、`/delete`。
- 投票：`/votes` 增删改查、`publish|close|delete|results|export`。
- 设置与安全：`/settings`、`/settings/profile|password|theme|chat|features/update|features/reset-quota|security/*|tags`、
  `/client-keys`、`/settings/totp/*`、`/settings/deactivate`。
- 洞察：`GET /api/v1/client/insights`；探索：公开接口 `GET /api/v1/explore`、`/api/v1/explore/random`。
- 通知与更新：`/api/v1/client/notifications`、`/notifications/stream`、`/api/v1/client/version?platform=android`。
- 访客模式：`/api/v1/visitor/boxes/{domain}`（主页/问题分页/解锁/提问/追问/举报）、`/api/v1/visitor/votes/{token}`（详情/提交），
  匿名会话复用 `/api/captcha/generate` 与 `/api/captcha/altcha/challenge`；所有公开内容规则与网页公开页同源。
- 服务端 `[client]` 段的版本、下载地址、校验地址与 App Links 指纹配置与桌面端共用；客户端 UA 为
  `TamaBoxClient/<version> (Android <release>; <model>)`。

### 为什么不再内置网页静态基线

旧版为 WebView 首屏离线兜底内置了 `assets/baseline`（站点 CSS/JS/图片）并启动静态同步。原生 API 重构后
不再渲染网页，也就不再需要这些资源与 `static/manifest.json` 同步流程；这直接减少了 APK 体积、启动时的网络请求
与网页资源调用。图片（提问/回答/私聊/头像）仍按需从站点 URL 加载，并在内存中做 LRU 缓存。
