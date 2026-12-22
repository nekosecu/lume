package tv.lume.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.io.File
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Posters and backdrops. Bitmaps are decoded at the size they are drawn and live in graphics memory only.
 *
 * Each request can be cancelled, so racing along a row doesn't queue up fifty downloads ahead of the
 * posters actually on screen, and the newest request is served first. A request that fails because the
 * network is down says so, and the card asks again later instead of staying blank.
 */
object Images {
    enum class Failure { MISSING, OFFLINE }

    class Request internal constructor(
        internal val key: String,
        internal val onReady: (Bitmap) -> Unit,
        internal val onFail: (Failure) -> Unit,
    ) {
        @Volatile internal var cancelled = false
        fun cancel() { cancelled = true }
    }

    private val main = Handler(Looper.getMainLooper())

    /** Last in, first out. */
    private val queue = object : LinkedBlockingDeque<Runnable>() {
        override fun offer(e: Runnable) = offerFirst(e)
    }
    private val pool = ThreadPoolExecutor(4, 4, 20, TimeUnit.SECONDS, queue).apply { allowCoreThreadTimeOut(true) }

    private val memory = object : LruCache<String, Bitmap>(18 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    /** Requests for the same picture share one download. Main thread only. */
    private val waiting = HashMap<String, MutableList<Request>>()

    /** Pictures the server doesn't have; not asked for again until the app restarts. */
    private val missing = java.util.Collections.synchronizedSet(HashSet<String>())

    private lateinit var dir: File
    private const val DISK_MAX = 60L * 1024 * 1024
    private var written = 0

    fun start(context: Context) {
        dir = File(context.cacheDir, "images").apply { mkdirs() }
        pool.execute(::prune)
    }

    fun trim() = memory.evictAll()

    fun cached(url: String, widthPx: Int): Bitmap? = memory.get("$widthPx|$url")

    /** Main thread. Calls back on the main thread, before returning when the picture is in memory. */
    fun load(url: String, widthPx: Int, onFail: (Failure) -> Unit = {}, onReady: (Bitmap) -> Unit): Request {
        val key = "$widthPx|$url"
        val request = Request(key, onReady, onFail)
        memory.get(key)?.let { onReady(it); return request }
        if (url in missing) { onFail(Failure.MISSING); return request }
        waiting[key]?.let { it += request; return request }
        val group = mutableListOf(request)
        waiting[key] = group
        pool.execute {
            // Nobody is left to show it to: give the thread to a picture that is on screen.
            val wanted = arrayOf(true)
            val gate = java.util.concurrent.CountDownLatch(1)
            main.post {
                if (group.all { it.cancelled }) { waiting.remove(key); wanted[0] = false }
                gate.countDown()
            }
            gate.await()
            if (!wanted[0]) return@execute
            val result = runCatching { decode(bytes(url), widthPx) ?: throw Broken() }
            val error = result.exceptionOrNull()
            if (error is Broken) file(url).delete()
            if (error is Broken || error is Http.Missing) missing += url
            result.onSuccess { memory.put(key, it) }
            main.post {
                waiting.remove(key)
                for (r in group) if (!r.cancelled) {
                    result.onSuccess(r.onReady).onFailure { r.onFail(if (url in missing) Failure.MISSING else Failure.OFFLINE) }
                }
            }
        }
        return request
    }

    private class Broken : Exception()

    private fun file(url: String) = File(dir, Catalog.hash(url))

    private fun bytes(url: String): ByteArray {
        val file = file(url)
        if (file.exists()) {
            file.setLastModified(System.currentTimeMillis()) // the least recently seen is dropped first
            return file.readBytes()
        }
        val data = Http.open(url) { Http.bytes(it, Http.MAX_IMAGE) }
        runCatching { Http.write(file, data) }
        if (synchronized(this) { ++written % 100 == 0 }) prune()
        return data
    }

    private fun decode(data: ByteArray, widthPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= widthPx) sample *= 2
        return BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply {
            inSampleSize = sample
            val sampled = bounds.outWidth / sample
            if (widthPx < sampled) { inScaled = true; inDensity = sampled; inTargetDensity = widthPx }
            inPreferredConfig = Bitmap.Config.HARDWARE
        })?.also { it.density = Bitmap.DENSITY_NONE }
    }

    private fun prune() {
        var total = 0L
        dir.listFiles().orEmpty().map { Triple(it, it.lastModified(), it.length()) }.sortedByDescending { it.second }
            .forEach { (file, _, size) -> total += size; if (total > DISK_MAX) file.delete() }
    }
}
