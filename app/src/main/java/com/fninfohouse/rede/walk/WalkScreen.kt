package com.fninfohouse.rede.walk

import android.graphics.BitmapFactory
import android.media.AudioManager
import android.media.ToneGenerator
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
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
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
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.hypot

data class WalkPoint(val x: Float, val y: Float, val rssi: Int, val t: Long)
data class Snap(val x: Float, val y: Float, val rssi: Int, val file: String, val label: String? = null)

fun rssiColor(rssi: Int): Color {
    val f = NetUtils.rssiFrac(rssi)
    return when {
        f < 0.5f -> androidx.compose.ui.graphics.lerp(Color(0xFFE53935), Color(0xFFFFC107), f / 0.5f)
        else -> androidx.compose.ui.graphics.lerp(Color(0xFFFFC107), Color(0xFF43A047), (f - 0.5f) / 0.5f)
    }
}

class WalkData {
    val points = mutableStateListOf<WalkPoint>()
    val snaps = mutableStateListOf<Snap>()
    var distance by mutableFloatStateOf(0f)
    var ssid by mutableStateOf("")
    var band by mutableStateOf("")
    fun best() = points.maxByOrNull { it.rssi }
    fun worst() = points.minByOrNull { it.rssi }
}

@Composable
fun WalkScreen(onBack: () -> Unit) {
    val data = remember { WalkData() }
    var finished by remember { mutableStateOf(false) }
    if (!finished) WalkLive(data, onFinish = { finished = true }, onBack = onBack)
    else WalkSummary(data, onNew = { data.points.clear(); data.snaps.clear(); data.distance = 0f; finished = false }, onBack = onBack)
}

