package com.fninfohouse.rede.net

import android.content.Context
import android.location.Location
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Um local de atendimento. Todas as análises ficam guardadas dentro dele. */
data class Site(
    val id: String,
    var name: String,
    var address: String = "",
    val created: Long = System.currentTimeMillis(),
    var updated: Long = System.currentTimeMillis(),
    var lat: Double? = null,
    var lon: Double? = null,
    var gateway: String = "",
    var ssids: MutableSet<String> = mutableSetOf()
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("address", address).put("created", created)
        .put("updated", updated).put("lat", lat ?: JSONObject.NULL).put("lon", lon ?: JSONObject.NULL).put("gw", gateway)
        .put("ssids", JSONArray(ssids.toList()))

    fun dateText(): String = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(Date(created))

    fun distanceTo(lat2: Double, lon2: Double): Float? {
        val a = lat ?: return null; val b = lon ?: return null
        val r = FloatArray(1); Location.distanceBetween(a, b, lat2, lon2, r); return r[0]
    }

    companion object {
        fun fromJson(j: JSONObject) = Site(
            j.getString("id"), j.optString("name"), j.optString("address"), j.optLong("created"), j.optLong("updated"),
            if (j.isNull("lat")) null else j.optDouble("lat"), if (j.isNull("lon")) null else j.optDouble("lon"),
            j.optString("gw"), j.optJSONArray("ssids")?.let { a -> (0 until a.length()).map { a.getString(it) }.toMutableSet() } ?: mutableSetOf()
        )
    }
}

object Sites {
    lateinit var app: Context
    var active by mutableStateOf<Site?>(null)
        private set
    var version by mutableIntStateOf(0)

    private fun root() = File(app.filesDir, "sites").apply { mkdirs() }
    fun dir(s: Site) = File(root(), s.id).apply { mkdirs() }
    fun activeDir(): File = dir(ensure())

    fun init(ctx: Context) {
        app = ctx.applicationContext
        val id = app.getSharedPreferences("fnrede", Context.MODE_PRIVATE).getString("active_site", null)
        list().firstOrNull { it.id == id }?.let { activate(it) }
    }

    fun list(): List<Site> = (root().listFiles() ?: emptyArray()).mapNotNull { d ->
        try { Site.fromJson(JSONObject(File(d, "site.json").readText())) } catch (_: Exception) { null }
    }.sortedByDescending { it.updated }

    fun save(s: Site) {
        s.updated = System.currentTimeMillis()
        File(dir(s), "site.json").writeText(s.toJson().toString())
        if (active?.id == s.id) active = s.copy()
        version++
    }

    fun create(name: String, address: String = "", ssid: String? = null, gateway: String? = null, lat: Double? = null, lon: Double? = null): Site {
        val s = Site("s" + System.currentTimeMillis(), name.ifBlank { "Local " + SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR")).format(Date()) },
            address, lat = lat, lon = lon, gateway = gateway ?: "", ssids = listOfNotNull(ssid).filter { it.isNotBlank() && !it.startsWith("(") }.toMutableSet())
        save(s); activate(s)
        return s
    }

    /** Troca o local ativo e carrega as análises dele (as do local anterior ficam salvas). */
    fun activate(s: Site) {
        active = s
        app.getSharedPreferences("fnrede", Context.MODE_PRIVATE).edit().putString("active_site", s.id).apply()
        Session.loadFrom(s)
        MonitorStore.load()
        version++
    }

    fun delete(s: Site) {
        dir(s).deleteRecursively()
        if (active?.id == s.id) { active = null; Session.clearMemory() }
        version++
    }

    /** Garante que existe um local ativo (cria um automaticamente na primeira análise). */
    fun ensure(): Site = active ?: run {
        val w = NetUtils.wifiNow(app)
        val loc = try { lastLocation(app) } catch (_: Exception) { null }
        create(w?.ssid?.takeIf { !it.startsWith("(") }?.let { "Rede $it" } ?: "", "", w?.ssid, NetUtils.lanLink(app)?.gateway, loc?.latitude, loc?.longitude)
    }

    fun write(key: String, text: String) {
        try {
            val s = ensure()
            File(dir(s), "$key.json").writeText(text)
            s.updated = System.currentTimeMillis()
            File(dir(s), "site.json").writeText(s.toJson().toString())
        } catch (_: Exception) { }
    }

    fun read(s: Site, key: String): String? = try { File(dir(s), "$key.json").takeIf { it.exists() }?.readText() } catch (_: Exception) { null }

    /** Resumo do que já foi medido num local. */
    fun summary(s: Site): String {
        val d = dir(s)
        val parts = mutableListOf<String>()
        if (File(d, "diag.json").exists()) parts += "diagnóstico"
        if (File(d, "speeds.json").exists()) parts += "velocidade"
        if (File(d, "devices.json").exists()) parts += "dispositivos"
        if (File(d, "aps.json").exists()) parts += "Wi-Fi"
        File(d, "walks").listFiles()?.size?.takeIf { it > 0 }?.let { parts += "$it análise(s) de cobertura" }
        File(d, "reports").listFiles()?.size?.takeIf { it > 0 }?.let { parts += "$it relatório(s)" }
        return parts.joinToString(" • ").ifBlank { "sem análises ainda" }
    }

    // ---------- detecção de mudança de local ----------
    data class Here(val ssid: String?, val gateway: String?, val lat: Double?, val lon: Double?)

    fun here(ctx: Context): Here {
        val w = NetUtils.wifiNow(ctx)
        val loc = try { lastLocation(ctx)?.takeIf { System.currentTimeMillis() - it.time < 15 * 60_000 } } catch (_: Exception) { null }
        return Here(w?.ssid?.takeIf { !it.startsWith("(") }, NetUtils.lanLink(ctx)?.gateway, loc?.latitude, loc?.longitude)
    }

    fun matches(s: Site, h: Here): Boolean {
        if (h.lat != null && h.lon != null) s.distanceTo(h.lat, h.lon)?.let { return it < 350f }
        if (h.ssid != null) return h.ssid in s.ssids
        return h.gateway == null || h.gateway == s.gateway
    }

    /** Local salvo que combina com o lugar atual (para voltar a um cliente já atendido). */
    fun findMatch(h: Here): Site? = list().firstOrNull { matches(it, h) && (it.ssids.isNotEmpty() || it.lat != null) }

    /** Aprende a rede/posição atual como parte do local ativo. */
    fun learn(h: Here) {
        val s = active ?: return
        var changed = false
        h.ssid?.let { if (s.ssids.add(it)) changed = true }
        if (s.lat == null && h.lat != null) { s.lat = h.lat; s.lon = h.lon; changed = true }
        if (s.gateway.isBlank() && h.gateway != null) { s.gateway = h.gateway; changed = true }
        if (changed) save(s)
    }
}

/** Conversões para salvar as análises em JSON. */
object Ser {
    fun diag(d: DiagReport) = JSONObject().put("summary", d.summary).put("f", JSONArray(d.findings.map {
        JSONObject().put("s", it.sev.name).put("t", it.title).put("d", it.detail).put("x", it.fix)
    })).toString()

