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
    val via: String,
    val isp: String = "",
    val server: String = "",
    val location: String = "",
    val pingDown: Double = 0.0,
    val pingUp: Double = 0.0
)

data class ProviderInfo(val isp: String, val asn: Int, val ip: String, val city: String, val server: String)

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

    /** Provedor (ASN), cidade e servidor de teste. */
    suspend fun provider(net: Network?): ProviderInfo? = withContext(Dispatchers.IO) {
        try {
            val c = open("$BASE/meta", net)
            val j = org.json.JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val colo = j.opt("colo")
            val server = when (colo) {
                is org.json.JSONObject -> listOf(colo.optString("city"), colo.optString("iata")).filter { it.isNotBlank() }.joinToString(" – ")
                is String -> colo
                else -> ""
            }
            val city = listOf(j.optString("city"), j.optString("region")).filter { it.isNotBlank() }.distinct().joinToString(", ")
            ProviderInfo(j.optString("asOrganization"), j.optInt("asn"), j.optString("clientIp"), city, "Cloudflare $server".trim())
        } catch (_: Exception) {
            try {
                val c = open("https://ipinfo.io/json", net)
                val j = org.json.JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                val org = j.optString("org")
                ProviderInfo(org.substringAfter(" "), org.substringBefore(" ").removePrefix("AS").toIntOrNull() ?: 0, j.optString("ip"),
                    listOf(j.optString("city"), j.optString("region")).filter { it.isNotBlank() }.joinToString(", "), "Cloudflare")
            } catch (_: Exception) { null }
        }
    }

    /** Latência medida enquanto outro teste roda (ping "com carga"). */
    suspend fun latencyUntil(net: Network?, endNanos: Long): Double = withContext(Dispatchers.IO) {
        val t = mutableListOf<Double>()
        while (System.nanoTime() < endNanos) {
            try {
                val s = System.nanoTime()
                val c = open("$BASE/__down?bytes=0", net)
                c.inputStream.use { it.readBytes() }; c.disconnect()
                t += (System.nanoTime() - s) / 1e6
            } catch (_: Exception) { }
            Thread.sleep(250)
        }
        if (t.isEmpty()) 0.0 else t.sorted()[t.size / 2]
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