@Composable
private fun WalkLive(data: WalkData, onFinish: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var rssi by remember { mutableIntStateOf(NetUtils.wifiNow(ctx)?.rssi ?: -100) }
    var heading by remember { mutableFloatStateOf(0f) }
    var pos by remember { mutableStateOf(Offset.Zero) }
    var paused by remember { mutableStateOf(false) }
    var sound by remember { mutableStateOf(true) }
    var started by remember { mutableStateOf(false) }
    val imageCapture = remember {
        ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setTargetResolution(android.util.Size(480, 640)).build()
    }
    val dir = remember { File(ctx.cacheDir, "walk_${System.currentTimeMillis()}").apply { mkdirs() } }
    var lastSnapDist by remember { mutableFloatStateOf(-10f) }
    var bestSnap by remember { mutableIntStateOf(-200) }
    var worstSnap by remember { mutableIntStateOf(200) }
    val tone = remember { try { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60) } catch (_: Exception) { null } }

    fun snap(label: String? = null) {
        val f = File(dir, "p${data.snaps.size}_${System.currentTimeMillis()}.jpg")
        val px = pos.x; val py = pos.y; val r = rssi
        imageCapture.takePicture(
            ImageCapture.OutputFileOptions.Builder(f).build(),
            ContextCompat.getMainExecutor(ctx),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(o: ImageCapture.OutputFileResults) { data.snaps += Snap(px, py, r, f.absolutePath, label) }
                override fun onError(e: ImageCaptureException) {}
            })
    }

    val tracker = remember {
        PdrTracker(ctx, { Prefs.stepLen(ctx) }) { x, y, _ ->
            val last = data.points.lastOrNull()
            if (last != null) data.distance += hypot(x - last.x, y - last.y)
            pos = Offset(x, y)
            data.points += WalkPoint(x, y, rssi, System.currentTimeMillis())
        }
    }

    DisposableEffect(Unit) {
        tracker.start()
        onDispose { tracker.stop(); tone?.release() }
    }

    // amostragem do sinal + fotos automáticas
    LaunchedEffect(Unit) {
        NetUtils.wifiNow(ctx)?.let { data.ssid = it.ssid; data.band = it.band }
        data.points += WalkPoint(0f, 0f, rssi, System.currentTimeMillis())
        started = true
        while (true) {
            delay(700)
            heading = tracker.heading
            val w = NetUtils.wifiNow(ctx)
            rssi = w?.rssi ?: -100
            if (paused) continue
            if (sound && rssi < -75) tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 80)
            // atualiza o sinal do ponto atual (celular parado também registra)
            data.points.lastOrNull()?.let { lp ->
                if (hypot(lp.x - pos.x, lp.y - pos.y) < 0.1f) data.points[data.points.lastIndex] = lp.copy(rssi = (lp.rssi + rssi) / 2)
            }
            val newBest = rssi >= bestSnap + 3
            val newWorst = rssi <= worstSnap - 3
            if (data.distance - lastSnapDist >= 2.5f || newBest || newWorst) {
                lastSnapDist = data.distance
                if (newBest) bestSnap = rssi
                if (newWorst) worstSnap = rssi
                snap()
            }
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

        // painel superior: sinal atual
        Column(
            Modifier.align(Alignment.TopCenter).padding(12.dp).fillMaxWidth()
                .clip(RoundedCornerShape(16.dp)).background(Color(0xAA000000)).padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("${data.ssid}  •  ${data.band}", color = Color.White, fontSize = 13.sp)
            Text("$rssi dBm", color = rssiColor(rssi), fontSize = 44.sp, fontWeight = FontWeight.Bold)
            Text(NetUtils.rssiQuality(rssi), color = rssiColor(rssi), fontSize = 16.sp)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Passos: ${tracker.steps}", color = Color.White, fontSize = 12.sp)
                Text("Dist.: ${"%.1f".format(data.distance)} m", color = Color.White, fontSize = 12.sp)
                Text("Melhor: ${data.best()?.rssi ?: "-"}", color = Color(0xFF81C784), fontSize = 12.sp)
                Text("Pior: ${data.worst()?.rssi ?: "-"}", color = Color(0xFFE57373), fontSize = 12.sp)
            }
            if (!tracker.hasCompass) Text("Sem bússola: o mapa sairá em linha reta", color = Color.Yellow, fontSize = 11.sp)
        }

        // mini mapa
        Box(
            Modifier.align(Alignment.CenterEnd).padding(8.dp).size(150.dp)
                .clip(RoundedCornerShape(12.dp)).background(Color(0xAA000000))
        ) {
            Canvas(Modifier.fillMaxSize().padding(6.dp)) { drawWalk(data.points, data.snaps, pos, heading, null) }
        }

        // botões
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xAA000000)).padding(10.dp)) {
            Text(
                "Segure o celular em pé, câmera para frente, e caminhe devagar pelos cômodos. As fotos marcam onde o sinal foi medido.",
                color = Color.White, fontSize = 11.sp
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                FilledTonalButton(onClick = { paused = !paused; tracker.paused = paused }) {
                    Icon(if (paused) Icons.Default.PlayArrow else Icons.Default.Pause, null); Text(if (paused) " Seguir" else " Pausar")
                }
                FilledTonalButton(onClick = { snap("Marca ${data.snaps.count { it.label != null } + 1}") }) {
                    Icon(Icons.Default.AddLocation, null); Text(" Marcar")
                }
                IconButton(onClick = { sound = !sound }) {
                    Icon(if (sound) Icons.Default.VolumeUp else Icons.Default.VolumeOff, null, tint = Color.White)
                }
                Button(onClick = {
                    tracker.stop()
                    Session.lastWalk = walkSummaryText(data)
                    onFinish()
                }, enabled = started) { Icon(Icons.Default.Flag, null); Text(" Finalizar") }
            }
            TextButton(onClick = onBack) { Text("Cancelar", color = Color.LightGray) }
        }
    }
}

