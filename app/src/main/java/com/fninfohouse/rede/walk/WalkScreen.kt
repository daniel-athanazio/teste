package com.fninfohouse.rede.walk

import android.graphics.BitmapFactory
import android.graphics.Paint
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.os.Build
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.fninfohouse.rede.ai.Prefs
import com.fninfohouse.rede.net.NetUtils
import com.fninfohouse.rede.net.Session
import com.fninfohouse.rede.net.cbFor
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.hypot

/** q = qualidade 0..100 (sinal + ping no roteador + taxa do link). */
data class WalkPoint(val x: Float, val y: Float, val rssi: Int, val t: Long, val q: Int = 100, val rtt: Long? = null, val link: Int = 0)
data class Snap(val x: Float, val y: Float, val rssi: Int, val q: Int, val file: String, val label: String? = null)

private fun lerpC(a: Color, b: Color, f: Float) = androidx.compose.ui.graphics.lerp(a, b, f.coerceIn(0f, 1f))
private val RED = Color(0xFFE53935); private val AMBER = Color(0xFFFFC107); private val GREEN = Color(0xFF43A047)

fun fracColor(f: Float): Color = if (f < 0.5f) lerpC(RED, AMBER, f / 0.5f) else lerpC(AMBER, GREEN, (f - 0.5f) / 0.5f)
fun rssiColor(rssi: Int): Color = fracColor(NetUtils.rssiFrac(rssi))
fun qualityColor(q: Int): Color = fracColor(q / 100f)

fun qualityLabel(q: Int) = when {
    q >= 80 -> "Ótima"; q >= 60 -> "Boa"; q >= 40 -> "Regular"; q >= 20 -> "Ruim"; else -> "Péssima / sem conexão"
}

/** Junta sinal, tempo de resposta do roteador, perda e taxa do link numa nota. */
fun quality(rssi: Int, rtt: Long?, recentLoss: Float, link: Int, is5g: Boolean): Int {
    val qR = NetUtils.rssiFrac(rssi)
    val qP = if (rtt == null) 0f else (1f - (rtt - 5f) / 250f).coerceIn(0f, 1f)
    val qL = if (link <= 0) qR else (link / if (is5g) 300f else 100f).coerceIn(0f, 1f)
    val base = 0.45f * qR + 0.35f * qP + 0.20f * qL
    return ((base * (1f - recentLoss * 0.8f)) * 100).toInt().coerceIn(0, 100)
}

class WalkData(val id: String = "w" + System.currentTimeMillis()) {
    var dir: java.io.File? = null
    val points = mutableStateListOf<WalkPoint>()
    val snaps = mutableStateListOf<Snap>()
    var distance by mutableFloatStateOf(0f)
    var ssid by mutableStateOf("")
    var band by mutableStateOf("")
    var startedAt = System.currentTimeMillis()
    fun best() = points.maxByOrNull { it.q }
    fun worst() = points.minByOrNull { it.q }
}

@Composable
fun WalkScreen(onBack: () -> Unit, onReport: () -> Unit) {
    var stage by remember { mutableStateOf("home") }
    var data by remember { mutableStateOf(WalkData()) }
    when (stage) {
        "home" -> WalkHome(onBack, onStart = { data = WalkData(); stage = "live" }, onOpen = { data = it; stage = "summary" })
        "live" -> WalkLive(data, onFinish = { WalkStore.save(data); stage = "summary" }, onBack = { stage = if (data.points.size > 1) "summary" else "home" })
        else -> WalkSummary(data, onNew = { data = WalkData(); stage = "live" }, onBack = { stage = "home" }, onReport = onReport)
    }
}

