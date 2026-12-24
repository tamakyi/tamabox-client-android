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
}
