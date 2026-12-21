# 狼的提问箱 · Android 客户端

基于系统 WebView 的 TamaBox Android 客户端：原生 Kotlin + Jetpack Compose 外壳，直接加载站点箱主后台，
常驻前台服务通过 SSE / 降级轮询接收新提问并弹出系统通知，点击通知直达题目。

> 当前状态：**功能完整的客户端**（本机 + 真机 BKQ-AN10 / Android 17 / WebView 159 已跑通：冷启动自动登录、
> 网页登录导出密钥拦截、`.tbkey` 导入/分享、扫码授权、SSE/降级轮询/WorkManager 兜底通知、锁屏隐私与每站点独立渠道、
> 通知点击直达/跨站点切换/站点失效边界、文件上传与网页下载（含 blob 分享卡）、静态资源本地镜像、
> 检查更新→下载→SHA-256 校验→系统安装器；CI 已配置测试与 Release 发布）。

## 与桌面端（Windows）的对应关系

| 模块 | 桌面端（Go + WebView2） | Android 端（Kotlin） |
|---|---|---|
| 密钥文件解析 / 站点地址校验 | `main.go` `parseKeyFile` / `validateServerURL` | `core/KeyFile.kt`（规则一致，含单测） |
| 多站点配置 | `store.go` `profileManager` | `core/ProfileStore.kt` `ProfileManager` |
| 本地密钥加密 | `protect_windows.go` DPAPI | `core/ProfileStore.kt` `AndroidSecretCipher`（Android Keystore AES-256-GCM） |
| 登录落会话 | 本地 127.0.0.1 引导页 POST `/api/v1/client/session` | 原生 `ApiClient.fetchSession` → `SessionBridge` 写 `CookieManager`（无需本地服务） |
| 新提问通知 | `notifications.go`（SSE 优先 + 10s 轮询 + 2s→60s 退避） | `core/NotificationPoller.kt` + `service/NotificationService.kt`（前台服务 `specialUse`） |
| 版本检查 / 更新 | `api.go` + `download.go`（GitHub 优先、镜像回退、SHA-256） | `core/ApiClient.kt` + `core/UpdateManager.kt`（安装改为 APK + FileProvider） |
| 外部链接 / 上传 / 下载 | `externalLinksJS` + WebView2 事件 | `web/TamaBoxWebView.kt` |
| 桌面标记注入 | `main.go` Init 脚本 `window.__tbDesktopClient` | `WebViewCompat.addDocumentStartJavaScript`（+ 导出密钥拦截脚本） |

## 目录结构

```
app/src/main/java/one/shiroko/tamabox/client/
├── TamaBoxApplication.kt      # 应用级单例：ProfileManager / ApiClient / BaselineStore
├── ClientInfo.kt(of Application 同文件) # 版本号与 UA（TamaBoxClient/x.y.z (Android ...)）
├── MainActivity.kt            # 入口：Compose 外壳、文件选择器、通知/分享/深链 Intent、生物识别、防截屏
├── core/
│   ├── KeyFile.kt             # 密钥文件解析、server URL 校验、外链白名单
│   ├── ProfileStore.kt        # Keystore AES-GCM、ProfileStoreFile v2、ProfileManager
│   ├── ApiClient.kt           # session / scan / notifications / version / GitHub Release
│   ├── SessionBridge.kt       # OkHttp ↔ WebView CookieManager 桥
│   ├── NotificationPoller.kt  # SSE + 降级轮询 + 基线持久化 + 401 失效语义
│   ├── BaselineStore.kt       # SharedPreferences 基线 / 偏好（后台监听、锁屏隐私、应用锁、防截屏）
│   ├── StaticAssets.kt        # 静态资源本地镜像（内置基线 + 清单校验 + 增量同步）
│   └── UpdateManager.kt       # APK 下载（镜像 + SHA-256）+ FileProvider 安装
├── service/
│   ├── Notifications.kt       # 每站点独立通知渠道、锁屏隐私、通知清理
│   ├── NotificationService.kt # 前台服务（foregroundServiceType=specialUse）
│   ├── NotificationFallbackWorker.kt # WorkManager 15 分钟兜底轮询
│   └── BootReceiver.kt        # 开机恢复监听（可关）
├── web/
│   ├── TamaBoxWebView.kt      # WebView 配置、注入脚本、外链/上传/下载、静态镜像拦截
│   └── Downloads.kt           # DownloadManager + MediaStore blob 另存 + 文件名清洗
└── ui/
    ├── AppController.kt       # 状态机与业务编排
    ├── TamaBoxApp.kt          # Compose 页面（引导 / 网页登录 / 后台 / 站点 / 设置 / 扫码 / 分享提问 / 应用锁）
    ├── QrScanner.kt           # 相机扫码（CameraX + ZXing，扫箱子二维码 / 题目链接）
    └── TamaBoxTheme.kt        # 站点同款主色
```

