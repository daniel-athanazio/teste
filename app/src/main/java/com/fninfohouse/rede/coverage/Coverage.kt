package com.fninfohouse.rede.coverage

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.telephony.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.fninfohouse.rede.MainActivity
import com.fninfohouse.rede.net.NetUtils
import org.json.JSONObject
import java.io.File

/**
 * Uma medição com local. kind: cell, wifi ou speed.
 * level 0..4 (barras), tech: 5G, LTE, 3G, 2G, Nenhum, Wi-Fi.
 */
data class Meas(
    val t: Long, val lat: Double, val lon: Double, val acc: Float,
    val kind: String, val op: String, val tech: String, val dbm: Int, val level: Int,
    val down: Double = 0.0, val up: Double = 0.0, val ping: Double = 0.0
) {
    fun toJson(): String = JSONObject().put("t", t).put("la", lat).put("lo", lon).put("a", acc.toDouble()).put("k", kind)
        .put("op", op).put("te", tech).put("db", dbm).put("lv", level).put("d", down).put("u", up).put("p", ping).toString()

    companion object {
        fun fromJson(s: String): Meas? = try {
            val j = JSONObject(s)
            Meas(j.getLong("t"), j.getDouble("la"), j.getDouble("lo"), j.optDouble("a", 0.0).toFloat(), j.getString("k"),
                j.optString("op"), j.optString("te"), j.optInt("db"), j.optInt("lv"), j.optDouble("d"), j.optDouble("u"), j.optDouble("p"))
        } catch (_: Exception) { null }
    }
}

data class CellNow(val op: String, val tech: String, val dbm: Int, val level: Int, val detail: String)

object CoverageStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "coverage.jsonl")
    @Volatile private var cache: MutableList<Meas>? = null
    var version by mutableIntStateOf(0)

    fun all(ctx: Context): List<Meas> = synchronized(this) {
        cache ?: (try { file(ctx).readLines().mapNotNull { Meas.fromJson(it) } } catch (_: Exception) { emptyList() }).toMutableList().also { cache = it }
    }

    fun add(ctx: Context, m: Meas) = synchronized(this) {
        all(ctx); cache!!.add(m)
        try { file(ctx).appendText(m.toJson() + "\n") } catch (_: Exception) { }
        version++
    }

    fun clear(ctx: Context) = synchronized(this) { file(ctx).delete(); cache = mutableListOf(); version++ }
}

object CellReader {
    @SuppressLint("MissingPermission")
    fun now(ctx: Context): CellNow? {
        val tm = ctx.getSystemService(TelephonyManager::class.java) ?: return null
        val op = tm.networkOperatorName?.takeIf { it.isNotBlank() } ?: tm.simOperatorName ?: "?"
        val cells = try { tm.allCellInfo } catch (_: Exception) { null } ?: emptyList()
        val reg = cells.firstOrNull { it.isRegistered }
        // 5G NSA aparece como LTE + sinal NR
        val nr = if (Build.VERSION.SDK_INT >= 29) try { tm.signalStrength?.getCellSignalStrengths(CellSignalStrengthNr::class.java)?.firstOrNull() } catch (_: Exception) { null } else null
        if (reg == null) {
            return if (tm.simState == TelephonyManager.SIM_STATE_READY) CellNow(op, "Nenhum", -140, 0, "Sem sinal de celular") else null
        }
        return when {
            Build.VERSION.SDK_INT >= 29 && reg is CellInfoNr -> {
                val s = reg.cellSignalStrength as CellSignalStrengthNr
                CellNow(op, "5G", s.ssRsrp.takeIf { it != Int.MAX_VALUE } ?: s.dbm, s.level, "5G SA • RSRP ${s.ssRsrp} • SINR ${s.ssSinr}")
            }
            reg is CellInfoLte -> {
                val s = reg.cellSignalStrength
                val tech = if (nr != null && nr.dbm != Int.MAX_VALUE) "5G" else "LTE"
                val snr = if (s.rssnr != Int.MAX_VALUE) " • SNR ${s.rssnr / 10.0}" else ""
                val band = if (Build.VERSION.SDK_INT >= 30) reg.cellIdentity.bands.firstOrNull()?.let { " • banda $it" } ?: "" else ""
                CellNow(op, tech, s.rsrp.takeIf { it != Int.MAX_VALUE } ?: s.dbm, s.level,
                    (if (tech == "5G") "5G NSA (âncora 4G) • " else "4G • ") + "RSRP ${s.rsrp} • RSRQ ${s.rsrq}$snr$band")
            }
            reg is CellInfoWcdma -> CellNow(op, "3G", reg.cellSignalStrength.dbm, reg.cellSignalStrength.level, "3G WCDMA • ${reg.cellSignalStrength.dbm} dBm")
            reg is CellInfoGsm -> CellNow(op, "2G", reg.cellSignalStrength.dbm, reg.cellSignalStrength.level, "2G GSM • ${reg.cellSignalStrength.dbm} dBm")
            else -> CellNow(op, "Outro", -120, 1, reg.javaClass.simpleName)
        }
    }