/** Desenha o caminho colorido pelo sinal, ajustado ao tamanho da área. */
private fun DrawScope.drawWalk(
    pts: List<WalkPoint>, snaps: List<Snap>, cur: Offset?, heading: Float,
    highlight: Snap?, repeater: WalkPoint? = null
) {
    if (pts.isEmpty()) return
    val xs = pts.map { it.x } + listOfNotNull(cur?.x)
    val ys = pts.map { it.y } + listOfNotNull(cur?.y)
    val minX = xs.min(); val maxX = xs.max(); val minY = ys.min(); val maxY = ys.max()
    val span = maxOf(maxX - minX, maxY - minY, 4f)
    val scale = minOf(size.width, size.height) * 0.86f / span
    val ox = size.width / 2 - (minX + maxX) / 2 * scale
    val oy = size.height / 2 - (minY + maxY) / 2 * scale
    fun map(x: Float, y: Float) = Offset(ox + x * scale, oy + y * scale)

    // grade de 1 m
    val gridStep = if (span > 30) 5f else 1f
    var g = (minX - span).let { kotlin.math.floor(it / gridStep) * gridStep }
    while (g < maxX + span) { val p = map(g, 0f).x; if (p in 0f..size.width) drawLine(Color(0x22FFFFFF), Offset(p, 0f), Offset(p, size.height)); g += gridStep }
    g = (minY - span).let { kotlin.math.floor(it / gridStep) * gridStep }
    while (g < maxY + span) { val p = map(0f, g).y; if (p in 0f..size.height) drawLine(Color(0x22FFFFFF), Offset(0f, p), Offset(size.width, p)); g += gridStep }

    val w = (size.minDimension / 30f).coerceIn(4f, 18f)
    // "mancha" de calor
    pts.forEach { p -> drawCircle(rssiColor(p.rssi).copy(alpha = 0.18f), radius = w * 2.2f, center = map(p.x, p.y)) }
    for (i in 1 until pts.size) {
        drawLine(rssiColor(pts[i].rssi), map(pts[i - 1].x, pts[i - 1].y), map(pts[i].x, pts[i].y), strokeWidth = w, cap = StrokeCap.Round)
    }
    drawCircle(Color.White, radius = w * 0.9f, center = map(pts.first().x, pts.first().y), style = Stroke(w / 3))

    snaps.filter { it.label != null }.forEach { s -> drawCircle(Color(0xFF42A5F5), w * 0.9f, map(s.x, s.y)) }
    val best = pts.maxBy { it.rssi }; val worst = pts.minBy { it.rssi }
    drawCircle(Color(0xFF00E676), w * 1.3f, map(best.x, best.y)); drawCircle(Color.White, w * 1.3f, map(best.x, best.y), style = Stroke(3f))
    drawCircle(Color(0xFFFF1744), w * 1.3f, map(worst.x, worst.y)); drawCircle(Color.White, w * 1.3f, map(worst.x, worst.y), style = Stroke(3f))
    repeater?.let { drawCircle(Color(0xFF2979FF), w * 1.4f, map(it.x, it.y)); drawCircle(Color.White, w * 1.4f, map(it.x, it.y), style = Stroke(3f)) }
    highlight?.let { drawCircle(Color.White, w * 1.8f, map(it.x, it.y), style = Stroke(5f)) }

    cur?.let { c ->
        val p = map(c.x, c.y)
        val a = heading
        val tip = Offset(p.x + kotlin.math.sin(a) * w * 2.2f, p.y - kotlin.math.cos(a) * w * 2.2f)
        drawLine(Color.White, p, tip, strokeWidth = w / 2, cap = StrokeCap.Round)
        drawCircle(Color.White, w * 0.8f, p)
    }
}

private fun weakZones(pts: List<WalkPoint>, limit: Int = -75): List<Pair<Int, Int>> {
    val zones = mutableListOf<Pair<Int, Int>>()
    var s = -1
    pts.forEachIndexed { i, p ->
        if (p.rssi < limit) { if (s < 0) s = i } else if (s >= 0) { zones += Pair(s, i - 1); s = -1 }
    }
    if (s >= 0) zones += Pair(s, pts.lastIndex)
    return zones
}

/** Ponto do trajeto com sinal ainda bom (-67 a -58) mais próximo da pior área: lugar ideal para repetidor. */
private fun repeaterSpot(pts: List<WalkPoint>): WalkPoint? {
    val worst = pts.minByOrNull { it.rssi } ?: return null
    if (worst.rssi >= -72) return null
    return pts.filter { it.rssi in -67..-58 }.minByOrNull { hypot(it.x - worst.x, it.y - worst.y) }
}

fun walkSummaryText(d: WalkData): String {
    val p = d.points
    if (p.isEmpty()) return "sem dados"
    val weakPct = p.count { it.rssi < -75 } * 100 / p.size
    return "Rede ${d.ssid} (${d.band}); distância ${"%.0f".format(d.distance)} m; ${p.size} medições; " +
        "melhor ${p.maxOf { it.rssi }} dBm, pior ${p.minOf { it.rssi }} dBm, média ${p.map { it.rssi }.average().toInt()} dBm; " +
        "$weakPct% do trajeto abaixo de -75 dBm; ${weakZones(p).size} zona(s) fraca(s)."
}

