# Android 客户端审阅问题修复与实测记录

对应审阅报告：`docs/android-client-review.md`。

## 已修复

### 网络层
- `ClientApi` 改为 `OkHttp enqueue + suspendCancellableCoroutine`，协程取消时调用 `call.cancel()`，快速切换筛选会真正中止请求与响应读取。
- JSON 请求 `callTimeout=20s`，上传 `60s`，流式 CSV `120s`，图片 `15s`；超时不重试，避免最坏等待翻倍。
- 仅 GET 在网络异常/5xx 时自动重试 1 次（300ms + 0~150ms 抖动）；POST 绝不重放。
- 应用级共享 `OkHttpClient`（API/图片/APK 下载/SSE 均 `newBuilder()` 派生共享连接池），统一 `User-Agent`，配置 32MB HTTP 磁盘 Cache。
- 图片加载改为 `ImageStore`：内存 LRU（按 URL + 目标尺寸桶）、64MB 磁盘 LRU 原始字节、in-flight 并发去重；头像/列表按实际 dp 尺寸采样解码，不再一律 1400px。
- 图片通知轮询额外携带 Bearer 头，同时保留表单 `token` 以兼容当前运行服务端。

### 控制器与状态
- 提问已读/未读/置顶/私密/删除/回答全部本地 patch `question`、列表条目和统计；写操作后只保留 2 秒防抖的静默列表校准。
- 打开未读提问详情自动标为已读；已回答的问题不再提供会被服务端拒绝的“标为未读”。
- 发送私聊消息只发 POST，用响应里的消息与会话字段增量更新详情与列表；不再重取详情和会话列表。拉黑仍会刷新一次详情以应用服务端消息脱敏。
- 投票发布/结束/删除/保存直接更新本地列表与详情，不再重拉列表/详情；过滤状态下会同步移除不再匹配的条目。
- 设置保存只 POST + 本地 patch（使用服务端返回的规范化字段），不再重拉整份 settings；创建密钥不再额外拉 settings；TOTP 开关同样本地更新。
- 设置页输入状态改为按 `activeId`（功能上限按 `activeId + feature`）记忆，保存其他字段不会覆盖未保存输入；主题可清空回“跟随站点默认”。
- 草稿停止输入 350ms 后才写一次、离开页面立即 flush；草稿迁移到独立 `tamabox_drafts` SharedPreferences 并兼容读取/迁移旧数据。
- 上传图片复用 `compressImage`（≤1600px / JPEG85），压缩失败才回退原图（上限 12MB）。

### 通知、更新、扫码
- 降级轮询 10s → 30s ±5s 抖动；SSE 仅在心跳行检查站点切换，避免每行复制全部站点配置。
- 前台服务启动时取消 15 分钟 Worker，服务销毁后恢复；应用进程启动复位服务存活标记，Worker 与服务存活互斥，并覆盖启动瞬间的竞态。
- 版本检查 GitHub 与站点并行请求；启动后静默检查并按 24h 缓存（`Prefs.updateNoticeState` 已接线），有更新时“我的”Tab 与“关于与更新”行显示角标。
- 扫码轮询 2s → 3s，且应用后台/熄屏时暂停，回前台恢复。

### UI / 可用性 / 安全
- Markdown 链接改为 `LinkAnnotation.Url` 可点击，经过外链白名单（http/https/mailto），由应用根节点统一交给 `AppController.openExternal`。
- 新增全屏图片查看器：双指缩放、拖动平移、多图左右翻页、加载中/失败重试；提问/回答/私聊图片可点击放大。
- 图片占位有加载中/失败语义，失败点击重试。
- 提问/私聊/投票/探索增加下拉刷新；Tab 返回时 60s TTL 静默刷新；三个游标列表滚到底自动预取下一页。
- 私聊详情刷新/加载更早消息不再强制滚到底，仅首次进入、本来在底部或自己刚发消息时跟随；接入服务端 `limit=30 + before_id` 分页，点击加载更早时合并去重。
- 投票文本回答接入服务端 `text_limit/text_offset/text_q` 分页与搜索（每页 20 条）；CSV 导出改为响应流直接落盘（含失败清理与 .part 原子替换）。
- 提问空态区分“尚未收到提问”与“搜索/筛选无匹配”；洞察无数据用普通空态，不再用错误样式。
- Bottom Navigation 显示未读提问角标与更新提示；按钮固定高度改为 `heightIn(min=…)`，适配大字体；“清除”等文本操作扩大触控热区；`SmallTag` 不再 `uppercase()` 中文。
- 死代码清理并接线：`ApiClient.probe`、旧 `ImageCache`、`saveTheme`、`refreshQuestions`、`formatFullTime`、`ScreenHeader`、`FilterRow`、`VSpace` 已移除；`Prefs.updateNoticeState` 已用于更新缓存。
- `validateServerUrl` 在 Debug 允许 `10.0.2.2` 明文（Release 仍仅允许回环/HTTPS）；原有 debug 网络安全配置继续放行模拟器主机。

