package org.tvfreedom.core.speed

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min
import kotlin.random.Random

/** Where a run is. */
sealed interface Phase {
    data object Idle : Phase
    data object Ping : Phase
    data object Download : Phase
    data object Upload : Phase
    data object Done : Phase
    data class Failed(val reason: String) : Phase
}

/**
 * Measures the TV's connection against Cloudflare's speed-test servers, the
 * same ones behind speed.cloudflare.com. No account, no key, nothing stored.
 *
 * Response time is how long a connection to the server takes to open. Download
 * and upload each run four streams for eight seconds and leave the first
 * second out, because a connection takes a moment to reach full speed.
 */
object SpeedTest {
    private const val TAG = "tvf-speed"
    private const val HOST = "speed.cloudflare.com"
    private const val BASE = "https://$HOST"
    private const val STREAMS = 4
    private const val RUN_NS = 8_000_000_000L
    private const val WARM_NS = 1_000_000_000L
    private const val DOWN_CHUNK = 25_000_000 // the server refuses much larger ones
    private const val UP_CHUNK = 10_000_000

    var phase by mutableStateOf<Phase>(Phase.Idle)
        private set

    /** Megabits a second right now, while downloading or uploading. */
    var live by mutableStateOf(0.0)
        private set

    /** How far through the current step, 0 to 1. */
    var progress by mutableFloatStateOf(0f)
        private set
    var pingMs by mutableStateOf<Int?>(null)
        private set
    var down by mutableStateOf<Double?>(null)
        private set
    var up by mutableStateOf<Double?>(null)
        private set

    val running: Boolean get() = phase == Phase.Ping || phase == Phase.Download || phase == Phase.Upload

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    fun start() {
        job?.cancel()
        pingMs = null
        down = null
        up = null
        live = 0.0
        progress = 0f
        phase = Phase.Ping
        job = scope.launch {
            try {
                pingMs = withContext(Dispatchers.IO) { ping() }
                phase = Phase.Download
                down = measure { bytes, stop, open -> download(bytes, stop, open) }
                live = 0.0
                progress = 0f
                phase = Phase.Upload
                up = measure { bytes, stop, open -> upload(bytes, stop, open) }
                live = 0.0
                phase = Phase.Done
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "run failed: $e")
                live = 0.0
                phase = Phase.Failed("The test server did not answer. Check the TV's connection.")
            }
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        live = 0.0
        progress = 0f
        if (running) phase = Phase.Idle
    }

    /** The middle one of several timed connections, in milliseconds. */
    private fun ping(): Int {
        val address = InetAddress.getByName(HOST)
        val times = ArrayList<Long>()
        repeat(7) {
            Socket().use { s ->
                val t0 = SystemClock.elapsedRealtimeNanos()
                s.connect(InetSocketAddress(address, 443), 5_000)
                times += SystemClock.elapsedRealtimeNanos() - t0
            }
        }
        return (times.sorted()[times.size / 2] / 1_000_000.0).toInt().coerceAtLeast(1)
    }

    /** Runs [work] on several streams at once and returns megabits a second. */
    private suspend fun measure(
        work: (AtomicLong, AtomicBoolean, MutableSet<HttpURLConnection>) -> Unit,
    ): Double = coroutineScope {
        val bytes = AtomicLong()
        val stop = AtomicBoolean(false)
        val open = ConcurrentHashMap.newKeySet<HttpURLConnection>()
        val workers = List(STREAMS) {
            launch(Dispatchers.IO) { runCatching { work(bytes, stop, open) }.onFailure { Log.w(TAG, "stream ended: $it") } }
        }
        val began = SystemClock.elapsedRealtimeNanos()
        val window = ArrayDeque<Pair<Long, Long>>()
        var warmAt = -1L
        var warmBytes = 0L
        try {
            while (true) {
                delay(200)
                val t = SystemClock.elapsedRealtimeNanos() - began
                val b = bytes.get()
                window.addLast(t to b)
                while (window.size > 6) window.removeFirst() // about a second
                val (t0, b0) = window.first()
                if (t > t0) live = mbps(b - b0, t - t0)
                progress = (t.toFloat() / RUN_NS).coerceAtMost(1f)
                if (warmAt < 0 && t >= WARM_NS) {
                    warmAt = t
                    warmBytes = b
                }
                val over = t >= RUN_NS || workers.all { it.isCompleted }
                if (over) {
                    if (warmAt < 0 || b <= warmBytes) throw IOException("nothing moved")
                    return@coroutineScope mbps(b - warmBytes, t - warmAt)
                }
            }
            @Suppress("UNREACHABLE_CODE")
            0.0
        } finally {
            stop.set(true)
            // Closing the connections frees any stream that is waiting on the network.
            open.forEach { c -> runCatching { c.disconnect() } }
        }
    }

    private fun mbps(bytes: Long, nanos: Long): Double = bytes * 8.0 / 1e6 / (nanos / 1e9)

    private fun connect(path: String): HttpURLConnection =
        (URL(BASE + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 8_000
            useCaches = false
            setRequestProperty("User-Agent", "tv-freedom")
        }

    private fun download(bytes: AtomicLong, stop: AtomicBoolean, open: MutableSet<HttpURLConnection>) {
        val buf = ByteArray(1 shl 16)
        var failures = 0
        while (!stop.get() && failures < 3) {
            val c = connect("/__down?bytes=$DOWN_CHUNK")
            open += c
            try {
                if (c.responseCode != 200) {
                    failures++
                    Thread.sleep(300)
                    continue
                }
                c.inputStream.use { input ->
                    while (!stop.get()) {
                        val n = input.read(buf)
                        if (n < 0) break
                        bytes.addAndGet(n.toLong())
                    }
                }
            } catch (e: IOException) {
                if (!stop.get()) failures++
            } finally {
                open -= c
                c.disconnect()
            }
        }
    }

    private fun upload(bytes: AtomicLong, stop: AtomicBoolean, open: MutableSet<HttpURLConnection>) {
        val buf = Random.nextBytes(1 shl 14)
        var failures = 0
        while (!stop.get() && failures < 3) {
            val c = connect("/__up").apply {
                requestMethod = "POST"
                doOutput = true
                setFixedLengthStreamingMode(UP_CHUNK)
                setRequestProperty("Content-Type", "application/octet-stream")
            }
            open += c
            try {
                c.outputStream.use { out ->
                    var left = UP_CHUNK
                    while (left > 0 && !stop.get()) {
                        val n = min(buf.size, left)
                        out.write(buf, 0, n)
                        bytes.addAndGet(n.toLong())
                        left -= n
                    }
                }
                if (!stop.get() && c.responseCode != 200) failures++
            } catch (e: IOException) {
                if (!stop.get()) failures++
            } finally {
                open -= c
                c.disconnect()
            }
        }
    }
}
