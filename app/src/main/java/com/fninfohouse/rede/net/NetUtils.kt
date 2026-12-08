package com.fninfohouse.rede.net

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

data class LinkInfo(
    val transport: String,          // Wi-Fi, Ethernet (cabo USB), Dados móveis
    val network: Network?,
    val iface: String?,
    val ip: String?,
    val prefix: Int,
    val gateway: String?,
    val dns: List<String>,
    val downKbps: Int,
    val upKbps: Int
)

data class WifiNow(
    val ssid: String,
    val bssid: String,
    val rssi: Int,
    val freqMhz: Int,
    val band: String,
    val channel: Int,
    val linkMbps: Int,
    val txMbps: Int,
    val rxMbps: Int,
    val standard: String
)

data class PingResult(
    val host: String,
    val sent: Int,
    val received: Int,
    val min: Double,
    val avg: Double,
    val max: Double,
    val jitter: Double,
    val lines: List<String>
) {
    val lossPct: Int get() = if (sent == 0) 100 else ((sent - received) * 100) / sent
}

object NetUtils {

    fun transportName(caps: NetworkCapabilities?): String = when {
        caps == null -> "Desconhecido"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet (cabo/USB)"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Dados móveis"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
        else -> "Outro"
    }

    /** Lista todas as redes ativas (Wi-Fi, Ethernet USB, dados móveis). */
    fun allLinks(ctx: Context): List<LinkInfo> {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        return cm.allNetworks.mapNotNull { n ->
            val caps = cm.getNetworkCapabilities(n) ?: return@mapNotNull null
            val lp = cm.getLinkProperties(n) ?: return@mapNotNull null
            toLinkInfo(n, caps, lp)
        }
    }