@Composable
private fun WalkSummary(data: WalkData, onNew: () -> Unit, onBack: () -> Unit) {
    val pts = data.points
    val best = data.best(); val worst = data.worst()
    val rep = remember(pts.size) { repeaterSpot(pts) }
    var selected by remember { mutableStateOf<Snap?>(null) }
    fun nearestSnap(x: Float, y: Float) = data.snaps.minByOrNull { hypot(it.x - x, it.y - y) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) }
            Text("Mapa de cobertura Wi-Fi", style = MaterialTheme.typography.titleLarge)
        }
        Text(walkSummaryText(data), style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))

        Card(Modifier.fillMaxWidth().aspectRatio(1f)) {
            Canvas(
                Modifier.fillMaxSize().padding(8.dp)
                    .pointerInput(pts.size, data.snaps.size) {
                        detectTapGestures { tap ->
                            // converte toque em coordenadas do trajeto (mesma escala de drawPath)
                            if (pts.isEmpty()) return@detectTapGestures
                            val minX = pts.minOf { it.x }; val maxX = pts.maxOf { it.x }
                            val minY = pts.minOf { it.y }; val maxY = pts.maxOf { it.y }
                            val span = maxOf(maxX - minX, maxY - minY, 4f)
                            val scale = minOf(size.width, size.height) * 0.86f / span
                            val ox = size.width / 2 - (minX + maxX) / 2 * scale
                            val oy = size.height / 2 - (minY + maxY) / 2 * scale
                            selected = nearestSnap((tap.x - ox) / scale, (tap.y - oy) / scale)
                        }
                    }
            ) { drawWalk(pts, data.snaps, null, 0f, selected, rep) }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            Legend(Color(0xFF00E676), "Melhor"); Legend(Color(0xFFFF1744), "Pior")
            Legend(Color(0xFF2979FF), "Repetidor"); Legend(Color(0xFF42A5F5), "Marcas")
        }
        Text("Toque no mapa para ver a foto daquele ponto.", style = MaterialTheme.typography.bodySmall)

        selected?.let { SnapCard(it.label ?: "Ponto selecionado", it) }
        worst?.let { w -> nearestSnap(w.x, w.y)?.let { SnapCard("Pior sinal: ${w.rssi} dBm (área descoberta)", it) } }
        best?.let { b -> nearestSnap(b.x, b.y)?.let { SnapCard("Melhor sinal: ${b.rssi} dBm", it) } }
        rep?.let { r -> nearestSnap(r.x, r.y)?.let { SnapCard("Local sugerido para repetidor/mesh: ${r.rssi} dBm", it) } }
        data.snaps.filter { it.label != null }.forEach { SnapCard("${it.label}: ${it.rssi} dBm", it) }

        Spacer(Modifier.height(8.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("Sugestões", fontWeight = FontWeight.Bold)
                val zones = weakZones(pts)
                if (zones.isEmpty()) Text("• Nenhuma área abaixo de -75 dBm no trajeto. Cobertura boa.")
                else {
                    Text("• ${zones.size} área(s) com sinal fraco (abaixo de -75 dBm), em vermelho no mapa.")
                    if (rep != null) Text("• Instale o repetidor/mesh no ponto azul: o sinal ali ainda é bom (${rep.rssi} dBm) e fica perto da área descoberta.")
                    else Text("• Não há ponto intermediário com sinal bom: passe um cabo e instale um access point na área fraca.")
                    if (data.band == "5 GHz") Text("• Você mediu a rede 5 GHz. Ela alcança menos; nas áreas fracas o 2.4 GHz pode funcionar.")
                    Text("• Evite roteador dentro de armário, atrás de TV, espelhos, aquários ou perto de micro-ondas.")
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onNew, modifier = Modifier.fillMaxWidth()) { Text("Nova caminhada") }
        Text("Dica: ajuste o tamanho do passo em Configurações para medidas mais precisas.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Legend(c: Color, t: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).clip(RoundedCornerShape(6.dp)).background(c)); Text(" $t", fontSize = 12.sp)
    }
}

@Composable
private fun SnapCard(title: String, s: Snap) {
    val bmp = remember(s.file) {
        try { BitmapFactory.decodeFile(s.file, BitmapFactory.Options().apply { inSampleSize = 2 })?.asImageBitmap() } catch (_: Exception) { null }
    }
    Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (bmp != null) Image(bmp, null, Modifier.size(110.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, fontWeight = FontWeight.Bold, color = rssiColor(s.rssi))
                Text("Posição: ${"%.1f".format(s.x)} m, ${"%.1f".format(-s.y)} m do início", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
