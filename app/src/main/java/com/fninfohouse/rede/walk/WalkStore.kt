package com.fninfohouse.rede.walk

import com.fninfohouse.rede.net.Session
import com.fninfohouse.rede.net.Sites
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Salva cada Análise de Cobertura Wi-Fi (pontos + fotos) dentro do local ativo. */
object WalkStore {

    fun dirFor(d: WalkData): File = (d.dir ?: File(Sites.activeDir(), "walks/${d.id}")).apply { mkdirs(); d.dir = this }

    fun save(d: WalkData) {
        if (d.points.size < 2) return
        try {
            val dir = dirFor(d)
            val j = JSONObject().put("id", d.id).put("ssid", d.ssid).put("band", d.band).put("dist", d.distance.toDouble()).put("start", d.startedAt)
                .put("pts", JSONArray(d.points.toList().map { p ->
                    JSONArray(listOf(p.x.toDouble(), p.y.toDouble(), p.rssi, p.t, p.q, p.rtt ?: -1, p.link))
                }))
                .put("snaps", JSONArray(d.snaps.toList().map { s ->
                    JSONObject().put("x", s.x.toDouble()).put("y", s.y.toDouble()).put("r", s.rssi).put("q", s.q)
                        .put("f", File(s.file).name).put("l", s.label ?: JSONObject.NULL)
                }))
            val tmp = File(dir, "walk.json.tmp"); tmp.writeText(j.toString()); tmp.renameTo(File(dir, "walk.json"))
            // atualiza a lista do local
            Session.walks = (Session.walks.filter { it.id != d.id } + d).sortedBy { it.startedAt }
        } catch (_: Exception) { }
    }

    fun loadAll(siteDir: File): List<WalkData> =
        (File(siteDir, "walks").listFiles() ?: emptyArray()).mapNotNull { load(it) }.sortedBy { it.startedAt }

    private fun load(dir: File): WalkData? = try {
        val j = JSONObject(File(dir, "walk.json").readText())
        WalkData(j.getString("id")).apply {
            this.dir = dir
            ssid = j.optString("ssid"); band = j.optString("band"); distance = j.optDouble("dist").toFloat(); startedAt = j.optLong("start")
            val pts = j.getJSONArray("pts")
            for (i in 0 until pts.length()) {
                val a = pts.getJSONArray(i)
                points += WalkPoint(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getInt(2), a.getLong(3), a.getInt(4),
                    a.getLong(5).takeIf { it >= 0 }, a.getInt(6))
            }
            val sn = j.optJSONArray("snaps") ?: JSONArray()
            for (i in 0 until sn.length()) {
                val o = sn.getJSONObject(i)
                snaps += Snap(o.getDouble("x").toFloat(), o.getDouble("y").toFloat(), o.getInt("r"), o.getInt("q"),
                    o.optString("f").let { if (it.isBlank()) "" else File(dir, it).absolutePath }, if (o.isNull("l")) null else o.optString("l"))
            }
        }
    } catch (_: Exception) { null }

    fun delete(d: WalkData) {
        d.dir?.deleteRecursively()
        Session.walks = Session.walks.filter { it.id != d.id }
    }
}