    fun activeLink(ctx: Context): LinkInfo? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val n = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(n) ?: return null
        val lp = cm.getLinkProperties(n) ?: return null
        return toLinkInfo(n, caps, lp)
    }

    /** Rede local preferida para varredura: Ethernet > Wi-Fi. */
    fun lanLink(ctx: Context): LinkInfo? {
        val links = allLinks(ctx)
        return links.firstOrNull { it.transport.startsWith("Ethernet") && it.ip != null }
            ?: links.firstOrNull { it.transport == "Wi-Fi" && it.ip != null }
    }

    private fun toLinkInfo(n: Network, caps: NetworkCapabilities, lp: LinkProperties): LinkInfo {
        val v4 = lp.linkAddresses.firstOrNull { it.address is Inet4Address }
        val gw = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
        return LinkInfo(
            transport = transportName(caps),
            network = n,
            iface = lp.interfaceName,
            ip = v4?.address?.hostAddress,
            prefix = v4?.prefixLength ?: 24,
            gateway = gw,
            dns = lp.dnsServers.mapNotNull { it.hostAddress },
            downKbps = caps.linkDownstreamBandwidthKbps,
            upKbps = caps.linkUpstreamBandwidthKbps
        )
    }

    fun freqToChannel(f: Int): Int = when {
        f == 2484 -> 14
        f in 2412..2472 -> (f - 2407) / 5
        f in 5160..5885 -> (f - 5000) / 5
        f in 5955..7115 -> (f - 5950) / 5
        else -> 0
    }

    fun band(f: Int): String = when {
        f in 2400..2500 -> "2.4 GHz"
        f in 4900..5900 -> "5 GHz"
        f in 5925..7125 -> "6 GHz"
        else -> "?"
    }

    fun standardName(code: Int): String = when (code) {
        1 -> "Legacy (a/b/g)"
        4 -> "Wi-Fi 4 (n)"
        5 -> "Wi-Fi 5 (ac)"
        6 -> "Wi-Fi 6 (ax)"
        7 -> "WiGig (ad)"
        8 -> "Wi-Fi 7 (be)"
        else -> "-"
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun wifiNow(ctx: Context): WifiNow? {
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java) ?: return null
        val info: WifiInfo = wm.connectionInfo ?: return null
        if (info.networkId == -1 && info.rssi <= -127) return null
        val ssid = info.ssid?.trim('"')?.takeIf { it != "<unknown ssid>" } ?: "(oculto / sem permissão de localização)"
        val std = if (Build.VERSION.SDK_INT >= 30) standardName(info.wifiStandard) else "-"
        val tx = if (Build.VERSION.SDK_INT >= 29) info.txLinkSpeedMbps else info.linkSpeed
        val rx = if (Build.VERSION.SDK_INT >= 29) info.rxLinkSpeedMbps else info.linkSpeed
        return WifiNow(
            ssid = ssid,
            bssid = info.bssid ?: "-",
            rssi = info.rssi,
            freqMhz = info.frequency,
            band = band(info.frequency),
            channel = freqToChannel(info.frequency),
            linkMbps = info.linkSpeed,
            txMbps = tx,
            rxMbps = rx,
            standard = std
        )
    }

    fun rssiQuality(rssi: Int): String = when {
        rssi >= -55 -> "Excelente"
        rssi >= -65 -> "Bom"
        rssi >= -72 -> "Regular"
        rssi >= -80 -> "Fraco"
        else -> "Muito fraco"
    }

    /** Converte RSSI em 0..1 para cor/gráficos. */
    fun rssiFrac(rssi: Int): Float = ((rssi + 90).coerceIn(0, 60)) / 60f

    fun ipToInt(ip: String): Int {
        val p = ip.split(".").map { it.toInt() }
        return (p[0] shl 24) or (p[1] shl 16) or (p[2] shl 8) or p[3]
    }

    fun intToIp(v: Int): String =
        "${(v ushr 24) and 255}.${(v ushr 16) and 255}.${(v ushr 8) and 255}.${v and 255}"

    /** Hosts da sub-rede (limitado a /22 = 1022 hosts para não demorar demais). */
    fun subnetHosts(ip: String, prefix: Int): List<String> {
        val pf = prefix.coerceIn(22, 30)
        val mask = if (pf == 0) 0 else (-1 shl (32 - pf))
        val base = ipToInt(ip) and mask
        val count = (1 shl (32 - pf)) - 2
        return (1..count).map { intToIp(base + it) }
    }

    suspend fun tcpOpen(host: String, port: Int, timeoutMs: Int, network: Network? = null): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val s = network?.socketFactory?.createSocket() ?: Socket()
                s.use { it.connect(InetSocketAddress(host, port), timeoutMs) }
                true
            } catch (e: java.net.ConnectException) {
                // "Connection refused" = host existe, porta fechada
                false
            } catch (e: Exception) {
                false
            }
        }

    /** Tempo de resposta TCP (ms). Conexão recusada também conta como resposta. null = sem resposta. */
    suspend fun tcpRtt(host: String, port: Int, timeoutMs: Int, network: Network? = null): Long? = withContext(Dispatchers.IO) {
        val t = System.nanoTime()
        try {
            val s = network?.socketFactory?.createSocket() ?: Socket()
            s.use { it.connect(InetSocketAddress(host, port), timeoutMs) }
            (System.nanoTime() - t) / 1_000_000
        } catch (e: java.net.ConnectException) {
            if (e.message?.contains("refused", true) == true) (System.nanoTime() - t) / 1_000_000 else null
        } catch (_: Exception) { null }
    }

    /** true se o host respondeu de alguma forma (inclusive recusando a conexão). */
    suspend fun hostAlive(host: String, timeoutMs: Int, network: Network? = null): Boolean =
        withContext(Dispatchers.IO) {
            for (port in intArrayOf(80, 443)) {
                try {
                    val s = network?.socketFactory?.createSocket() ?: Socket()
                    s.use { it.connect(InetSocketAddress(host, port), timeoutMs) }
                    return@withContext true
                } catch (e: java.net.ConnectException) {
                    if (e.message?.contains("refused", true) == true) return@withContext true
                } catch (_: Exception) { }
            }
            try {
                InetAddress.getByName(host).isReachable(timeoutMs)
            } catch (_: Exception) { false }
        }

    suspend fun reverseDns(ip: String): String? = withContext(Dispatchers.IO) {
        try {
            val h = InetAddress.getByName(ip).canonicalHostName
            if (h == ip) null else h
        } catch (_: Exception) { null }
    }

    /** Usa o binário ping do Android (não precisa root). */
    suspend fun ping(host: String, count: Int = 10, intervalSec: Double = 0.5, size: Int = 56,
                     onLine: (String) -> Unit = {}): PingResult = withContext(Dispatchers.IO) {
        val lines = mutableListOf<String>()
        val times = mutableListOf<Double>()
        try {
            val cmd = listOf("/system/bin/ping", "-c", "$count", "-i", "$intervalSec", "-s", "$size", "-W", "2", host)
            val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
            p.inputStream.bufferedReader().useLines { seq ->
                seq.forEach { l ->
                    lines += l
                    onLine(l)
                    Regex("time=([0-9.]+)").find(l)?.let { times += it.groupValues[1].toDouble() }
                }
            }
            p.waitFor()
        } catch (e: Exception) {
            lines += "Erro: ${e.message}"
            onLine("Erro: ${e.message}")
        }
        val jitter = if (times.size > 1) times.zipWithNext { a, b -> kotlin.math.abs(a - b) }.average() else 0.0
        PingResult(
            host = host, sent = count, received = times.size,
            min = times.minOrNull() ?: 0.0, avg = if (times.isEmpty()) 0.0 else times.average(),
            max = times.maxOrNull() ?: 0.0, jitter = jitter, lines = lines
        )
    }

    suspend fun publicIp(network: Network? = null): String? = withContext(Dispatchers.IO) {
        try {
            val url = URL("https://api.ipify.org")
            val c = (network?.openConnection(url) ?: url.openConnection()) as java.net.HttpURLConnection
            c.connectTimeout = 4000; c.readTimeout = 4000
            c.inputStream.bufferedReader().readText().trim()
        } catch (_: Exception) { null }
    }

    suspend fun dnsResolve(name: String): Pair<Long, List<String>>? = withContext(Dispatchers.IO) {
        try {
            val t = System.nanoTime()
            val r = InetAddress.getAllByName(name).mapNotNull { it.hostAddress }
            Pair((System.nanoTime() - t) / 1_000_000, r)
        } catch (_: Exception) { null }
    }
}