## 已实现（骨架范围）

- Gradle 9.6.0 + AGP 9.5.3（内置 Kotlin）+ Compose 插件 2.5.0 工程，minSdk 26、targetSdk 36、compileSdk 37.2（minorApiLevel=2，Compose BOM 2026.12.00 要求 ≥37.1）。
- 多站点配置的增删切换、按 server+token 去重、密钥失效只移除失效站点（与桌面端同语义），Keystore 加密落盘。
- 登录三条路径全部打通：
  - 内嵌 WebView 登录站点 → 注入脚本拦截「导出客户端密钥」表单 → 自动保存密钥并进入后台；
  - 文件选择器 / 系统分享导入 `.tbkey`；
  - 扫码授权登录：展示站点返回的二维码与倒计时，2 秒轮询授权状态；支持「在浏览器打开确认页」「复制链接」
    （只有一台设备时可在本机浏览器登录后确认），批准后自动保存密钥并进入站点；过期/拒绝/失效可一键重新获取。
- 原生 `POST /api/v1/client/session` 换会话 → `CookieManager` 注入 → `WebView` 直达 `/_/<domain>`；
  通知点击带 `profile_id + target_url`，冷启动/热启动都会先重建会话再直达题目。
- SSE 优先 + 降级轮询通知器（首次基线、基线持久化、断线指数退避、切站点重连、401 清站点/503 保留）。
- 前台服务 + 通知渠道（新提问高优先级 / 后台监听低优先级 / 更新提示）；Android 13+ 通知权限请求。
- WebView 外链拦截（同源内加载、跨域/mailto 交系统）、文件上传 `onShowFileChooser`、GET 下载走 `DownloadManager`。
- 冷启动已有站点时自动换取会话并加载（带加载遮罩）；失败时显示「无法打开站点」+ 重试 + 客户端设置入口。
- 原生入口：注入脚本在站点「设置 → 防护设置 → 客户端登录」小节插入「客户端设置」按钮，打开原生设置页
  （不在网页上叠加悬浮按钮，避免遮挡题目页按钮）；设置页含后台监听开关、检查更新、站点管理/添加/重新登录、
  版本号与 WebView 内核信息。
- 检查更新 → 下载更新（直连失败自动切换 4 个镜像）→ SHA-256 校验 → 「安装更新」调起系统安装器；
  未开启「安装未知应用」时自动跳到系统授权页并提示返回重试。
- 全面适配 Android 15+ 强制 edge-to-edge：统一避让状态栏/挖孔/导航栏，键盘由 `adjustResize` 处理。
- 后台保活：设置页新增「后台保活」卡片——电池优化状态与一键关闭（`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`）、
  通知权限状态与设置入口、应用信息/厂商自启动引导；`WorkManager` 每 15 分钟兜底轮询一次新提问（与 SSE 共用基线，
  通知按题目 ID 去重，关闭后台监听时自动取消）。
- 首次打开站点时让网页主题跟随系统深浅色（写入 `theme` Cookie；用户之后在站点切换主题则不再覆盖）；
  WebView 内核低于 111 时在「关于」里提示升级（`color-mix()` 兼容）。