@Composable
private fun WalkLive(data: WalkData, onFinish: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var rssi by remember { mutableIntStateOf(NetUtils.wifiNow(ctx)?.rssi ?: -100) }
    var link by remember { mutableIntStateOf(NetUtils.wifiNow(ctx)?.txMbps ?: 0) }
    var rtt by remember { mutableStateOf<Long?>(null) }
    var q by remember { mutableIntStateOf(100) }
    var heading by remember { mutableFloatStateOf(0f) }
    var posX by remember { mutableFloatStateOf(0f) }
    var posY by remember { mutableFloatStateOf(0f) }
    var paused by remember { mutableStateOf(false) }
    var sound by remember { mutableStateOf(true) }
    var measuring by remember { mutableStateOf(false) }
    val imageCapture = remember {
        ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
    }
    val dir = remember(data.id) { WalkStore.dirFor(data) }
    var lastSnapDist by remember { mutableFloatStateOf(-10f) }
    var bestSnap by remember { mutableIntStateOf(-1) }
    var worstSnap by remember { mutableIntStateOf(101) }
    val tone = remember { try { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70) } catch (_: Exception) { null } }
    val lossWin = remember { ArrayDeque<Boolean>() }
    var cbRssi by remember { mutableIntStateOf(0) }
    var cbTime by remember { mutableLongStateOf(0L) }
    var autosave by remember { mutableIntStateOf(0) }

    fun snap(label: String? = null) {
        val f = File(dir, "p${data.snaps.size}_${System.currentTimeMillis()}.jpg")
        val px = posX; val py = posY; val r = rssi; val qq = q
        imageCapture.takePicture(
            ImageCapture.OutputFileOptions.Builder(f).build(),
            ContextCompat.getMainExecutor(ctx),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(o: ImageCapture.OutputFileResults) { data.snaps += Snap(px, py, r, qq, f.absolutePath, label) }
                override fun onError(e: ImageCaptureException) { if (label != null) data.snaps += Snap(px, py, r, qq, "", label) }
            })
    }

    val tracker = remember {
        PdrTracker(ctx, { Prefs.kWeinberg(ctx) }) { x, y, _ ->
            val last = data.points.lastOrNull()
            if (last != null) data.distance += hypot(x - last.x, y - last.y)
            posX = x; posY = y
            data.points += WalkPoint(x, y, rssi, System.currentTimeMillis(), q, rtt, link)
        }
    }

    // sinal em tempo real pelo sistema (mais rápido que só consultar)
    DisposableEffect(Unit) {
        tracker.start()
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val cb = cbFor(onAvail = {}, onFail = {}, onCaps = { _, caps ->
            var r = caps.signalStrength
            if (Build.VERSION.SDK_INT >= 31) (caps.transportInfo as? WifiInfo)?.let { wi -> if (wi.rssi > -127) r = wi.rssi; if (wi.txLinkSpeedMbps > 0) link = wi.txLinkSpeedMbps }
            if (r in -120..-1) { cbRssi = r; cbTime = System.currentTimeMillis() }
        })
        try { cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), cb) } catch (_: Exception) { }
        onDispose {
            tracker.stop(); tone?.release()
            WalkStore.save(data) // nunca perde a análise, mesmo saindo sem finalizar
            try { cm.unregisterNetworkCallback(cb) } catch (_: Exception) { }
        }
    }

    // ping contínuo no roteador: detecta área ruim mesmo com dBm "bom"
    LaunchedEffect(Unit) {
        val l = NetUtils.lanLink(ctx) ?: return@LaunchedEffect
        val gw = l.gateway ?: return@LaunchedEffect
        val port = if (NetUtils.tcpRtt(gw, 80, 800, l.network) != null) 80 else 53
        while (isActive) {
            val r = NetUtils.tcpRtt(gw, port, 1200, l.network)
            rtt = r
            synchronized(lossWin) { lossWin.addLast(r == null); while (lossWin.size > 6) lossWin.removeFirst() }
            delay(if (r == null) 100 else 500)
        }
    }

    // amostragem + fotos automáticas
    LaunchedEffect(Unit) {
        NetUtils.wifiNow(ctx)?.let { data.ssid = it.ssid; data.band = it.band }
        data.startedAt = System.currentTimeMillis()
        data.points += WalkPoint(0f, 0f, rssi, System.currentTimeMillis(), q, rtt, link)
        while (isActive) {
            delay(600)
            if (++autosave % 15 == 0) WalkStore.save(data) // salva a cada ~9 s
            heading = tracker.heading
            val w = NetUtils.wifiNow(ctx)
            val polled = w?.rssi ?: -100
            rssi = if (w == null) -100 else if (System.currentTimeMillis() - cbTime < 2500) minOf(cbRssi, polled).coerceAtLeast(polled - 6) else polled
            if (w != null && w.txMbps > 0 && Build.VERSION.SDK_INT < 31) link = w.txMbps
            val loss = synchronized(lossWin) { if (lossWin.isEmpty()) 0f else lossWin.count { it } / lossWin.size.toFloat() }
            q = if (w == null) 0 else quality(rssi, rtt, loss, link, data.band == "5 GHz")
            if (paused || measuring) continue
            if (sound && q < 40) tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 90)
            // atualiza o ponto atual com o pior valor visto ali (não deixa a área ruim "sumir")
            data.points.lastOrNull()?.let { lp ->
                if (hypot(lp.x - posX, lp.y - posY) < 0.1f && (q < lp.q || rssi < lp.rssi))
                    data.points[data.points.lastIndex] = lp.copy(rssi = minOf(lp.rssi, rssi), q = minOf(lp.q, q), rtt = rtt ?: lp.rtt, link = link)
            }
            val newBest = q >= bestSnap + 8
            val newWorst = q <= worstSnap - 8
            if (data.distance - lastSnapDist >= 2.5f || newBest || newWorst) {
                lastSnapDist = data.distance
                if (newBest) bestSnap = q
                if (newWorst) worstSnap = q
                snap()
            }
        }
    }

    fun measureHere() {
        measuring = true
        scope.launch {
            val rs = mutableListOf<Int>(); val qs = mutableListOf<Int>()
            repeat(6) { rs += rssi; qs += q; delay(600) }
            val p = WalkPoint(posX, posY, rs.average().toInt(), System.currentTimeMillis(), qs.min(), rtt, link)
            data.points += p
            val n = data.snaps.count { it.label != null } + 1
            snap("Ponto $n")
            measuring = false
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { c ->
            PreviewView(c).also { pv ->
                val fut = ProcessCameraProvider.getInstance(c)
                fut.addListener({
                    val prov = fut.get()
                    val preview = Preview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
                    try {
                        prov.unbindAll()
                        prov.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture)
                    } catch (_: Exception) { }
                }, ContextCompat.getMainExecutor(c))
            }
        }, modifier = Modifier.fillMaxSize())

        // painel superior
        Column(
            Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(8.dp).fillMaxWidth()
                .clip(RoundedCornerShape(14.dp)).background(Color(0xB0000000)).padding(10.dp)
        ) {
            Text("${data.ssid} • ${data.band}", color = Color.White, fontSize = 12.sp, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$rssi", color = rssiColor(rssi), fontSize = 34.sp, fontWeight = FontWeight.Bold)
                Text(" dBm", color = rssiColor(rssi), fontSize = 13.sp)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text("Qualidade: ${qualityLabel(q)} ($q)", color = qualityColor(q), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("Roteador: ${rtt?.let { "$it ms" } ?: "sem resposta"} • Taxa: ${if (link > 0) "$link Mbps" else "-"}", color = Color.White, fontSize = 11.sp)
                }
            }
            Text("Passos ${tracker.steps} • ${"%.1f".format(data.distance)} m • pior qualidade: ${data.worst()?.q ?: "-"}",
                color = Color.LightGray, fontSize = 11.sp)
            if (measuring) Text("Medindo este ponto... fique parado", color = Color.Yellow, fontSize = 12.sp)
            if (!tracker.hasCompass) Text("Sem bússola: o mapa sai em linha reta", color = Color.Yellow, fontSize = 11.sp)
        }

        // mini mapa
        Box(
            Modifier.align(Alignment.CenterEnd).padding(6.dp).size(130.dp)
                .clip(RoundedCornerShape(12.dp)).background(Color(0xB0000000))
        ) {
            Canvas(Modifier.fillMaxSize().padding(4.dp)) {
                drawIntoCanvas { c ->
                    WalkRender.draw(c.nativeCanvas, size.width, size.height, data.points, data.snaps, posX to posY, heading, null, null, true, false)
                }
            }
        }

        // botões
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xB0000000)).navigationBarsPadding().padding(8.dp)) {
            Text("Celular em pé, câmera para frente, ande devagar. Em pontos suspeitos, toque \"Medir aqui\".", color = Color.White, fontSize = 11.sp)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalButton(onClick = { paused = !paused; tracker.paused = paused }, Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) {
                    Icon(if (paused) Icons.Default.PlayArrow else Icons.Default.Pause, null, Modifier.size(18.dp)); Text(if (paused) " Seguir" else " Pausar", fontSize = 13.sp)
                }
                FilledTonalButton(onClick = { measureHere() }, Modifier.weight(1f), enabled = !measuring, contentPadding = PaddingValues(4.dp)) {
                    Icon(Icons.Default.AddLocation, null, Modifier.size(18.dp)); Text(" Medir aqui", fontSize = 13.sp)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("Sair (salva)", color = Color.LightGray) }
                IconButton(onClick = { sound = !sound }) {
                    Icon(if (sound) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff, null, tint = Color.White)
                }
                Button(onClick = {
                    tracker.stop()
                    onFinish()
                }, Modifier.weight(1f)) { Icon(Icons.Default.Flag, null, Modifier.size(18.dp)); Text(" Finalizar") }
            }
        }
    }
}

