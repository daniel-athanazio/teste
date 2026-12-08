package com.fninfohouse.rede.ui

import android.net.Network
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fninfohouse.rede.net.*
import com.fninfohouse.rede.walk.rssiColor
import kotlinx.coroutines.launch

private val PALETTE = listOf(
    Color(0xFF42A5F5), Color(0xFFEF5350), Color(0xFF66BB6A), Color(0xFFFFCA28), Color(0xFFAB47BC),
    Color(0xFF26C6DA), Color(0xFFFF7043), Color(0xFF9CCC65), Color(0xFFEC407A), Color(0xFF8D6E63)
)

@Composable
fun WifiScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var aps by remember { mutableStateOf(Session.lastAps) }
    var band by remember { mutableIntStateOf(0) }
    var msg by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    fun scan() {
        loading = true
        scope.launch {
            val (list, fresh) = WifiScan.scan(ctx)
            aps = list; Session.lastAps = list; loading = false
            msg = when {
                list.isEmpty() -> "Nenhuma rede. Ative a Localização do celular e permita o acesso à localização."
                !fresh -> "Android limitou a varredura (máx. 4 a cada 2 min). Mostrando o último resultado. Para liberar: Opções do desenvolvedor > Limitação de busca de Wi-Fi."
                else -> ""
            }
        }
    }
    LaunchedEffect(Unit) { scan() }

    val bandName = if (band == 0) "2.4 GHz" else "5 GHz"
    val list = aps.filter { it.band == bandName }
    val advice = remember(aps, band) { WifiScan.advise(aps, bandName) }

    Screen("Analisador Wi-Fi", onBack, actions = {
        IconButton(onClick = { scan() }, enabled = !loading) { Icon(Icons.Default.Refresh, "Atualizar") }
    }) {
        TabRow(selectedTabIndex = band) {
            Tab(band == 0, { band = 0 }, text = { Text("2.4 GHz (${aps.count { it.band == "2.4 GHz" }})") })
            Tab(band == 1, { band = 1 }, text = { Text("5 GHz (${aps.count { it.band == "5 GHz" }})") })
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (msg.isNotBlank()) Text(msg, style = MaterialTheme.typography.bodySmall, color = Color(0xFFFFCA28), modifier = Modifier.padding(vertical = 4.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Card(Modifier.fillMaxWidth().height(200.dp).padding(vertical = 6.dp)) {
                    ChannelChart(list, band == 0)
                }
                SectionCard("Canal") { Text(advice.text) }
            }
            items(list) { a ->
                ListItem(
                    headlineContent = { Text(a.ssid + if (a.connected) "  (conectado)" else "", fontWeight = if (a.connected) FontWeight.Bold else FontWeight.Normal) },
                    supportingContent = { Text("Canal ${a.channel} • ${a.widthMhz} MHz • ${a.security} • ${a.standard}\n${a.bssid}", style = MaterialTheme.typography.bodySmall) },
                    trailingContent = { Text("${a.rssi} dBm", color = rssiColor(a.rssi), fontWeight = FontWeight.Bold) }
                )
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun ChannelChart(aps: List<Ap>, is24: Boolean) {
    val chMin = if (is24) 1 else 36
    val chMax = if (is24) 13 else 165
    Canvas(Modifier.fillMaxSize().padding(start = 28.dp, end = 8.dp, top = 8.dp, bottom = 20.dp)) {
        val w = size.width; val h = size.height
        fun xOf(ch: Float) = (ch - chMin + 2) / (chMax - chMin + 4) * w
        fun yOf(rssi: Int) = h - ((rssi + 100).coerceIn(0, 70) / 70f) * h
        val paint = android.graphics.Paint().apply { color = android.graphics.Color.GRAY; textSize = 24f }
        for (db in listOf(-90, -70, -50, -30)) {
            val y = yOf(db); drawLine(Color(0x33FFFFFF), Offset(0f, y), Offset(w, y))
            drawContext.canvas.nativeCanvas.drawText("$db", -70f, y + 8f, paint)
        }
        val labels = if (is24) (1..13).toList() else listOf(36, 52, 100, 116, 132, 149, 165)
        labels.forEach { ch -> drawContext.canvas.nativeCanvas.drawText("$ch", xOf(ch.toFloat()) - 10f, h + 34f, paint) }
        aps.forEachIndexed { i, a ->
            val half = if (is24) 2f else a.widthMhz / 10f
            val c = if (a.connected) Color.White else PALETTE[i % PALETTE.size]
            val path = Path().apply {
                moveTo(xOf(a.channel - half), h)
                quadraticTo(xOf(a.channel.toFloat()), yOf(a.rssi) - (h - yOf(a.rssi)) * 0.3f, xOf(a.channel + half), h)
            }
            drawPath(path, c.copy(alpha = 0.18f))
            drawPath(path, c, style = Stroke(if (a.connected) 5f else 2.5f))
            if (i < 12) drawContext.canvas.nativeCanvas.drawText(a.ssid.take(12), xOf(a.channel.toFloat()) - 30f, yOf(a.rssi) - 6f,
                android.graphics.Paint().apply { color = c.toArgbCompat(); textSize = 22f })
        }
    }
}

private fun Color.toArgbCompat(): Int = android.graphics.Color.argb((alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())

@Composable
fun SpeedScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val links = remember { NetUtils.allLinks(ctx).filter { it.ip != null } }
    var sel by remember { mutableIntStateOf(links.indexOfFirst { it.transport.startsWith("Ethernet") }.coerceAtLeast(0)) }
    var phase by remember { mutableStateOf("") }
    var live by remember { mutableDoubleStateOf(0.0) }
    var res by remember { mutableStateOf(Session.lastSpeed) }
    var running by remember { mutableStateOf(false) }
    var lan by remember { mutableStateOf<String?>(null) }
    var history by remember { mutableStateOf(History.speeds(ctx)) }

    Screen("Teste de velocidade", onBack) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Testar pela conexão:", style = MaterialTheme.typography.labelLarge)
            if (links.isEmpty()) Text("Nenhuma rede ativa.")
            links.forEachIndexed { i, l ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(sel == i, { sel = i })
                    Text("${l.transport} • ${l.ip}", style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (links.none { it.transport.startsWith("Ethernet") })
                Text("Conecte o adaptador USB-C Ethernet para testar o cabo. Obs.: a porta do Poco C65 é USB 2.0, então o limite prático fica em torno de 300 Mbps.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Box(Modifier.fillMaxWidth().height(140.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (running) "%.1f".format(live) else res?.let { "%.1f".format(it.downMbps) } ?: "--", fontSize = 48.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text("Mbps", fontSize = 16.sp)
                    Text(phase, style = MaterialTheme.typography.bodySmall)
                }
            }
            Button(enabled = !running && links.isNotEmpty(), modifier = Modifier.fillMaxWidth(), onClick = {
                running = true
                scope.launch {
                    val l = links[sel]; val net: Network? = l.network
                    phase = "Medindo latência..."
                    val (p, j) = SpeedTest.latency(net)
                    phase = "Download..."
                    val d = SpeedTest.download(net, 10) { live = it }
                    phase = "Upload..."
                    val u = SpeedTest.upload(net, 8) { live = it }
                    res = SpeedResult(p, j, d, u, l.transport).also { Session.lastSpeed = it; History.addSpeed(ctx, it) }
                    history = History.speeds(ctx)
                    phase = "Concluído"; running = false
                }
            }) { Text(if (running) "Testando..." else "Iniciar teste") }

            res?.let { r ->
                SectionCard("Resultado (${r.via})") {
                    InfoRow("Download", "%.1f Mbps".format(r.downMbps))
                    InfoRow("Upload", "%.1f Mbps".format(r.upMbps))
                    InfoRow("Latência", "%.0f ms".format(r.pingMs))
                    InfoRow("Jitter", "%.0f ms".format(r.jitterMs))
                    Text(speedVerdict(r), style = MaterialTheme.typography.bodySmall)
                }
            }

            if (history.isNotEmpty()) SectionCard("Histórico (${history.size})") {
                val maxD = history.take(10).maxOf { maxOf(it.down, it.up) }.coerceAtLeast(1.0)
                history.take(10).forEach { e ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.width(98.dp)) {
                            Text(e.dateText(), fontSize = 11.sp)
                            Text((e.via.substringBefore(" ") + " " + e.ssid).trim(), fontSize = 9.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Column(Modifier.weight(1f)) {
                            Box(Modifier.fillMaxWidth((e.down / maxD).toFloat().coerceIn(0.02f, 1f)).height(7.dp).background(MaterialTheme.colorScheme.primary))
                            Spacer(Modifier.height(2.dp))
                            Box(Modifier.fillMaxWidth((e.up / maxD).toFloat().coerceIn(0.02f, 1f)).height(7.dp).background(Color(0xFFFFCA28)))
                        }
                        Text(" %.0f↓ %.0f↑\n%.0f ms".format(e.down, e.up, e.ping), fontSize = 10.sp, modifier = Modifier.width(74.dp))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary)); Text(" download  ", fontSize = 10.sp)
                    Box(Modifier.size(8.dp).background(Color(0xFFFFCA28))); Text(" upload (Mbps)", fontSize = 10.sp)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { History.clear(ctx); history = emptyList() }) { Text("Limpar", fontSize = 12.sp) }
                }
            }

            SectionCard("Velocidade da rede local (sem internet)") {
                Text("Mede a velocidade até o roteador baixando a página dele várias vezes. Para medir com precisão o cabo/Wi-Fi até um PC, use o iperf3 no PC (servidor) — suporte completo virá na próxima versão.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedButton(enabled = !running, onClick = {
                    scope.launch {
                        val l = links.getOrNull(sel); val gw = l?.gateway
                        lan = if (gw == null) "Sem gateway" else "Latência até o roteador: " + NetUtils.ping(gw, 10, 0.2).let { "%.1f ms (perda %d%%)".format(it.avg, it.lossPct) }
                    }
                }) { Text("Testar latência até o roteador") }
                lan?.let { Text(it) }
            }
        }
    }
}

private fun speedVerdict(r: SpeedResult): String = buildString {
    append(when {
        r.downMbps < 5 -> "Muito lenta: só navegação básica."
        r.downMbps < 25 -> "Básica: vídeo HD em 1-2 aparelhos."
        r.downMbps < 100 -> "Boa: vídeo 4K e chamadas em vários aparelhos."
        else -> "Excelente."
    })
    if (r.via == "Wi-Fi") append(" Compare com o teste via cabo USB: se o cabo for muito mais rápido, o gargalo é o Wi-Fi.")
    if (r.via.startsWith("Ethernet") && r.downMbps in 250.0..400.0) append(" Próximo do limite da porta USB 2.0 do celular.")
}