    fun wifiLevel(rssi: Int) = when { rssi >= -55 -> 4; rssi >= -65 -> 3; rssi >= -72 -> 2; rssi >= -80 -> 1; else -> 0 }
}

@SuppressLint("MissingPermission")
fun lastLocation(ctx: Context): Location? {
    val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
    return listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        .mapNotNull { try { lm.getLastKnownLocation(it) } catch (_: Exception) { null } }
        .maxByOrNull { it.time }
}

/** Grava a medição atual (celular + Wi-Fi) no ponto informado. */
fun recordHere(ctx: Context, loc: Location) {
    CellReader.now(ctx)?.let { c ->
        CoverageStore.add(ctx, Meas(System.currentTimeMillis(), loc.latitude, loc.longitude, loc.accuracy, "cell", c.op, c.tech, c.dbm, c.level))
    }
    NetUtils.wifiNow(ctx)?.let { w ->
        CoverageStore.add(ctx, Meas(System.currentTimeMillis(), loc.latitude, loc.longitude, loc.accuracy, "wifi", w.ssid, "Wi-Fi ${w.band}", w.rssi, CellReader.wifiLevel(w.rssi)))
    }
}

object CoverageState {
    var collecting by mutableStateOf(false)
    var points by mutableIntStateOf(0)
}

/** Coleta em segundo plano enquanto você anda/dirige. */
class CoverageService : Service(), LocationListener {
    private var lastSaved: Location? = null
    private var lastTime = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") { stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("cov", "Coleta de cobertura", NotificationManager.IMPORTANCE_LOW))
        ServiceCompat.startForeground(this, 2, notif(), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
        val lm = getSystemService(LocationManager::class.java)
        try { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 3000L, 8f, this, Looper.getMainLooper()) } catch (_: Exception) { }
        try { lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 15f, this, Looper.getMainLooper()) } catch (_: Exception) { }
        CoverageState.collecting = true
        return START_STICKY
    }

    private fun notif() = NotificationCompat.Builder(this, "cov")
        .setSmallIcon(android.R.drawable.ic_menu_mylocation)
        .setContentTitle("FN Rede – coletando cobertura")
        .setContentText("${CoverageState.points} ponto(s) gravados nesta coleta")
        .setOngoing(true).setOnlyAlertOnce(true)
        .setContentIntent(PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java).putExtra("open", "coverage"), PendingIntent.FLAG_IMMUTABLE))
        .addAction(0, "Parar", PendingIntent.getService(this, 3, Intent(this, CoverageService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE))
        .build()

    override fun onLocationChanged(loc: Location) {
        if (loc.accuracy > 60) return
        val prev = lastSaved
        val now = System.currentTimeMillis()
        if (prev != null && prev.distanceTo(loc) < 20 && now - lastTime < 30_000) return
        lastSaved = loc; lastTime = now
        recordHere(this, loc)
        CoverageState.points++
        try { getSystemService(NotificationManager::class.java).notify(2, notif()) } catch (_: Exception) { }
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    override fun onDestroy() {
        try { getSystemService(LocationManager::class.java).removeUpdates(this) } catch (_: Exception) { }
        CoverageState.collecting = false
        super.onDestroy()
    }

    companion object {
        fun start(ctx: Context) { CoverageState.points = 0; ctx.startForegroundService(Intent(ctx, CoverageService::class.java)) }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, CoverageService::class.java)) }
    }
}
