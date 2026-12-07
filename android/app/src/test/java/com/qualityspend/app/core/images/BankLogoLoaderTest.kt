package com.qualityspend.app.core.images

import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.Cache
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.lang.reflect.Proxy
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * [BankLogoLoader] against a local HTTP server (a raw socket, so no new test dependency): memory and HTTP caching,
 * one request for concurrent loads, failures not cached, no auth header, a new version is a new request.
 * Decoding is faked (BitmapFactory needs a device); every fetched body becomes a fresh fake bitmap.
 */
class BankLogoLoaderTest {
    @get:Rule val tmp = TemporaryFolder()

    /** A tiny one-request-per-connection HTTP/1.1 server (no new test dependency; the JDK's isn't on Android's classpath). */
    private lateinit var server: ServerSocket
    private val pool = Executors.newCachedThreadPool()
    private val requests = Collections.synchronizedList(mutableListOf<Pair<String, String?>>())
    private val requestCount = AtomicInteger()

    /** What the server answers for a request target: status, body; set per test. */
    @Volatile private var answer: (target: String, n: Int) -> Pair<Int, ByteArray> = { _, _ -> 200 to PNG }
    @Volatile private var gate: CountDownLatch? = null

    @Before fun start() {
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        pool.execute {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: Exception) { break }
                pool.execute { socket.use { serve(it) } }
            }
        }
    }

    private fun serve(socket: Socket) {
        val input = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1))
        val target = input.readLine()?.split(" ")?.getOrNull(1) ?: return
        var auth: String? = null
        while (true) {
            val line = input.readLine() ?: break
            if (line.isEmpty()) break
            if (line.startsWith("Authorization:", ignoreCase = true)) auth = line.substringAfter(":").trim()
        }
        val n = requestCount.incrementAndGet()
        requests += target to auth
        gate?.await(5, TimeUnit.SECONDS)
        val (status, body) = answer(target, n)
        val cache = if (status == 200) "Cache-Control: public, max-age=31536000, immutable\r\n" else ""
        val head = "HTTP/1.1 $status X\r\nContent-Type: image/png\r\n${cache}Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().apply { write(head.toByteArray(Charsets.ISO_8859_1)); write(body); flush() }
    }

    @After fun stop() {
        server.close()
        pool.shutdownNow()
    }

    private val base get() = "http://127.0.0.1:${server.localPort}"

    private fun loader(cacheDir: java.io.File = tmp.newFolder(), decode: (ByteArray, Int) -> ImageBitmap? = { b, _ -> if (b.isEmpty()) null else fakeBitmap() }) =
        BankLogoLoader(
            baseUrl = { "$base/" },
            client = { OkHttpClient.Builder().cache(Cache(cacheDir, 2L * 1024 * 1024)).build() },
            decode = decode,
            io = Dispatchers.IO,
        )

    @Test fun `second load is served from memory, and cached() then answers synchronously`() = runBlocking<Unit> {
        val l = loader()
        assertNull(l.cached(URL))
        val first = l.load(URL, 56)
        assertNotNull(first)
        assertSame(first, l.load(URL, 56))
        assertSame(first, l.cached(URL))
        assertEquals(1, requestCount.get())
        assertEquals(URL, requests.single().first)
    }

    @Test fun `a new loader (app restart) is served by the HTTP disk cache`() = runBlocking<Unit> {
        val dir = tmp.newFolder()
        assertNotNull(loader(dir).load(URL, 56))
        assertNotNull(loader(dir).load(URL, 56))
        assertEquals(1, requestCount.get())
    }

    @Test fun `concurrent loads of one URL share one request`() = runBlocking<Unit> {
        val l = loader()
        gate = CountDownLatch(1)
        val loads = (1..5).map { async(Dispatchers.IO) { l.load(URL, 56) } }
        Thread.sleep(300)
        gate!!.countDown()
        val images = loads.awaitAll()
        assertEquals(1, requestCount.get())
        assertTrue(images.all { it != null && it === images.first() })
    }

    @Test fun `a failed fetch returns null and isn't cached`() = runBlocking<Unit> {
        answer = { _, n -> if (n == 1) 404 to ByteArray(0) else 200 to PNG }
        val l = loader()
        assertNull(l.load(URL, 56))
        assertNull(l.cached(URL))
        assertNotNull(l.load(URL, 56))
        assertEquals(2, requestCount.get())
    }

    @Test fun `a body that doesn't decode returns null and isn't cached`() = runBlocking<Unit> {
        var decodes = 0
        val l = loader(decode = { _, _ -> decodes++; if (decodes == 1) null else fakeBitmap() })
        assertNull(l.load(URL, 56))
        assertNotNull(l.load(URL, 56))
    }

    @Test fun `offline returns null`() = runBlocking<Unit> {
        server.close()
        assertNull(loader().load(URL, 56))
    }

    @Test fun `never sends an Authorization header`() = runBlocking<Unit> {
        loader().load(URL, 56)
        assertNull(requests.single().second)
    }

    @Test fun `a new version is a new request`() = runBlocking<Unit> {
        val l = loader()
        val old = l.load(URL, 56)
        val new = l.load(URL.replace("v=1111", "v=2222"), 56)
        assertNotNull(new)
        assertTrue(old !== new)
        assertEquals(2, requestCount.get())
    }

    @Test fun `only relative URLs are fetched`() = runBlocking<Unit> {
        assertNull(loader().load("https://example.com/logo.png", 56))
        assertEquals(0, requestCount.get())
    }

    private companion object {
        const val URL = "/v1/institutions/ins_1/logo?v=1111"
        val PNG = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2, 3)

        /** A stand-in ImageBitmap (identity only). */
        fun fakeBitmap(): ImageBitmap = Proxy.newProxyInstance(ImageBitmap::class.java.classLoader, arrayOf(ImageBitmap::class.java)) { proxy, m, args ->
            when (m.name) {
                "equals" -> proxy === args?.get(0)
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "FakeBitmap"
                "getWidth", "getHeight" -> 56
                else -> null
            }
        } as ImageBitmap
    }
}