    fun diag(s: String): DiagReport? = try {
        val j = JSONObject(s); val a = j.getJSONArray("f")
        DiagReport((0 until a.length()).map { val o = a.getJSONObject(it); Finding(Sev.valueOf(o.getString("s")), o.optString("t"), o.optString("d"), o.optString("x")) }, j.optString("summary"))
    } catch (_: Exception) { null }

    fun speed(r: SpeedResult) = JSONObject().put("p", r.pingMs).put("j", r.jitterMs).put("d", r.downMbps).put("u", r.upMbps).put("via", r.via)
        .put("isp", r.isp).put("srv", r.server).put("loc", r.location).put("pd", r.pingDown).put("pu", r.pingUp).toString()

    fun speed(s: String): SpeedResult? = try {
        val j = JSONObject(s)
        SpeedResult(j.optDouble("p"), j.optDouble("j"), j.optDouble("d"), j.optDouble("u"), j.optString("via"), j.optString("isp"), j.optString("srv"), j.optString("loc"), j.optDouble("pd"), j.optDouble("pu"))
    } catch (_: Exception) { null }

    private fun <T> arr(s: String, f: (JSONObject) -> T): List<T> = try { val a = JSONArray(s); (0 until a.length()).map { f(a.getJSONObject(it)) } } catch (_: Exception) { emptyList() }
    private fun ints(a: JSONArray?) = a?.let { x -> (0 until x.length()).map { x.getInt(it) } } ?: emptyList()
    private fun strs(a: JSONArray?) = a?.let { x -> (0 until x.length()).map { x.getString(it) } } ?: emptyList()
    private fun JSONObject.s(k: String) = if (isNull(k) || !has(k)) null else optString(k)

    fun devices(l: List<Device>) = JSONArray(l.map { d ->
        JSONObject().put("ip", d.ip).put("host", d.hostname).put("name", d.name).put("vendor", d.vendor).put("model", d.model)
            .put("type", d.type.name).put("ports", JSONArray(d.openPorts.toList())).put("svc", JSONArray(d.services.toList()))
            .put("title", d.httpTitle).put("server", d.httpServer).put("gw", d.isGateway).put("self", d.isSelf).put("mac", d.mac)
            .put("serial", d.serial).put("fw", d.firmware).put("note", d.note).put("other", d.otherSubnet).put("hp", d.httpPort)
    }).toString()