## 服务端改造与部署

在服务端仓库 `C:\OtherFiles\Github\TamaBox-v4-mainline` 当前最新分支 `feat/webview-free-client` 上修改：

- `internal/clientapi/clientapi.go`：新增 `WriteJSONCacheable`，输出 `Cache-Control: private, no-cache`、`Vary: Authorization`、弱 ETag；`server_time` 不参与 ETag，命中 `If-None-Match` 返回 304 无响应体（gzip 下弱 ETag 仍安全）。
- `route/auth/client_api.go`、`route/user/client_settings.go`、`route/user/client_security.go`：profile、settings、insights 接入条件缓存。
- `route/question/client_api.go`：questions 列表/详情接入条件缓存；支持 `excerpt_len`（1..1000，按 rune 截断并加省略号）与 `with_stats=0/false`。
- `route/user/explore_api.go`：支持 `include=users` 仅返回箱主分页；也支持 `hot_tags/recommend_users/hot_votes/all_votes/aggregates` 精确组合，不传保持旧版完整响应。
- `internal/route/chat/client_api.go`：`GET /chats/{token}` 支持 `limit` 与 `before_id`，返回 `has_more/next_cursor`；不传分页参数保持旧版返回全部。
- `route/user/client_vote.go`：`GET /votes/{id}/results` 支持 `text_limit`（≤100）、`text_offset`、`text_q`（大小写不敏感匹配字段名/正文）；返回 `text_reply_items/text_reply_total/text_reply_has_more/text_reply_next_offset/text_reply_paged`；不传参数保持旧版 `text_replies` map。
- `route/auth/client_notify.go`：通知轮询优先读取 `Authorization: Bearer` / `X-Client-Token`，为空时回退表单 `token`。
- 新增测试：`internal/clientapi/clientapi_test.go` 的 ETag/304/忽略 server_time 测试；`route/user/client_vote_replies_test.go` 的分页、偏移越界、搜索、字段名匹配测试。

部署方式：使用 WSL 中 Go 1.27.5 从修改后的仓库构建 Linux 二进制，备份旧 `/home/tamakyi/tb/tamabox-live` 后原子替换，沿用 `NEKOBOX_CONFIG_PATH=/home/tamakyi/tb/app-client-live.ini` 在 WSL 内重启（`healthz=200`），旧备份为 `tamabox-live.bak-20261224` / `tamabox-live.bak2-20261224`。

升级后服务端能力实测：

| 能力 | 部署后结果 |
|---|---|
| profile/settings/questions/insights ETag | 首次 200 带 `ETag`/`private, no-cache`/`Vary: Authorization`；带 `If-None-Match` 第二次 304 且无响应体 |
| `questions?excerpt_len=20&with_stats=0` | 内容截断为 20 rune + 省略号；`stats` 省略 |
| `explore?include=users` | 仅返回 users 分页，4 个聚合块为空数组；不带 include 仍返回完整 5 个数据集 |
| 私聊 `limit=2&before_id=...` | 首页 2 条（最新）`has_more=true,next_cursor=31`；第二页返回更早 2 条，合并为全部 4 条 |
| notifications 仅 Bearer 头 | HTTP 200 返回摘要，不再需要表单 token |
| `settings/tags` 类接口 | 返回仅含被更新字段，客户端已用返回字段本地 patch |
| 公开提问接口 | 仍未提供，分享提问保持“复制/存图 + 浏览器打开”闭环 |

## 自动化验证

- `ClientApiHttpTest`：验证协程取消在约 150ms 返回而不会等服务端 2s；GET 503 重试一次；POST 503 只发一次。
- `LiveClientApiTest`：通过环境变量 `TAMABOX_LIVE_SERVER` / `TAMABOX_LIVE_TOKEN` 可选运行；已对部署后的真实服务验证 ETag 304、列表截断/翻页 stats、探索 include=users、私聊 before_id 分页、profile/settings/questions/chats/votes/results/CSV 流式导出/client-keys/insights/explore、Bearer-only 通知，以及可逆的置顶、已读/未读、设置原值回写，测试后恢复原数据。
- `:app:testDebugUnitTest`：28 个测试全部通过（原有 23 个 + 新增 5 个）。
- 服务端 `go test ./internal/clientapi ./route/user ./internal/route/chat ./route/question ./route/auth`：全部通过。
- `:app:assembleDebug`：构建成功，生成 debug APK。

## 真机实测（adb）

设备：Honor `BKQ-AN10`，Android 17，adb TLS 已连接；使用 `adb reverse tcp:5893 tcp:5893` 连接 WSL 中运行的改造后服务端，安装最终 debug APK 并用测试密钥导入。

实测通过项：