- 文件上传 / 下载：`onShowFileChooser` 支持多选（`clipData`）；http(s) 附件走 `DownloadManager`（带 WebView Cookie/UA）；
  分享卡等 JS 生成的 blob（`URL.createObjectURL`）由注入脚本在创建时缓存 Blob、延迟释放，经 Bridge 以 Base64 交给原生
  写入公共「下载」目录（API 29+ MediaStore，无需权限；API 26-28 申请 `WRITE_EXTERNAL_STORAGE`，`maxSdkVersion=28`）。
- 通知隐私与多站点渠道：设置页「锁屏隐藏通知内容」开启后 `visibility=PRIVATE` + 通用公开版本（锁屏不显示正文与站点名）；
  每个站点创建独立渠道 `new_questions_<profileId>`（名称「新提问 · 设备名」），删除站点/密钥失效时同时清理该站点通知与渠道。
- 静态资源本地镜像（移植桌面端 `baseline.go` + `static_sync.go`）：APK 内置 `assets/baseline`（当前服务端
  `StaticVersion=20261221a`，37 个文件），启动时解压；后台从站点 `/api/v1/client/version` + `/static/manifest.json`
  增量同步并逐文件校验 SHA-256，原子切版本；`shouldInterceptRequest` 对同源且 `?v=` 命中本地版本的 `/static/` 请求直接返回
  （`Cache-Control: immutable`），版本不匹配或未命中自动回源。同步成功 10 分钟/失败 5 分钟后复查。
- 通知点击边界：`PendingIntent` requestCode 与通知 tag 均按站点隔离（避免多站点同题号互相覆盖跳转参数）；通知对应站点已被
  删除/失效时提示并回到当前站点（不把旧题目路径带到别站）；点击非当前站点通知会先切站点再直达题目。
- CI：`.github/workflows/android-ci.yml`（push/PR 单测 + debug 构建）；`android-release.yml`（`v*` tag 构建 release，
  版本号取自 tag，校验签名、产出 `tamabox-client-android-latest.apk` + `.sha256` 并发布 GitHub Release；需配置
  `ANDROID_KEYSTORE_BASE64 / ANDROID_KEYSTORE_PASSWORD / ANDROID_KEY_ALIAS / ANDROID_KEY_PASSWORD`）。
- 分享 / 选中文本直接匿名提问：系统分享文字或图片（含多图取第一张）到客户端、或任意 App 选中文本后选「分享到提问箱」，
  选择目标站点后自动填入提问框（图片先压到 ≤1600px JPEG，经临时同源地址注入 `input.files`，提交沿用网页原流程）。
  冷启动的分享 Intent 不会被引擎的自动换会话覆盖；图片读取失败时降级为只填文字并提示。
- 外链直达与相机扫码：`tamabox://open?url=...` / `https://<已登录站点>/_/...` 可直接进站或题目，未登录站点给引导提示；
  设置页/引导页「扫码打开提问箱」用 CameraX + ZXing 本地解码（不依赖 GMS），扫箱子二维码即可进站。
- 应用锁与防截屏（设置页开关）：开启应用锁后冷启动或切后台 ≥30 秒返回需指纹/人脸/锁屏密码验证（无可用生物识别时自动放行，
  避免把自己锁在门外）；开启「禁止截屏与最近任务预览」后加 `FLAG_SECURE`，系统截屏/录屏为黑屏、最近任务卡片空白。
- 单元测试（17 个）：密钥解析/地址校验/版本比较、多站点存储与 v1 迁移、静态清单摘要/路径校验/大小限制、二维码解码旋转与容错。

## 内置静态基线更新

`assets/baseline/version.txt` 必须等于服务端 `internal/conf/static.go` 的 `StaticVersion`；把服务端 `static/` 中
`static/fs.go` 之外的文件（与服务端 `static/fs.go` embed 清单一致，跳过 `_` 开头文件）复制到
`app/src/main/assets/baseline/static/`，同步更新 `version.txt`。基线只是一份「首屏离线兜底」，
服务端静态版本变化后客户端会通过 manifest 增量同步新版本，无需发版。

## 后续可选优化

- 通知分站点「免打扰时段」；多账号同时后台监听（当前同一时间只轮询激活站点）。
- 静态资源镜像支持仅 Wi-Fi 同步开关；素材大到需要断点续传时再考虑分片。

## 构建

