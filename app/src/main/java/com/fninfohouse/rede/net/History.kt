package com.fninfohouse.rede.net

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SpeedEntry(val time: Long, val via: String, val ssid: String, val down: Double, val up: Double, val ping: Double, val jitter: Double, val isp: String = "") {
    fun dateText(): String = SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR")).format(Date(time))
}

/** Histórico das medições de velocidade (últimas 50). */
object History {
    private const val KEY = "speed_history"

    fun speeds(ctx: Context): List<SpeedEntry> {
        val raw = ctx.getSharedPreferences("fnrede", Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                SpeedEntry(o.getLong("t"), o.optString("via"), o.optString("ssid"), o.optDouble("d"), o.optDouble("u"), o.optDouble("p"), o.optDouble("j"), o.optString("isp"))
            }.sortedByDescending { it.time }
        } catch (_: Exception) { emptyList() }
    }

    fun addSpeed(ctx: Context, r: SpeedResult) {
        val ssid = if (r.via == "Wi-Fi") NetUtils.wifiNow(ctx)?.let { "${it.ssid} ${it.band}" } ?: "" else ""
        val list = (listOf(SpeedEntry(System.currentTimeMillis(), r.via, ssid, r.downMbps, r.upMbps, r.pingMs, r.jitterMs, r.isp)) + speeds(ctx)).take(50)
        val a = JSONArray()
        list.forEach { e -> a.put(JSONObject().put("t", e.time).put("via", e.via).put("ssid", e.ssid).put("d", e.down).put("u", e.up).put("p", e.ping).put("j", e.jitter).put("isp", e.isp)) }
        ctx.getSharedPreferences("fnrede", Context.MODE_PRIVATE).edit().putString(KEY, a.toString()).apply()
    }

    fun clear(ctx: Context) = ctx.getSharedPreferences("fnrede", Context.MODE_PRIVATE).edit().remove(KEY).apply()
}
