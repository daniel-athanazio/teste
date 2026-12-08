package com.fninfohouse.rede.net

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

data class Ap(
    val ssid: String,
    val bssid: String,
    val rssi: Int,
    val freq: Int,
    val channel: Int,
    val band: String,
    val widthMhz: Int,
    val security: String,
    val standard: String,
    val connected: Boolean,
    val caps: String = ""
)

data class ChannelAdvice(val band: String, val current: Int?, val best: Int, val load: Map<Int, Int>, val text: String)

object WifiScan {

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    suspend fun scan(ctx: Context): Pair<List<Ap>, Boolean> {
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java) ?: return Pair(emptyList(), false)
        val fresh = withTimeoutOrNull(8000) {
            suspendCancellableCoroutine<Boolean> { c ->
                val r = object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        try { ctx.unregisterReceiver(this) } catch (_: Exception) { }
                        if (c.isActive) c.resume(intent?.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false) ?: false)
                    }
                }
                ContextCompat.registerReceiver(ctx, r, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), ContextCompat.RECEIVER_EXPORTED)
                val ok = try { wm.startScan() } catch (_: Exception) { false }
                if (!ok) {
                    try { ctx.unregisterReceiver(r) } catch (_: Exception) { }
                    if (c.isActive) c.resume(false)
                }
                c.invokeOnCancellation { try { ctx.unregisterReceiver(r) } catch (_: Exception) { } }
            }
        } ?: false
        val cur = wm.connectionInfo?.bssid
        val list = try { wm.scanResults } catch (_: SecurityException) { emptyList() }
        return Pair(list.map { toAp(it, cur) }.sortedByDescending { it.rssi }, fresh)
    }

    @Suppress("DEPRECATION")
    private fun toAp(r: ScanResult, curBssid: String?): Ap {
        val ssid = if (Build.VERSION.SDK_INT >= 33) (r.wifiSsid?.toString()?.trim('"') ?: "") else (r.SSID ?: "")
        val width = when (r.channelWidth) {
            ScanResult.CHANNEL_WIDTH_20MHZ -> 20
            ScanResult.CHANNEL_WIDTH_40MHZ -> 40
            ScanResult.CHANNEL_WIDTH_80MHZ -> 80
            ScanResult.CHANNEL_WIDTH_160MHZ, ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> 160
            else -> 20
        }
        val caps = r.capabilities ?: ""
        val sec = when {
            caps.contains("WPA3") || caps.contains("SAE") -> "WPA3"
            caps.contains("WPA2") || caps.contains("RSN") -> "WPA2"
            caps.contains("WPA") -> "WPA (antigo)"
            caps.contains("WEP") -> "WEP (inseguro)"
            else -> "Aberta"
        }
        val std = if (Build.VERSION.SDK_INT >= 30) NetUtils.standardName(r.wifiStandard) else "-"
        return Ap(
            ssid = ssid.ifBlank { "(rede oculta)" }, bssid = r.BSSID ?: "", rssi = r.level, freq = r.frequency,
            channel = NetUtils.freqToChannel(r.frequency), band = NetUtils.band(r.frequency), widthMhz = width,
            security = sec, standard = std, connected = r.BSSID != null && r.BSSID == curBssid, caps = caps
        )
    }

    /** Pontuação de congestionamento por canal (ponderada pelo sinal e sobreposição). */
    fun advise(aps: List<Ap>, band: String): ChannelAdvice {
        val inBand = aps.filter { it.band == band }
        val mine = inBand.firstOrNull { it.connected }
        val candidates = if (band == "2.4 GHz") listOf(1, 6, 11) else listOf(36, 40, 44, 48, 149, 153, 157, 161)
        val load = mutableMapOf<Int, Int>()
        for (ch in candidates) {
            var score = 0
            for (ap in inBand) {
                if (ap.connected) continue
                val weight = (ap.rssi + 100).coerceAtLeast(1)
                val overlap = if (band == "2.4 GHz") {
                    val d = kotlin.math.abs(ap.channel - ch); if (d >= 5) 0.0 else (5 - d) / 5.0
                } else {
                    val half = ap.widthMhz / 10 // canais de 5 MHz cobertos de cada lado
                    if (kotlin.math.abs(ap.channel - ch) * 5 < ap.widthMhz / 2 + 10 || kotlin.math.abs(ap.channel - ch) <= half / 2) 1.0 else 0.0
                }
                score += (weight * overlap).toInt()
            }
            load[ch] = score
        }
        val best = load.minByOrNull { it.value }?.key ?: candidates.first()
        val text = buildString {
            append("${inBand.size} redes em $band. ")
            if (mine != null) {
                val curLoad = load[mine.channel]
                if (curLoad != null && best != mine.channel && curLoad > (load[best] ?: 0) * 1.5 + 20)
                    append("Sua rede está no canal ${mine.channel}, que está congestionado. Mude para o canal $best no roteador.")
                else if (curLoad == null && band == "2.4 GHz")
                    append("Sua rede está no canal ${mine.channel}, que sobrepõe canais vizinhos. Use 1, 6 ou 11 (melhor agora: $best).")
                else append("Seu canal ${mine.channel} está adequado.")
            } else append("Canal recomendado: $best.")
        }
        return ChannelAdvice(band, mine?.channel, best, load, text)
    }
}
