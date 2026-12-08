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
    val error: String? = null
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

/** Conecta numa faixa específica (pelo BSSID) e mede: sinal, taxa, ping no roteador e download. */
object BandTest {

    @SuppressLint("MissingPermission")
    @androidx.annotation.RequiresApi(29)
    suspend fun test(ctx: Context, ap: Ap, pass: String, onStep: (String) -> Unit): BandResult {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val base = BandResult(ap.band, ap.ssid, ap.bssid, ap.channel, null, null, null, null, null)
        val spec = try {
            WifiNetworkSpecifier.Builder().setSsid(ap.ssid).setBssid(MacAddress.fromString(ap.bssid)).apply {
                val c = ap.caps
                when {
                    ap.security == "Aberta" -> Unit
                    c.contains("PSK") || ap.security.startsWith("WPA2") || ap.security.startsWith("WPA (") -> setWpa2Passphrase(pass)
                    c.contains("SAE") || ap.security == "WPA3" -> setWpa3Passphrase(pass)
                    else -> setWpa2Passphrase(pass)
                }
            }.build()
        } catch (e: Exception) { return base.copy(error = "Senha ou rede inválida: ${e.message}") }

        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(spec)
            .build()

        var lastCaps: NetworkCapabilities? = null
        var cb: ConnectivityManager.NetworkCallback? = null
        onStep("Confirme a conexão na janela do Android...")
        val net = withTimeoutOrNull(60_000) {
            suspendCancellableCoroutine<Network?> { c ->
                cb = cbFor(
                    onAvail = { n -> if (c.isActive) c.resume(n) },
                    onFail = { if (c.isActive) c.resume(null) },
                    onCaps = { _, caps -> lastCaps = caps }
                )
                try { cm.requestNetwork(req, cb!!) } catch (e: Exception) { if (c.isActive) c.resume(null) }
            }
        }
        if (net == null) {
            cb?.let { try { cm.unregisterNetworkCallback(it) } catch (_: Exception) { } }
            return base.copy(error = "Não conectou (cancelado, senha errada ou fora de alcance).")
        }
        try {
            onStep("Conectado em ${ap.band}. Medindo...")
            delay(2500)
            val caps = cm.getNetworkCapabilities(net) ?: lastCaps
            var rssi: Int? = caps?.signalStrength?.takeIf { it != Int.MIN_VALUE && it < 0 }
            var link: Int? = null
            if (Build.VERSION.SDK_INT >= 31) (caps?.transportInfo as? WifiInfo)?.let { wi ->
                if (wi.rssi > -127) rssi = wi.rssi
                link = wi.txLinkSpeedMbps.takeIf { it > 0 } ?: wi.linkSpeed.takeIf { it > 0 }
            }
            val lp = cm.getLinkProperties(net)
            val gw = lp?.routes?.firstOrNull { it.gateway is Inet4Address && it.gateway?.isAnyLocalAddress == false }?.gateway?.hostAddress
                ?: (if (Build.VERSION.SDK_INT >= 30) lp?.dhcpServerAddress?.hostAddress else null)
            var gwMs: Double? = null; var loss: Int? = null
            if (gw != null) {
                onStep("Ping no roteador ($gw)...")
                val port = if (NetUtils.tcpRtt(gw, 80, 800, net) != null) 80 else 53
                val r = (1..15).map { NetUtils.tcpRtt(gw, port, 1000, net).also { delay(150) } }
                val okr = r.filterNotNull()
                gwMs = if (okr.isEmpty()) null else okr.average()
                loss = (r.size - okr.size) * 100 / r.size
            }
            onStep("Download (internet por esta faixa)...")
            val down = try { SpeedTest.download(net, 6, 3) { } } catch (_: Exception) { 0.0 }
            return base.copy(rssi = rssi, linkMbps = link, gwMs = gwMs, lossPct = loss, downMbps = down.takeIf { it > 0.05 },
                error = if (down <= 0.05) "Sem rota de internet nesta conexão de teste (Android isola). Ping e sinal valem." else null)
        } finally {
            cb?.let { try { cm.unregisterNetworkCallback(it) } catch (_: Exception) { } }
        }
    }
}