/** Desenho do mapa (tela e PDF usam o mesmo código). */
object WalkRender {
    data class T(val scale: Float, val ox: Float, val oy: Float) {
        fun x(v: Float) = ox + v * scale
        fun y(v: Float) = oy + v * scale
    }

    fun transform(pts: List<WalkPoint>, cur: Pair<Float, Float>?, w: Float, h: Float): T {
        val xs = pts.map { it.x } + listOfNotNull(cur?.first)
        val ys = pts.map { it.y } + listOfNotNull(cur?.second)
        val minX = xs.minOrNull() ?: 0f; val maxX = xs.maxOrNull() ?: 0f
        val minY = ys.minOrNull() ?: 0f; val maxY = ys.maxOrNull() ?: 0f
        val span = maxOf(maxX - minX, maxY - minY, 4f)
        val scale = minOf(w, h) * 0.82f / span
        return T(scale, w / 2 - (minX + maxX) / 2 * scale, h / 2 - (minY + maxY) / 2 * scale)
    }

    fun repeaterSpot(pts: List<WalkPoint>): WalkPoint? {
        val worst = pts.minByOrNull { it.q } ?: return null
        if (worst.q >= 45) return null
        return pts.filter { it.q in 60..85 && it.rssi in -68..-55 }.minByOrNull { hypot(it.x - worst.x, it.y - worst.y) }
            ?: pts.filter { it.q >= 60 }.minByOrNull { hypot(it.x - worst.x, it.y - worst.y) }
    }