1. 首次启动并发加载 profile/questions；再次刷新请求服务端日志出现 `status=304`；重新安装后缓存仍命中（profile/questions 均 304）。
2. 打开未读提问 #515：详情立即显示已读（无未读标签），服务端产生 `POST /questions/515/read`，列表角标从 1 变 0；随后经接口恢复为未读，切回提问 Tab 触发 60s TTL 静默刷新恢复角标 1，下拉 refresh 再次命中 304。
3. Markdown 链接可点击：点击提问里的 `[这是一个链接](https://example.com)` 成功打开系统浏览器并定位到 `example.com`。
4. 全屏图片查看：点击探索箱主头像打开查看器，图片按屏幕尺寸解码成功显示，双指缩放/拖动提示及关闭按钮正常。
5. 探索拆包缓存：首次加载热门标签/推荐箱主/箱主/投票；点击「最早」排序后仅发 `include=users` 请求，热门标签与推荐箱主仍来自缓存并正常显示。
6. 私聊服务端分页：临时向会话 `793e86` 写入 32 条 `[DPTEST]` 消息（共 36 条），真机首页显示 30/36 与「加载更早的消息」，点击后请求 `before_id` 下一页并合并显示完整 36 条，按钮消失；测试后已删除 32 条临时消息并恢复 `message_count=4`。
7. 设置页未保存输入保护：在屏蔽词输入 `DPTESTUNSAVED` 不保存，切换「仅允许注册用户提问」开关后输入仍在，服务端日志只有一次 POST harassment、没有重取 settings；再次关闭开关恢复原值，服务端屏蔽词保持为空。
8. 投票结果页请求 `text_limit=20` 渲染正常；点击「导出 CSV」后真机 `/sdcard/Download/vote_14.csv` 文件生成（125 字节），服务端记录 export 200；测试后已删除设备端临时导出文件与密钥文件。
9. 页面停留/返回、下拉刷新、列表错误/空态与底部导航角标在真机截图中未见崩溃或布局错乱。

测试数据清理：真机与服务端测试数据均已恢复到原始基线（unread=1、pinned=1、private=1、会话消息数 4/2、settings 原值）。

## 网页端回归（部署后）

使用 Playwright 驱动本机 Chrome（headless）对部署后的网页端做实际交互测试，临时注册账号 `webtest1224a@example.test` / `webtest1224a`，测试完成后已从数据库彻底清理该账号及其提问、回答、投票、提交、登录事件、功能设置等全部测试数据。

已验证：

1. 公共页面 `/`、`/explore`、`/rules`、`/stats`、`/about-me`、`/change-logs`、`/login`、`/register`、`/i18n/en?to=/explore` 均返回 200，无模板/服务端错误。
2. 注册与登录（含数学验证码）正常；登录后 `/user/questions`、`/user/profile`、`/user/votes`、`/user/votes/new`、`/user/votes/17/edit`、`/user/votes/17/results`、`/user/votes/17/preview`、`/user/insights` 均返回 200。
3. 匿名公开提问（验证码通过）成功生成提问 #529；箱主网页端回答成功并显示回答；设为私密/公开切换正常；带 token 的提问者私密链接能查看回答并出现追问入口。
4. 网页端创建并发布单选投票 #17，匿名浏览器提交投票成功显示结果；箱主结果页显示票数、编辑页可打开、导出 CSV 返回 `text/csv` 且内容为「选项甲,1 / 选项乙,0」。
5. 资料页修改昵称/介绍成功写入数据库，主题保存成功，标签表单成功提交（show_in_home 已更新；测试脚本直接设置隐藏输入时标签被前端组件状态覆盖，属于测试注入方式限制，未判定为页面缺陷）。
6. 分享卡片 `/share-card` 返回 200 `image/jpeg`；测试箱子页面与公开提问箱页面均正常返回 200。

浏览器控制台还发现并修复了一项 CSP 配置问题：
- 模板固定从 `https://r2.337845818.best` 加载 `easy.qrcode.min.js` 与 `pickr.min.js`，但 `cspPolicy()` 的 `script-src` 只动态加入 `conf.Upload.ImageBucketCDNHost`。当前测试环境把图片上传 CDN 配成 `127.0.0.1:5892/tamabox`，导致 R2 静态脚本域缺失，浏览器报 `QRCode is not defined` / `Pickr is not defined`。
- 已用旧二进制备份在临时端口验证，使用同一配置时旧版本返回的 CSP 同样缺少 R2 域；因此不是本轮分支升级引入，而是测试环境配置与模板硬编码静态域长期不一致（浏览器缓存可能让之前某次页面看似正常）。
- 已在 `internal/route/csp.go` 的 `script-src` 固定补入模板实际使用的 `https://r2.337845818.best`，并在 `csp_test.go` 加断言；重新部署后真机/Chrome 验证 `QRCode = function`、`Pickr = function`，提示箱页面二维码 canvas 正常生成，控制台不再有这两个脚本的 CSP/ReferenceError。
- 页面仍会请求外部 `https://mami.shiroko.one/api/send` 并返回 500，属于外站/环境依赖，与本次改动无关。
