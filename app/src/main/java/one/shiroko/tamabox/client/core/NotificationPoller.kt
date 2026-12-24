package one.shiroko.tamabox.client.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Response
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.random.Random

interface PollerListener {
    /** 有新提问：弹通知并把基线推进到最新 ID。 */
    fun onNewQuestions(profile: KeyFile, summary: NotificationSummary)

    /** 服务端明确判定密钥失效（401）：由调用方清理该站点配置并提示用户。 */
    fun onKeyInvalid(profile: KeyFile)
}

fun notificationProfileKey(key: KeyFile): String =
    key.id.trim().ifEmpty { key.server + "|" + key.token }

/**
 * 新提问通知轮询器（移植自桌面端 notifications.go）：
 * - 优先 SSE 长连接（GET /api/v1/client/notifications/stream，Bearer + Last-Event-ID）；
 * - SSE 不可用/断线时降级为轮询（POST /api/v1/client/notifications，30s ±5s 抖动一次），
 *   同时按 2s→60s 指数退避重试 SSE；
 * - 首次连接只建基线不弹旧通知；基线持久化在 BaselineStore，重启后可补上进程死亡期间的新提问；
 * - 只有 KeyInvalidException（401）触发失效处理，网络错误/503 一律保留密钥。
 */
class NotificationPoller(
    private val api: ApiClient,
    private val baselines: BaselineStore,
    private val listener: PollerListener,
    private val activeProfile: () -> KeyFile?,
    private val pollIntervalMs: Long = 30_000L,
    private val pollJitterMs: Long = 5_000L,
    private val reconnectBaseMs: Long = 2_000L,
    private val reconnectMaxMs: Long = 60_000L,
) {
    @Volatile
    private var stopped = false
    private var job: Job? = null
    private var reconnectDelayMs = reconnectBaseMs

    @Volatile
    private var currentResponse: Response? = null

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        stopped = false
        job = scope.launch(Dispatchers.IO) { run() }
    }

    fun stop() {
        stopped = true
        currentResponse?.let { runCatching { it.close() } }
        job?.cancel()
        job = null
    }

    private suspend fun run() {
        while (currentCoroutineContext().isActive && !stopped) {
            val key = activeProfile()
            if (key == null) {
                delay(2_000)
                continue
            }
            val profileKey = notificationProfileKey(key)
            try {
                streamOnce(key, profileKey)
            } catch (e: CancellationException) {
                throw e
            } catch (e: KeyInvalidException) {
                handleInvalidKey(key, profileKey)
                continue
            } catch (e: Exception) {
                // SSE 不可用或断线：下面进入降级轮询。
            }
            if (stopped || !currentCoroutineContext().isActive) return

            // 站点被切换/删除时立刻重连到新站点，不计入退避。
            val cur = activeProfile()
            if (cur == null || notificationProfileKey(cur) != profileKey) {
                reconnectDelayMs = reconnectBaseMs
                continue
            }
            if (!pollFallback(key, profileKey)) return
        }
    }

    private suspend fun streamOnce(key: KeyFile, profileKey: String) {
        val knownLast = baselines.getLastId(profileKey)
        val resp = api.openNotificationStream(key.server, key.token, knownLast)
        currentResponse = resp
        try {
            resp.use {
                // 首连接时不带基线：先跑一次基线轮询，避免启动即弹一堆历史提问。
                if (knownLast == null) baseline(key, profileKey)
                val reader = BufferedReader(InputStreamReader(resp.body!!.byteStream(), Charsets.UTF_8))
                val dataLines = ArrayList<String>()
                while (currentCoroutineContext().isActive && !stopped) {
                    val line = reader.readLine() ?: break
                    when {
                        line.isEmpty() -> {
                            if (dataLines.isNotEmpty()) {
                                val data = dataLines.joinToString("\n")
                                dataLines.clear()
                                parseSseSummary(data)?.let { handleSummary(key, profileKey, it) }
                            }
                        }
                        line.startsWith(":") -> {
                            // 心跳注释（约 25s 一次）时检查站点是否被切换，避免每行都复制全部站点配置。
                            val cur = activeProfile()
                            if (cur == null || notificationProfileKey(cur) != profileKey) break
                        }
                        line.startsWith("data:") -> dataLines.add(line.removePrefix("data:").trim())
                    }
                }
            }
        } finally {
            currentResponse = null
        }
    }

    /** 降级轮询循环：返回 true 表示继续主循环（重试 SSE 或切站点），false 表示已停止。 */
    private suspend fun pollFallback(key: KeyFile, profileKey: String): Boolean {
        val nextRetryAt = System.currentTimeMillis() + reconnectDelayMs
        reconnectDelayMs = (reconnectDelayMs * 2).coerceAtMost(reconnectMaxMs)
        while (currentCoroutineContext().isActive && !stopped) {
            val cur = activeProfile()
            if (cur == null || notificationProfileKey(cur) != profileKey) {
                reconnectDelayMs = reconnectBaseMs
                return true
            }
            if (System.currentTimeMillis() >= nextRetryAt) return true
            try {
                pollOnce(key, profileKey)
            } catch (e: CancellationException) {
                throw e
            } catch (e: KeyInvalidException) {
                handleInvalidKey(key, profileKey)
                reconnectDelayMs = reconnectBaseMs
                return true
            } catch (e: Exception) {
                // 网络抖动：保持轮询，下一周期再试。
            }
            val jitter = if (pollJitterMs > 0) Random.nextLong(-pollJitterMs, pollJitterMs + 1) else 0L
            delay((pollIntervalMs + jitter).coerceAtLeast(1_000L))
        }
        return false
    }

    private suspend fun pollOnce(key: KeyFile, profileKey: String) {
        val after = baselines.getLastId(profileKey)
        val summary = api.pollNotifications(key.server, key.token, after)
        handleSummary(key, profileKey, summary, forceBaseline = after == null)
    }

    private suspend fun baseline(key: KeyFile, profileKey: String) {
        val summary = api.pollNotifications(key.server, key.token, null)
        baselines.setLastId(profileKey, summary.latestId)
    }

    private fun handleSummary(
        key: KeyFile,
        profileKey: String,
        summary: NotificationSummary,
        forceBaseline: Boolean = false,
    ) {
        val stored = baselines.getLastId(profileKey)
        if (forceBaseline || stored == null) {
            baselines.setLastId(profileKey, summary.latestId)
            return
        }
        if (summary.count > 0 && summary.latest != null && summary.latest.id > stored) {
            listener.onNewQuestions(key, summary)
            baselines.setLastId(profileKey, maxOf(summary.latestId, summary.latest.id))
            return
        }
        if (summary.latestId in 0 until stored) {
            // 站点数据被清理/重建导致 ID 回退：同步基线，避免一直等不到新通知。
            baselines.setLastId(profileKey, summary.latestId)
        }
    }

    private fun handleInvalidKey(key: KeyFile, profileKey: String) {
        baselines.clear(profileKey)
        listener.onKeyInvalid(key)
    }

    private fun parseSseSummary(data: String): NotificationSummary? = try {
        val obj = JSONObject(data)
        val latest = obj.optJSONObject("latest")?.let {
            NotificationItem(
                id = it.optLong("id", 0),
                content = it.optString("content", ""),
                isPrivate = it.optBoolean("is_private", false),
                link = it.optString("link", ""),
            )
        }
        NotificationSummary(obj.optLong("latest_id", 0), obj.optLong("count", 0), latest)
    } catch (e: Exception) {
        null
    }
}