    fun draw(
        c: android.graphics.Canvas, w: Float, h: Float, pts: List<WalkPoint>, snaps: List<Snap>,
        cur: Pair<Float, Float>?, heading: Float, highlight: Snap?, repeater: WalkPoint?,
        byQuality: Boolean, labels: Boolean, light: Boolean = false
    ) {
        if (pts.isEmpty()) return
        val t = transform(pts, cur, w, h)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun col(pt: WalkPoint) = (if (byQuality) qualityColor(pt.q) else rssiColor(pt.rssi)).toArgb()
        val stroke = (minOf(w, h) / 32f).coerceIn(3f, 16f)

        // grade de 1 m (5 m se o trajeto for grande)
        val span = minOf(w, h) * 0.82f / t.scale
        val g = if (span > 30) 5f else 1f
        p.color = if (light) 0x22000000 else 0x22FFFFFF; p.strokeWidth = 1f
        var gx = Math.floorMod(t.ox.toInt(), (g * t.scale).toInt().coerceAtLeast(4)).toFloat()
        while (gx < w) { c.drawLine(gx, 0f, gx, h, p); gx += g * t.scale }
        var gy = Math.floorMod(t.oy.toInt(), (g * t.scale).toInt().coerceAtLeast(4)).toFloat()
        while (gy < h) { c.drawLine(0f, gy, w, gy, p); gy += g * t.scale }

        // mancha de calor
        p.style = Paint.Style.FILL
        pts.forEach { pt -> p.color = (col(pt) and 0x00FFFFFF) or 0x30000000; c.drawCircle(t.x(pt.x), t.y(pt.y), stroke * 2.4f, p) }
        // trajeto
        p.style = Paint.Style.STROKE; p.strokeWidth = stroke; p.strokeCap = Paint.Cap.ROUND
        for (i in 1 until pts.size) {
            p.color = col(pts[i])
            c.drawLine(t.x(pts[i - 1].x), t.y(pts[i - 1].y), t.x(pts[i].x), t.y(pts[i].y), p)
        }
        // início
        p.color = if (light) android.graphics.Color.BLACK else android.graphics.Color.WHITE; p.strokeWidth = stroke / 3
        c.drawCircle(t.x(pts.first().x), t.y(pts.first().y), stroke * 0.9f, p)

        fun marker(x: Float, y: Float, color: Int, letter: String?) {
            p.style = Paint.Style.FILL; p.color = color
            c.drawCircle(t.x(x), t.y(y), stroke * 1.5f, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 3f; p.color = android.graphics.Color.WHITE
            c.drawCircle(t.x(x), t.y(y), stroke * 1.5f, p)
            if (labels && letter != null) {
                p.style = Paint.Style.FILL; p.textSize = stroke * 1.6f; p.textAlign = Paint.Align.CENTER; p.isFakeBoldText = true
                c.drawText(letter, t.x(x), t.y(y) + stroke * 0.55f, p)
            }
        }
        snaps.filter { it.label != null }.forEachIndexed { i, s -> marker(s.x, s.y, 0xFF42A5F5.toInt(), "${i + 1}") }
        val best = if (byQuality) pts.maxBy { it.q } else pts.maxBy { it.rssi }
        val worst = if (byQuality) pts.minBy { it.q } else pts.minBy { it.rssi }
        marker(best.x, best.y, 0xFF00C853.toInt(), "M")
        marker(worst.x, worst.y, 0xFFFF1744.toInt(), "P")
        repeater?.let { marker(it.x, it.y, 0xFF2962FF.toInt(), "R") }
        highlight?.let { p.style = Paint.Style.STROKE; p.strokeWidth = 5f; p.color = android.graphics.Color.YELLOW; c.drawCircle(t.x(it.x), t.y(it.y), stroke * 2.2f, p) }

        cur?.let { (cx, cy) ->
            p.style = Paint.Style.FILL; p.color = android.graphics.Color.WHITE
            c.drawCircle(t.x(cx), t.y(cy), stroke * 0.8f, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = stroke / 2
            c.drawLine(t.x(cx), t.y(cy), t.x(cx) + kotlin.math.sin(heading) * stroke * 2.5f, t.y(cy) - kotlin.math.cos(heading) * stroke * 2.5f, p)
        }
    }

    fun bitmap(d: WalkData, size: Int, byQuality: Boolean = true): android.graphics.Bitmap {
        val b = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        c.drawColor(android.graphics.Color.WHITE)
        draw(c, size.toFloat(), size.toFloat(), d.points, d.snaps, null, 0f, null, repeaterSpot(d.points), byQuality, true, light = true)
        return b
    }
}

fun weakZones(pts: List<WalkPoint>, limit: Int = 40): List<Pair<Int, Int>> {
    val zones = mutableListOf<Pair<Int, Int>>()
    var s = -1
    pts.forEachIndexed { i, p ->
        if (p.q < limit) { if (s < 0) s = i } else if (s >= 0) { zones += Pair(s, i - 1); s = -1 }
    }
    if (s >= 0) zones += Pair(s, pts.lastIndex)
    return zones
}

fun walkSummaryText(d: WalkData): String {
    val p = d.points
    if (p.isEmpty()) return "sem dados"
    val weakPct = p.count { it.q < 40 } * 100 / p.size
    val rtts = p.mapNotNull { it.rtt }
    return "Rede ${d.ssid} (${d.band}); ${"%.0f".format(d.distance)} m percorridos; ${p.size} medições; " +
        "sinal de ${p.minOf { it.rssi }} a ${p.maxOf { it.rssi }} dBm (média ${p.map { it.rssi }.average().toInt()}); " +
        "qualidade mín. ${p.minOf { it.q }}/100; ping no roteador ${if (rtts.isEmpty()) "-" else "${rtts.min()}–${rtts.max()} ms"}; " +
        "$weakPct% do trajeto com qualidade ruim; ${weakZones(p).size} zona(s) ruins."
}

@Composable
private fun WalkSummary(data: WalkData, onNew: () -> Unit, onBack: () -> Unit, onReport: () -> Unit) {
    val pts = data.points
    var byQ by remember { mutableStateOf(true) }
    val rep = remember(pts.size) { WalkRender.repeaterSpot(pts) }
    var selected by remember { mutableStateOf<Snap?>(null) }
    fun nearestSnap(x: Float, y: Float) = data.snaps.filter { it.file.isNotEmpty() }.minByOrNull { hypot(it.x - x, it.y - y) }
    val best = if (byQ) pts.maxByOrNull { it.q } else pts.maxByOrNull { it.rssi }
    val worst = if (byQ) pts.minByOrNull { it.q } else pts.minByOrNull { it.rssi }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) }
            Text("Análise de Cobertura Wi-Fi", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = onReport) { Icon(Icons.Default.PictureAsPdf, "PDF") }
        }
        Text(walkSummaryText(data), style = MaterialTheme.typography.bodySmall)
        Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(byQ, { byQ = true }, { Text("Qualidade") })
            FilterChip(!byQ, { byQ = false }, { Text("Sinal (dBm)") })
        }
        Card(Modifier.fillMaxWidth().aspectRatio(1f)) {
            Canvas(
                Modifier.fillMaxSize().padding(6.dp).pointerInput(pts.size, data.snaps.size) {
                    detectTapGestures { tap ->
                        if (pts.isEmpty()) return@detectTapGestures
                        val t = WalkRender.transform(pts, null, size.width.toFloat(), size.height.toFloat())
                        selected = nearestSnap((tap.x - t.ox) / t.scale, (tap.y - t.oy) / t.scale)
                    }
                }
            ) {
                drawIntoCanvas { c -> WalkRender.draw(c.nativeCanvas, size.width, size.height, pts, data.snaps, null, 0f, selected, rep, byQ, true) }
            }
        }
        Text("M = melhor • P = pior • R = repetidor • números = pontos medidos. Toque no mapa para ver a foto.",
            style = MaterialTheme.typography.bodySmall)

        selected?.let { SnapCard(it.label ?: "Ponto selecionado", it) }
        worst?.let { w -> nearestSnap(w.x, w.y)?.let { SnapCard("P – Pior ponto: ${w.rssi} dBm, qualidade ${w.q} (${qualityLabel(w.q)})", it.copy(q = w.q, rssi = w.rssi)) } }
        best?.let { b -> nearestSnap(b.x, b.y)?.let { SnapCard("M – Melhor ponto: ${b.rssi} dBm, qualidade ${b.q}", it.copy(q = b.q, rssi = b.rssi)) } }
        rep?.let { r -> nearestSnap(r.x, r.y)?.let { SnapCard("R – Local sugerido p/ repetidor: ${r.rssi} dBm", it.copy(q = r.q, rssi = r.rssi)) } }
        data.snaps.filter { it.label != null }.forEach { SnapCard("${it.label}: ${it.rssi} dBm, qualidade ${it.q}", it) }

        Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text("Sugestões", fontWeight = FontWeight.Bold)
                walkAdvice(data, rep).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onNew, modifier = Modifier.weight(1f)) { Text("Nova análise") }
            Button(onClick = onReport, modifier = Modifier.weight(1f)) { Text("Gerar PDF") }
        }
    }
}

