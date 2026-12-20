package com.fninfohouse.rede.net

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.MacAddress
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import kotlin.coroutines.resume

data class BandResult(
    val band: String,
    val ssid: String,
    val bssid: String,
    val channel: Int,
    val rssi: Int?,
    val linkMbps: Int?,
    val gwMs: Double?,
    val lossPct: Int?,
    val downMbps: Double?,
    val error: String? = null,
    val upMbps: Double? = null,
    val pingMs: Double? = null
)

fun cbFor(onAvail: (Network) -> Unit, onFail: () -> Unit, onCaps: (Network, NetworkCapabilities) -> Unit = { _, _ -> }): ConnectivityManager.NetworkCallback =
    if (Build.VERSION.SDK_INT >= 31) object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
        override fun onAvailable(network: Network) = onAvail(network)
        override fun onUnavailable() = onFail()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = onCaps(network, caps)
    } else object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = onAvail(network)
        override fun onUnavailable() = onFail()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = onCaps(network, caps)
    }

/** Testa a faixa (2.4 ou 5 GHz) em que o celular está conectado agora: sinal, taxa, roteador e velocidade. */
object BandTest {

    suspend fun runCurrent(ctx: Context, onStep: (String) -> Unit, onLive: (Double) -> Unit): BandResult? {
        val w = NetUtils.wifiNow(ctx) ?: return null
        val link = NetUtils.allLinks(ctx).firstOrNull { it.transport == "Wi-Fi" } ?: return null
        val net = link.network
        val base = BandResult(w.band, w.ssid, w.bssid, w.channel, w.rssi, w.txMbps.takeIf { it > 0 } ?: w.linkMbps, null, null, null)
        var gwMs: Double? = null; var loss: Int? = null
        link.gateway?.let { gw ->
            onStep("Resposta do roteador...")
            val port = if (NetUtils.tcpRtt(gw, 80, 800, net) != null) 80 else 53
            val r = (1..12).map { NetUtils.tcpRtt(gw, port, 1000, net).also { delay(120) } }
            val ok = r.filterNotNull()
            gwMs = if (ok.isEmpty()) null else ok.average(); loss = (r.size - ok.size) * 100 / r.size
        }
        onStep("Latência da internet...")
        val (ping, _) = SpeedTest.latency(net, 6)
        onStep("Download em ${w.band}...")
        val d = SpeedTest.download(net, 8) { onLive(it) }
        onStep("Upload em ${w.band}...")
        val u = SpeedTest.upload(net, 6) { onLive(it) }
        val rssiEnd = NetUtils.wifiNow(ctx)?.rssi ?: w.rssi
        return base.copy(rssi = (w.rssi + rssiEnd) / 2, gwMs = gwMs, lossPct = loss, downMbps = d, upMbps = u, pingMs = ping,
            error = if (d < 0.05) "Sem internet nesta rede" else null)
    }
}
