package com.fninfohouse.rede.net

import android.annotation.SuppressLint
import android.content.Context
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fninfohouse.rede.ai.Prefs
import com.fninfohouse.rede.report.ReportInfo
import com.fninfohouse.rede.report.ReportPdf
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume

/** Posição atual (pede uma leitura nova ao GPS/rede; usa a última conhecida se demorar). */
@SuppressLint("MissingPermission")
suspend fun currentLocation(ctx: Context, timeoutMs: Long = 12_000): Location? {
    val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
    val fresh = if (Build.VERSION.SDK_INT >= 30) withTimeoutOrNull(timeoutMs) {
        val prov = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).firstOrNull { try { lm.isProviderEnabled(it) } catch (_: Exception) { false } }
            ?: return@withTimeoutOrNull null
        suspendCancellableCoroutine<Location?> { c ->
            try { lm.getCurrentLocation(prov, null, ctx.mainExecutor) { l -> if (c.isActive) c.resume(l) } }
            catch (_: Exception) { if (c.isActive) c.resume(null) }
        }
    } else null
    return fresh ?: lastLocation(ctx)
}

/** Endereço (rua, número, bairro, cidade) a partir do GPS. */
@Suppress("DEPRECATION")
suspend fun addressOf(ctx: Context, l: Location): String = withContext(Dispatchers.IO) {
    try {
        val a = Geocoder(ctx, Locale("pt", "BR")).getFromLocation(l.latitude, l.longitude, 1)?.firstOrNull() ?: return@withContext ""
        listOfNotNull(
            listOfNotNull(a.thoroughfare, a.subThoroughfare).joinToString(", ").ifBlank { null },
            a.subLocality, a.locality ?: a.subAdminArea
        ).distinct().joinToString(" – ").ifBlank { a.getAddressLine(0) ?: "" }
    } catch (_: Exception) { "" }
}

/** Nome da rede sem o sufixo de faixa ("Casa_5G" → "casa"), para juntar as duas faixas no mesmo local. */
fun ssidRoot(s: String) = s.lowercase().trim().replace(Regex("[-_ ]?(5g|5ghz|5\\.0|2g|2\\.4|2\\.4g|2\\.4ghz|2ghz)$"), "")

/** Escolhe/cria o local sozinho pela rede Wi-Fi e pelo GPS, e preenche o endereço. */
object SiteAuto {
    @Volatile private var lastKey: String? = null

    suspend fun check(ctx: Context): Boolean {
        val w = NetUtils.wifiNow(ctx) ?: return false
        val ssid = w.ssid.takeIf { !it.startsWith("(") } ?: return false
        val gw = NetUtils.lanLink(ctx)?.gateway
        val key = "$ssid|$gw"
        if (key == lastKey && Sites.active != null) return false
        val loc = currentLocation(ctx)
        val h = Sites.Here(ssid, gw, loc?.latitude, loc?.longitude)
        val a = Sites.active
        var created = false
        val target = when {
            a != null && (ssid in a.ssids || a.ssids.any { ssidRoot(it) == ssidRoot(ssid) }) -> a
            else -> Sites.list().firstOrNull { s -> ssid in s.ssids || s.ssids.any { ssidRoot(it) == ssidRoot(ssid) } }
                ?: loc?.let { l -> Sites.list().firstOrNull { s -> (s.distanceTo(l.latitude, l.longitude) ?: 9e9f) < 120f } }
        }
        val site = target ?: run { created = true; Sites.create(ssid, "", ssid, gw, loc?.latitude, loc?.longitude) }
        if (Sites.active?.id != site.id) Sites.activate(site)
        Sites.learn(h)
        if (site.address.isBlank() && loc != null) {
            val addr = addressOf(ctx, loc)
            if (addr.isNotBlank()) { site.address = addr; if (site.lat == null) { site.lat = loc.latitude; site.lon = loc.longitude }; Sites.save(site) }
        }
        lastKey = key
        return created
    }
}

/** Testes gerais automáticos: diagnóstico, Wi-Fi, dispositivos e velocidade + relatório. */
object AutoSuite {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    var running by mutableStateOf(false)
    var step by mutableStateOf("")
    var progress by mutableFloatStateOf(0f)
    var lastReport by mutableStateOf<File?>(null)
    var lastDone by mutableStateOf("")

    fun enabled(ctx: Context) = Prefs.get(ctx, "auto_tests", "1") == "1"

    private fun lastRun(): Long = Sites.active?.let { s -> Sites.read(s, "runs")?.let { try { JSONArray(it).let { a -> if (a.length() == 0) 0L else a.getJSONObject(a.length() - 1).optLong("t") } } catch (_: Exception) { 0L } } } ?: 0L