fun walkAdvice(data: WalkData, rep: WalkPoint?): List<String> {
    val pts = data.points
    val zones = weakZones(pts)
    val out = mutableListOf<String>()
    if (zones.isEmpty()) out += "Nenhuma área com qualidade ruim no trajeto. Cobertura boa."
    else {
        out += "${zones.size} área(s) com qualidade ruim (vermelho no mapa)."
        val badPing = pts.count { it.q < 40 && it.rssi > -70 }
        if (badPing > 0) out += "Em $badPing ponto(s) o sinal parecia OK mas o roteador demorou/não respondeu: interferência, canal congestionado ou roteador sobrecarregado. Teste trocar o canal."
        if (rep != null) out += "Instale o repetidor/mesh no ponto R: sinal ainda bom (${rep.rssi} dBm) e perto da área ruim."
        else out += "Sem ponto intermediário bom: passe cabo e instale um access point (ou mesh cabeado) na área ruim."
        if (data.band == "5 GHz") out += "Você mediu em 5 GHz, que alcança menos. Nas áreas ruins o 2.4 GHz pode atender."
        out += "Evite roteador em armário, atrás de TV, perto de espelhos, aquário ou micro-ondas."
    }
    return out
}

@Composable
private fun SnapCard(title: String, s: Snap) {
    val bmp = remember(s.file) {
        if (s.file.isEmpty()) null else try { BitmapFactory.decodeFile(s.file, BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap() } catch (_: Exception) { null }
    }
    Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (bmp != null) Image(bmp, null, Modifier.size(96.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, fontWeight = FontWeight.Bold, color = qualityColor(s.q), fontSize = 14.sp)
                Text("A ${"%.1f".format(hypot(s.x, s.y))} m do início", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