要求：JDK 17+（本仓库在 JDK 25 下验证）、Android SDK（`platforms;android-37.2`、`build-tools;37.0.0`）。
首次构建需下载 Gradle 9.6.0 与依赖；国内网络较慢时可从 `https://mirrors.cloud.tencent.com/gradle/gradle-9.6.0-bin.zip` 手动获取，或给 Gradle 配置镜像。

```bash
# 本地调试（Debug 允许 10.0.2.2 / localhost 明文，便于连本地 TamaBox 实例）
./gradlew :app:assembleDebug

# 发布（需环境变量或仓库根 keystore.properties 提供签名：
# ANDROID_KEYSTORE_PATH / ANDROID_KEYSTORE_PASSWORD / ANDROID_KEY_ALIAS / ANDROID_KEY_PASSWORD）
./gradlew :app:assembleRelease
```

`local.properties` 写 `sdk.dir=...`，不入库。

## 发布签名准备（GitHub Actions）

Release 构建需要签名密钥，通过 4 个 GitHub 仓库 secrets 注入（**不会从 Gitea 同步**，需在 GitHub 仓库单独配置）。
用 `scripts/gen-release-keystore.sh` 一次生成 keystore 并导出全部所需值：

```bash
# 仓库根目录执行，交互式输入密码（Git Bash / Linux / macOS 均可）
./scripts/gen-release-keystore.sh

# 已有 keystore 时只导出（不会覆盖，避免误换签名）
./scripts/gen-release-keystore.sh ./release-keystore/tamabox-release.jks

# 非交互式（密码走环境变量，注意不要写进脚本或提交）
KEYSTORE_PASSWORD='...' KEY_PASSWORD='...' KEY_ALIAS='tamabox' \
  ./scripts/gen-release-keystore.sh ./release-keystore/tamabox-release.jks
```

脚本会输出 4 个 secrets 的值，在 GitHub 仓库 **Settings → Secrets and variables → Actions → New repository secret** 逐项添加：

| Secret | 说明 |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | keystore 的 Base64 文本（脚本自动 `base64 -w0` 等价输出） |
| `ANDROID_KEYSTORE_PASSWORD` | keystore 库密码 |
| `ANDROID_KEY_ALIAS` | 密钥别名（默认 `tamabox`） |
| `ANDROID_KEY_PASSWORD` | 密钥密码 |

另外脚本会输出 SHA-256 证书指纹，填到服务端 `conf/app.ini` 的 `[client] android_cert_fingerprints`
（无冒号格式即可），否则 Android App Links 验证不过、`https://...` 链接不会自动打开客户端。

**重要**：
- `*.jks` / `keystore.properties` 已被 `.gitignore` 排除，不会进仓库；但请把 keystore **离线备份**一份。
- 签名证书一旦发布就绝不能更换，否则老用户无法升级（只能卸载重装、数据全丢）。
- Gitea 只作代码存储，CI 在 GitHub 跑；Gitea 上配的 secrets 不会同步到 GitHub，两边独立。

## 服务端配合（已完成的服务端改动）

- `GET /api/v1/client/version?platform=android`（或 UA 含 `TamaBoxClient/` + `Android`）
  返回 `[client]` 配置段的 `android_latest_version / android_min_version / android_download_url / android_checksum_url`，
  不配置时为空、不回落到 Windows 版本；默认请求保持 Windows 既有字段不变。
- 站点首页新增 Android APK 下载按钮（指向本仓库 Release 固定直链）。
- `GET /.well-known/assetlinks.json` 输出 Android App Links 校验文件；在 `[client]` 配置段设置
  `android_cert_fingerprints`（发布签名证书 SHA-256，冒号/无冒号均可，多个逗号/分号/空白分隔）后，
  `https://<域名>/_/...` 与 `/vote/...` 链接可自动打开客户端；未配置时返回 404（不误报空指纹）。客户端默认校验
  `box.shiroko.one`，构建时可用 `-PtamaboxAppLinkHost=<域名>` 覆盖；未通过验证时自定义 `tamabox://` 深链仍可用。
- 认证、通知、扫码、导出密钥端点完全复用现有服务端实现，无需改动。
