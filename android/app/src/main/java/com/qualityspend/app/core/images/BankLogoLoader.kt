package com.qualityspend.app.core.images

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.qualityspend.app.ui.designsystem.components.BankLogos
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Bank logos for [com.qualityspend.app.ui.designsystem.components.BankLogoTile] (design/bank-logos/plan.md §8).
 *
 * - Its own [client], **without** the API client's auth interceptor: logos are public (`GET /v1/institutions/…/logo`)
 *   and our JWT never goes to them. In the app the client has a 2 MB disk [Cache], so the server's
 *   `immutable` / ETag headers do the disk caching; the version in the URL is the cache key.
 * - In front of it a small memory cache (at most [maxEntries] decoded bitmaps, least recently used dropped).
 * - Fetch and decode run on [io]; concurrent loads of one URL share one request. Failures (offline, 404, bad PNG)
 *   return null and aren't cached: the next screen load tries again. Nothing here ever reports an error.
 * - Only relative URLs (`/v1/…`) are fetched, resolved against [baseUrl] (the API base the URL came from).
 */
class BankLogoLoader(
    private val baseUrl: () -> String,
    client: () -> OkHttpClient,
    private val decode: (bytes: ByteArray, sizePx: Int) -> ImageBitmap? = ::decodeSampled,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val maxEntries: Int = 24,
) : BankLogos {
    private val client by lazy(client)
    private val scope = CoroutineScope(SupervisorJob() + io)
    private val lock = Any()
    private val memory = object : LinkedHashMap<String, ImageBitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>) = size > maxEntries
    }
    private val inFlight = HashMap<String, Deferred<ImageBitmap?>>()

    override fun cached(url: String): ImageBitmap? = synchronized(lock) { memory[url] }

    override suspend fun load(url: String, sizePx: Int): ImageBitmap? {
        cached(url)?.let { return it }
        val job = synchronized(lock) {
            memory[url]?.let { return it }
            inFlight.getOrPut(url) {
                scope.async {
                    val image = fetch(url, sizePx)
                    synchronized(lock) {
                        if (image != null) memory[url] = image
                        inFlight.remove(url)
                    }
                    image
                }
            }
        }
        return job.await()
    }

    private fun fetch(url: String, sizePx: Int): ImageBitmap? = try {
        if (!url.startsWith("/")) null
        else {
            // No Authorization header: a plain GET on a public, cacheable URL.
            val request = Request.Builder().url(baseUrl().trimEnd('/') + url).get().build()
            client.newCall(request).execute().use { response ->
                val body = response.body
                if (!response.isSuccessful || body.contentLength() > MAX_BYTES) null
                else body.bytes().takeIf { it.size <= MAX_BYTES }?.let { decode(it, sizePx) }
            }
        }
    } catch (_: Exception) {
        null
    }

    companion object {
        /** The server never serves more than 64 KB; anything much bigger isn't a logo. */
        private const val MAX_BYTES = 256L * 1024

        /** The app's loader: a 2 MB disk cache in `cacheDir/bank-logos` behind a client with no interceptors. */
        fun create(context: Context, baseUrl: () -> String): BankLogoLoader {
            val dir = File(context.cacheDir, "bank-logos")
            return BankLogoLoader(
                baseUrl = baseUrl,
                client = {
                    OkHttpClient.Builder()
                        .cache(Cache(dir, 2L * 1024 * 1024))
                        .callTimeout(15, TimeUnit.SECONDS)
                        .build()
                },
            )
        }

        /** Decodes off the main thread, sampled down toward [sizePx] (logos are at most 512 px a side). */
        fun decodeSampled(bytes: ByteArray, sizePx: Int): ImageBitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= sizePx && bounds.outHeight / (sample * 2) >= sizePx) sample *= 2
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return null
            bitmap.prepareToDraw()
            return bitmap.asImageBitmap()
        }
    }
}