    /** Roda se estiver no Wi-Fi e não houve teste automático neste local nos últimos 30 min. */
    fun maybeStart(ctx: Context) {
        if (!enabled(ctx) || running || NetUtils.wifiNow(ctx) == null) return
        if (System.currentTimeMillis() - lastRun() < 30 * 60_000) return
        start(ctx)
    }

    fun cancel() { job?.cancel(); running = false; step = "Cancelado" }

    fun start(ctx: Context) {
        if (running) return
        running = true; progress = 0f; lastDone = ""
        val app = ctx.applicationContext
        job = scope.launch {
            try { run(app) } catch (_: CancellationException) { } catch (e: Exception) { step = "Erro: ${e.message}" }
            running = false
        }
    }

    private suspend fun run(ctx: Context) {
        Sites.ensure()
        step = "1/4 Diagnóstico"; progress = 0.05f
        val diag = Diagnostics.run(ctx) { step = "1/4 Diagnóstico: $it" }

        step = "2/4 Redes Wi-Fi"; progress = 0.25f
        WifiScan.scan(ctx).first.takeIf { it.isNotEmpty() }?.let { Session.lastAps = it }

        step = "3/4 Dispositivos"; progress = 0.35f
        val devs = Discovery.scan(ctx, onProgress = { d, t, p -> step = "3/4 $p"; progress = 0.35f + 0.3f * (if (t == 0) 0f else d.toFloat() / t) }, onDevice = { })
        if (devs.isNotEmpty()) Session.lastDevices = devs

        step = "4/4 Velocidade"; progress = 0.7f
        val link = NetUtils.allLinks(ctx).firstOrNull { it.transport == "Wi-Fi" } ?: NetUtils.activeLink(ctx)
        val net = link?.network
        val prov = SpeedTest.provider(net)
        val (p, j) = SpeedTest.latency(net, 8)
        step = "4/4 Velocidade: download"; progress = 0.75f
        val dEnd = System.nanoTime() + 8_000_000_000L
        val pd = coroutineScope { val a = async { SpeedTest.latencyUntil(net, dEnd) }; val d = SpeedTest.download(net, 8) { }; Pair(d, a.await()) }
        step = "4/4 Velocidade: upload"; progress = 0.87f
        val uEnd = System.nanoTime() + 6_000_000_000L
        val pu = coroutineScope { val a = async { SpeedTest.latencyUntil(net, uEnd) }; val u = SpeedTest.upload(net, 6) { }; Pair(u, a.await()) }
        val sr = SpeedResult(p, j, pd.first, pu.first, link?.transport ?: "Wi-Fi", prov?.isp ?: "", prov?.server ?: "", prov?.city ?: "", pd.second, pu.second)
        Session.lastSpeed = sr; History.addSpeed(ctx, sr)

        // histórico de testes do local
        val w = NetUtils.wifiNow(ctx)
        RunHistory.add(JSONObject().put("t", System.currentTimeMillis()).put("ssid", w?.ssid).put("band", w?.band).put("rssi", w?.rssi)
            .put("diag", diag.summary).put("bad", diag.findings.count { it.sev == Sev.BAD }).put("warn", diag.findings.count { it.sev == Sev.WARN })
            .put("down", sr.downMbps).put("up", sr.upMbps).put("ping", sr.pingMs).put("isp", sr.isp).put("devs", devs.size))

        step = "Gerando relatório..."; progress = 0.95f
        val site = Sites.ensure()
        lastReport = withContext(Dispatchers.IO) {
            try {
                ReportPdf.build(ctx, ReportInfo(site.name, site.address, Prefs.tech(ctx), "Relatório gerado automaticamente ao conectar na rede.",
                    Prefs.company(ctx), Prefs.phone(ctx)), auto = true)
            } catch (_: Exception) { null }
        }
        progress = 1f
        lastDone = "Testes concluídos às " + java.text.SimpleDateFormat("HH:mm", Locale("pt", "BR")).format(java.util.Date()) +
            " • ${diag.summary} • ${"%.0f".format(sr.downMbps)}↓ ${"%.0f".format(sr.upMbps)}↑ Mbps"
        step = ""
    }
}

/** Histórico de todos os testes feitos num local (para relatórios futuros). */
object RunHistory {
    fun all(): List<JSONObject> = Sites.active?.let { s ->
        try { val a = JSONArray(Sites.read(s, "runs") ?: "[]"); (0 until a.length()).map { a.getJSONObject(it) } } catch (_: Exception) { emptyList() }
    } ?: emptyList()

    fun add(o: JSONObject) {
        val a = JSONArray(); (all().takeLast(199) + o).forEach { a.put(it) }
        Sites.write("runs", a.toString())
    }
}