    fun devices(s: String): List<Device> = arr(s) { o ->
        Device(o.getString("ip"), o.s("host"), o.s("name"), o.s("vendor"), o.s("model"),
            try { DevType.valueOf(o.optString("type")) } catch (_: Exception) { DevType.UNKNOWN },
            ints(o.optJSONArray("ports")).toSortedSet(), strs(o.optJSONArray("svc")).toSortedSet(), o.s("title"), o.s("server"),
            o.optBoolean("gw"), o.optBoolean("self"), o.s("mac"), o.s("serial"), o.s("fw"), o.s("note"), o.optBoolean("other"),
            if (o.has("hp") && !o.isNull("hp")) o.optInt("hp") else null)
    }

    fun aps(l: List<Ap>) = JSONArray(l.map { a ->
        JSONObject().put("ssid", a.ssid).put("bssid", a.bssid).put("rssi", a.rssi).put("f", a.freq).put("ch", a.channel).put("band", a.band)
            .put("w", a.widthMhz).put("sec", a.security).put("std", a.standard).put("c", a.connected).put("caps", a.caps)
    }).toString()

    fun aps(s: String): List<Ap> = arr(s) { o ->
        Ap(o.optString("ssid"), o.optString("bssid"), o.optInt("rssi"), o.optInt("f"), o.optInt("ch"), o.optString("band"), o.optInt("w"),
            o.optString("sec"), o.optString("std"), o.optBoolean("c"), o.optString("caps"))
    }

    fun ports(p: Pair<String, List<PortInfo>>) = JSONObject().put("host", p.first).put("ports", JSONArray(p.second.map { it.port })).toString()
    fun ports(s: String): Pair<String, List<PortInfo>>? = try {
        val j = JSONObject(s); Pair(j.getString("host"), ints(j.optJSONArray("ports")).map { PortScanner.info(it) })
    } catch (_: Exception) { null }

    fun bands(l: List<BandResult>) = JSONArray(l.map { b ->
        JSONObject().put("band", b.band).put("ssid", b.ssid).put("bssid", b.bssid).put("ch", b.channel).put("rssi", b.rssi).put("link", b.linkMbps)
            .put("gw", b.gwMs).put("loss", b.lossPct).put("down", b.downMbps).put("err", b.error).put("up", b.upMbps).put("ping", b.pingMs)
    }).toString()

    fun bands(s: String): List<BandResult> = arr(s) { o ->
        fun i(k: String) = if (o.has(k) && !o.isNull(k)) o.optInt(k) else null
        fun d(k: String) = if (o.has(k) && !o.isNull(k)) o.optDouble(k) else null
        BandResult(o.optString("band"), o.optString("ssid"), o.optString("bssid"), o.optInt("ch"), i("rssi"), i("link"), d("gw"), i("loss"), d("down"), o.s("err"), d("up"), d("ping"))
    }
}

/** Salva o monitor de quedas junto com o local. */
object MonitorStore {
    fun save() {
        val j = JSONObject().put("started", MonitorState.startedAt).put("interval", MonitorState.intervalSec)
            .put("targets", JSONArray(MonitorState.targets.map { t ->
                JSONObject().put("ip", t.ip).put("name", t.name).put("port", t.port ?: JSONObject.NULL).put("checks", t.checks)
                    .put("fails", t.fails).put("drops", t.drops).put("max", t.maxRtt)
            }))
            .put("events", JSONArray(MonitorState.events.map { e -> JSONObject().put("ip", e.ip).put("name", e.name).put("s", e.start).put("e", e.end ?: JSONObject.NULL) }))
        Sites.write("monitor", j.toString())
    }

    fun load() {
        if (MonitorState.running) return
        MonitorState.targets.clear(); MonitorState.events.clear(); MonitorState.startedAt = 0
        val s = Sites.active?.let { Sites.read(it, "monitor") } ?: return
        try {
            val j = JSONObject(s)
            MonitorState.startedAt = j.optLong("started")
            val t = j.optJSONArray("targets") ?: JSONArray()
            for (i in 0 until t.length()) {
                val o = t.getJSONObject(i)
                MonitorState.targets += MonTarget(o.getString("ip"), o.optString("name"), if (o.isNull("port")) null else o.optInt("port")).apply {
                    checks = o.optInt("checks"); fails = o.optInt("fails"); drops = o.optInt("drops"); maxRtt = o.optLong("max")
                }
            }
            val e = j.optJSONArray("events") ?: JSONArray()
            for (i in 0 until e.length()) {
                val o = e.getJSONObject(i)
                MonitorState.events += MonEvent(o.getString("ip"), o.optString("name"), o.getLong("s"), if (o.isNull("e")) null else o.optLong("e"))
            }
        } catch (_: Exception) { }
    }
}

@android.annotation.SuppressLint("MissingPermission")
fun lastLocation(ctx: Context): Location? {
    val lm = ctx.getSystemService(android.location.LocationManager::class.java) ?: return null
    return listOf(android.location.LocationManager.GPS_PROVIDER, android.location.LocationManager.NETWORK_PROVIDER, android.location.LocationManager.PASSIVE_PROVIDER)
        .mapNotNull { try { lm.getLastKnownLocation(it) } catch (_: Exception) { null } }
        .maxByOrNull { it.time }
}
