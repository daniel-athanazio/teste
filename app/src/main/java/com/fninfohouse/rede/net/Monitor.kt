package com.fninfohouse.rede.net

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.fninfohouse.rede.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MonTarget(val ip: String, val name: String, val port: Int? = null) {
    var up by mutableStateOf<Boolean?>(null)
    var rtt by mutableStateOf<Long?>(null)
    var checks by mutableIntStateOf(0)
    var fails by mutableIntStateOf(0)
    var drops by mutableIntStateOf(0)
    var downSince: Long? = null
    var downTotalMs: Long = 0
    var consecutive = 0
    var maxRtt: Long = 0
    fun availability(): Double = if (checks == 0) 100.0 else (checks - fails) * 100.0 / checks
}

data class MonEvent(val ip: String, val name: String, val start: Long, var end: Long? = null) {
    fun durationText(now: Long = System.currentTimeMillis()): String {
        val s = ((end ?: now) - start) / 1000
        return if (s < 60) "${s}s" else "${s / 60}min ${s % 60}s"
    }
    fun timeText(): String = SimpleDateFormat("HH:mm:ss", Locale("pt", "BR")).format(Date(start))
}

/** Estado do monitor, compartilhado entre o serviço e a tela. */
object MonitorState {
    val targets = mutableStateListOf<MonTarget>()
    val events = mutableStateListOf<MonEvent>()
    var running by mutableStateOf(false)
    var startedAt by mutableStateOf(0L)
    var intervalSec by mutableIntStateOf(5)

    fun add(ip: String, name: String, port: Int? = null) {
        if (targets.none { it.ip == ip }) targets += MonTarget(ip, name, port)
    }

    fun summaryText(): String = buildString {
        if (startedAt == 0L) return@buildString
        val min = (System.currentTimeMillis() - startedAt) / 60000
        appendLine("Monitoramento por $min min (intervalo ${intervalSec}s):")
        targets.forEach { t -> appendLine("- ${t.name} ${t.ip}: disponibilidade ${"%.1f".format(t.availability())}%, ${t.drops} queda(s), pior resposta ${t.maxRtt} ms") }
        if (events.isNotEmpty()) {
            appendLine("Quedas:")
            events.forEach { e -> appendLine("- ${e.timeText()} ${e.name} ${e.ip} ficou fora ${e.durationText()}${if (e.end == null) " (ainda fora)" else ""}") }
        }
    }
}

class MonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var wake: PowerManager.WakeLock? = null
    private var saveTick = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        createChannels()
        val n = buildStatus("Monitorando ${MonitorState.targets.size} aparelho(s)")
        ServiceCompat.startForeground(this, 1, n,
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        wake = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fnrede:monitor").apply { acquire(4 * 60 * 60 * 1000L) }
        if (job == null) {
            MonitorState.running = true
            MonitorState.startedAt = System.currentTimeMillis()
            job = scope.launch { loop() }
        }
        return START_STICKY
    }

    private suspend fun check(t: MonTarget): Long? {
        val net = NetUtils.lanLink(this)?.network
        // ping ICMP primeiro; se o aparelho bloqueia ping, tenta portas TCP comuns
        val p = withContext(Dispatchers.IO) {
            try {
                val t0 = System.nanoTime()
                val pr = ProcessBuilder("/system/bin/ping", "-c", "1", "-W", "1", t.ip).redirectErrorStream(true).start()
                val out = pr.inputStream.bufferedReader().readText(); pr.waitFor()
                Regex("time=([0-9.]+)").find(out)?.groupValues?.get(1)?.toDouble()?.toLong()
                    ?: if (out.contains("bytes from")) (System.nanoTime() - t0) / 1_000_000 else null
            } catch (_: Exception) { null }
        }
        if (p != null) return p
        for (port in listOfNotNull(t.port, 80, 443, 554, 53, 8000).distinct()) {
            NetUtils.tcpRtt(t.ip, port, 900, net)?.let { return it }
        }
        return null
    }

    private suspend fun loop() {
        while (scope.isActive) {
            val list = MonitorState.targets.toList()
            list.map { t -> scope.async { t to check(t) } }.awaitAll().forEach { (t, r) ->
                withContext(Dispatchers.Main) { update(t, r) }
            }
            val down = MonitorState.targets.count { it.up == false }
            notifyStatus(if (down == 0) "Todos online • ${MonitorState.targets.size} aparelho(s) • ${MonitorState.events.size} queda(s)"
                else "$down FORA DO AR • ${MonitorState.events.size} queda(s) registradas")
            if (++saveTick % 6 == 0) withContext(Dispatchers.Main) { MonitorStore.save() }
            delay(MonitorState.intervalSec * 1000L)
        }
    }

    private fun update(t: MonTarget, r: Long?) {
        t.checks++
        val now = System.currentTimeMillis()
        if (r != null) {
            t.rtt = r; t.maxRtt = maxOf(t.maxRtt, r); t.consecutive = 0
            if (t.up == false) {
                t.downSince?.let { t.downTotalMs += now - it }
                t.downSince = null
                MonitorState.events.lastOrNull { it.ip == t.ip && it.end == null }?.end = now
                alert("${t.name} voltou", "${t.ip} voltou a responder.", false)
            }
            t.up = true
        } else {
            t.fails++; t.consecutive++; t.rtt = null
            if (t.consecutive == 3 && t.up != false) {
                t.up = false; t.drops++
                val start = now - 2L * MonitorState.intervalSec * 1000
                t.downSince = start
                MonitorState.events += MonEvent(t.ip, t.name, start)
                alert("${t.name} caiu!", "${t.ip} parou de responder às ${SimpleDateFormat("HH:mm:ss", Locale("pt", "BR")).format(Date(start))}", true)
            } else if (t.up == null && t.consecutive >= 3) t.up = false
        }
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("mon", "Monitor (status)", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel("alert", "Monitor (quedas)", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun openIntent(): PendingIntent = PendingIntent.getActivity(this, 0,
        Intent(this, MainActivity::class.java).putExtra("open", "monitor").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun buildStatus(text: String): Notification = NotificationCompat.Builder(this, "mon")
        .setSmallIcon(android.R.drawable.stat_sys_upload_done)
        .setContentTitle("FN Rede – monitor de quedas")
        .setContentText(text)
        .setOngoing(true).setOnlyAlertOnce(true)
        .setContentIntent(openIntent())
        .addAction(0, "Parar", PendingIntent.getService(this, 1, Intent(this, MonitorService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE))
        .build()

    private fun notifyStatus(text: String) {
        try { getSystemService(NotificationManager::class.java).notify(1, buildStatus(text)) } catch (_: Exception) { }
    }

    private fun alert(title: String, text: String, bad: Boolean) {
        try {
            val n = NotificationCompat.Builder(this, "alert")
                .setSmallIcon(if (bad) android.R.drawable.stat_notify_error else android.R.drawable.stat_sys_upload_done)
                .setContentTitle(title).setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true)
                .setContentIntent(openIntent()).build()
            getSystemService(NotificationManager::class.java).notify((System.currentTimeMillis() % 100000).toInt() + 10, n)
        } catch (_: Exception) { }
    }

    override fun onDestroy() {
        job?.cancel(); scope.cancel()
        MonitorState.running = false
        // fecha quedas em aberto para o relatório
        MonitorState.targets.forEach { t -> t.downSince?.let { t.downTotalMs += System.currentTimeMillis() - it } }
        try { wake?.release() } catch (_: Exception) { }
        MonitorStore.save()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "stop"
        fun start(ctx: Context) {
            val i = Intent(ctx, MonitorService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, MonitorService::class.java)) }
    }
}
