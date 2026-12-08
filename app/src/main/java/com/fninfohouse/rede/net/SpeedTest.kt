package com.fninfohouse.rede.net

import android.net.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicLong

data class SpeedResult(
    val pingMs: Double,
    val jitterMs: Double,
    val downMbps: Double,
    val upMbps: Double,
    val via: String
)

/** Teste de velocidade usando os servidores públicos da Cloudflare (speed.cloudflare.com). */
object SpeedTest {
    private const val BASE = "https://speed.cloudflare.com"

    private fun open(url: String, net: Network?): HttpURLConnection {
        val u = URL(url)
        return ((net?.openConnection(u) ?: u.openConnection()) as HttpURLConnection).apply {
            connectTimeout = 6000; readTimeout = 10000
            setRequestProperty("User-Agent", "FNRede/1.0")
        }
    }

    suspend fun latency(net: Network?, samples: Int = 10): Pair<Double, Double> = withContext(Dispatchers.IO) {
        val t = mutableListOf<Double>()
        repeat(samples) {
            try {
                val s = System.nanoTime()
                val c = open("$BASE/__down?bytes=0", net)
                c.inputStream.use { it.readBytes() }
                t += (System.nanoTime() - s) / 1e6
                c.disconnect()
            } catch (_: Exception) { }
        }
        if (t.isEmpty()) return@withContext Pair(0.0, 0.0)
        t.sort()
        val use = t.take((t.size * 0.8).toInt().coerceAtLeast(1))
        val jit = if (use.size > 1) use.zipWithNext { a, b -> kotlin.math.abs(a - b) }.average() else 0.0
        Pair(use.average(), jit)
    }

    /** Download em paralelo por [seconds]; retorna Mbps. */
    suspend fun download(net: Network?, seconds: Int = 10, threads: Int = 4, onMbps: (Double) -> Unit): Double = coroutineScope {
        val total = AtomicLong(0)
        val start = System.nanoTime()
        val end = start + seconds * 1_000_000_000L
        val jobs = (1..threads).map {
            async(Dispatchers.IO) {
                val buf = ByteArray(64 * 1024)
                while (isActive && System.nanoTime() < end) {
                    try {
                        val c = open("$BASE/__down?bytes=25000000", net)
                        c.inputStream.use { ins ->
                            while (System.nanoTime() < end) {
                                val n = ins.read(buf); if (n < 0) break
                                total.addAndGet(n.toLong())
                            }
                        }
                        c.disconnect()
                    } catch (_: Exception) { Thread.sleep(200) }
                }
            }
        }
        val reporter = async(Dispatchers.Default) {
            while (System.nanoTime() < end) {
                Thread.sleep(300)
                val el = (System.nanoTime() - start) / 1e9
                onMbps(total.get() * 8 / el / 1e6)
            }
        }
        jobs.awaitAll(); reporter.await()
        total.get() * 8 / ((System.nanoTime() - start) / 1e9) / 1e6
    }

    suspend fun upload(net: Network?, seconds: Int = 8, threads: Int = 3, onMbps: (Double) -> Unit): Double = coroutineScope {
        val total = AtomicLong(0)
        val start = System.nanoTime()
        val end = start + seconds * 1_000_000_000L
        val chunk = ByteArray(256 * 1024) { (it % 251).toByte() }
        val jobs = (1..threads).map {
            async(Dispatchers.IO) {
                while (isActive && System.nanoTime() < end) {
                    try {
                        val c = open("$BASE/__up", net)
                        c.requestMethod = "POST"; c.doOutput = true
                        c.setFixedLengthStreamingMode(chunk.size * 8)
                        c.setRequestProperty("Content-Type", "application/octet-stream")
                        c.outputStream.use { os ->
                            repeat(8) {
                                if (System.nanoTime() < end) { os.write(chunk); total.addAndGet(chunk.size.toLong()) }
                                else os.write(chunk) // completa o corpo declarado
                            }
                        }
                        c.responseCode
                        c.disconnect()
                    } catch (_: Exception) { Thread.sleep(200) }
                }
            }
        }
        val reporter = async(Dispatchers.Default) {
            while (System.nanoTime() < end) {
                Thread.sleep(300)
                val el = (System.nanoTime() - start) / 1e9
                onMbps(total.get() * 8 / el / 1e6)
            }
        }
        jobs.awaitAll(); reporter.await()
        total.get() * 8 / ((System.nanoTime() - start) / 1e9) / 1e6
    }
}
