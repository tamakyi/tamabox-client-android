package one.shiroko.tamabox.client.core

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 网络层行为测试（本地 JDK HttpServer，不依赖真实站点）：
 * - 协程取消会真正取消 OkHttp Call，而不是等阻塞请求读完才返回；
 * - GET 5xx 只重试一次；
 * - POST 失败绝不自动重放。
 */
class ClientApiHttpTest {
    private suspend fun withServer(
        handler: (com.sun.net.httpserver.HttpExchange) -> Unit,
        block: suspend (port: Int) -> Unit,
    ) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val pool = Executors.newCachedThreadPool()
        server.executor = pool
        server.createContext("/") { ex ->
            try {
                handler(ex)
            } catch (_: Throwable) {
                // 客户端主动取消时连接会被关闭，测试服务端写回失败属预期。
            } finally {
                ex.close()
            }
        }
        server.start()
        try {
            block(server.address.port)
        } finally {
            server.stop(0)
            pool.shutdownNow()
        }
    }

    @Test
    fun cancellingCoroutineAbortsInFlightHttpCall() = runBlocking {
        withServer({ ex ->
            Thread.sleep(2_000)
            val body = """{"items":[],"has_more":false,"next_cursor":"","stats":null}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }) { port ->
            val api = ClientApi("TamaBoxTest")
            val started = System.nanoTime()
            val job = launch(Dispatchers.Default) {
                api.listQuestions("http://127.0.0.1:$port", "tbk_test", QuestionListFilter())
            }
            delay(150)
            job.cancelAndJoin()
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            assertTrue("取消耗时 ${elapsedMs}ms，应远小于服务端 2000ms 延迟", elapsedMs < 1_200)
            assertTrue(job.isCancelled)
        }
    }

    @Test
    fun getRetriesOnceOnServerError() = runBlocking {
        val count = AtomicInteger(0)
        withServer({ ex ->
            if (count.incrementAndGet() == 1) {
                ex.sendResponseHeaders(503, -1)
            } else {
                val body = """{"items":[],"has_more":false,"next_cursor":"","stats":null}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
        }) { port ->
            val api = ClientApi("TamaBoxTest")
            val page = api.listQuestions("http://127.0.0.1:$port", "tbk_test", QuestionListFilter())
            assertEquals(2, count.get())
            assertTrue(page.items.isEmpty())
        }
    }

    @Test
    fun postIsNeverRetried() = runBlocking {
        val count = AtomicInteger(0)
        withServer({ ex ->
            count.incrementAndGet()
            val body = """{"error":"temporary"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(503, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }) { port ->
            val api = ClientApi("TamaBoxTest")
            try {
                api.questionSetRead("http://127.0.0.1:$port", "tbk_test", 1L)
                fail("POST 503 应抛出 ApiException")
            } catch (e: ApiException) {
                assertTrue(e.message.orEmpty().isNotEmpty())
            }
            assertEquals(1, count.get())
        }
    }

    @Test
    fun revokeAllClientKeysKeepsCurrentDevice() = runBlocking {
        var requestBody = ""
        withServer({ ex ->
            requestBody = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val body = """{"ok":true}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }) { port ->
            val api = ClientApi("TamaBoxTest")
            api.revokeAllClientKeys("http://127.0.0.1:$port", "tbk_test", "pw", "123456")
            val json = org.json.JSONObject(requestBody)
            assertTrue("必须请求保留当前设备", json.optBoolean("keep_current", false))
            assertEquals("pw", json.optString("password"))
            assertEquals("123456", json.optString("code"))
        }
    }

    @Test
    fun conflictHeadersAndExplicitForceRetry() = runBlocking {
        val current = AtomicReference("rev1")
        val seenRev = AtomicReference("")
        val seenForce = AtomicReference("")
        val next = mapOf("rev1" to "rev2", "rev5" to "rev6", "rev6" to "rev7", "rev2" to "rev5")
        fun respond(ex: com.sun.net.httpserver.HttpExchange, code: Int, body: String) {
            val bytes = body.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
            ex.sendResponseHeaders(code, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        withServer({ ex ->
            val path = ex.requestURI.path
            val method = ex.requestMethod
            when {
                path == "/api/v1/client/questions/7" && method == "GET" -> respond(ex, 200,
                    """{"id":7,"content":"q","answer":"old","answer_revision":"${current.get()}"}""")
                path == "/api/v1/client/questions/7/answer" && method == "POST" -> {
                    seenRev.set(ex.requestHeaders.getFirst("X-Edit-Revision").orEmpty())
                    seenForce.set(ex.requestHeaders.getFirst("X-Edit-Force").orEmpty())
                    if (seenForce.get() != "1" && seenRev.get() != current.get()) {
                        respond(ex, 409, """{"error":"updated elsewhere","conflict":true,"code":"edit_conflict","revision":"${current.get()}"}""")
                    } else {
                        current.set(next[current.get()] ?: current.get())
                        respond(ex, 200, """{"ok":true,"message":"saved","question":{"id":7,"content":"q","answer":"mine","answer_revision":"${current.get()}"}}""")
                    }
                }
                path == "/api/v1/client/settings" && method == "GET" ->
                    respond(ex, 200, """{"revision":"s-${current.get()}","user":{"id":1}}""")
                path == "/api/v1/client/settings/tags" && method == "POST" -> {
                    seenRev.set(ex.requestHeaders.getFirst("X-Edit-Revision").orEmpty())
                    seenForce.set(ex.requestHeaders.getFirst("X-Edit-Force").orEmpty())
                    if (seenForce.get() != "1" && seenRev.get() != "s-${current.get()}") {
                        respond(ex, 409, """{"error":"updated elsewhere","conflict":true,"code":"edit_conflict","revision":"s-${current.get()}"}""")
                    } else {
                        current.set(next[current.get()] ?: current.get())
                        respond(ex, 200, """{"ok":true,"revision":"s-${current.get()}","tags":"tag1"}""")
                    }
                }
                else -> respond(ex, 404, """{"error":"not found"}""")
            }
        }) { port ->
            val server = "http://127.0.0.1:$port"
            val api = ClientApi("TamaBoxTest")
            api.getQuestion(server, "tbk_test", 7)
            val first = api.answerQuestion(server, "tbk_test", 7, "mine", null)
            assertEquals("rev2", first.second.answerRevision)
            assertEquals("rev1", seenRev.get())

            // 另一设备写入 rev5；本机缓存仍是 rev2，服务端必须拒绝并给出最新摘要。
            current.set("rev5")
            try {
                api.answerQuestion(server, "tbk_test", 7, "mine", null)
                fail("stale update should be rejected")
            } catch (e: ApiException) {
                assertTrue(e.conflict)
                assertEquals("edit_conflict", e.conflictCode)
                assertEquals("rev5", e.currentRevision)
            }
            assertEquals("rev2", seenRev.get())
            assertEquals("", seenForce.get())
            val forced = api.answerQuestion(server, "tbk_test", 7, "mine", null, force = true)
            assertEquals("rev6", forced.second.answerRevision)
            assertEquals("rev2", seenRev.get())
            assertEquals("1", seenForce.get())

            // 设置：成功响应里的 revision 会推进缓存；过期后明确 force 才覆盖。
            api.getSettings(server, "tbk_test")
            api.updateTags(server, "tbk_test", "tag1", true)
            assertEquals("s-rev6", seenRev.get())
            current.set("rev2") // 其他设备写入 s-rev2；本机缓存 s-rev7 已过期
            try {
                api.updateTags(server, "tbk_test", "tag2", true)
                fail("stale settings update should be rejected")
            } catch (e: ApiException) {
                assertTrue(e.conflict)
                assertEquals("s-rev2", e.currentRevision)
            }
            api.updateTags(server, "tbk_test", "tag2", true, force = true)
            assertEquals("s-rev7", seenRev.get())
            assertEquals("1", seenForce.get())
        }
    }
}
