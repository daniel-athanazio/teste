package com.fninfohouse.rede.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fninfohouse.rede.net.LinkInfo
import com.fninfohouse.rede.net.NetUtils
import com.fninfohouse.rede.net.WifiNow
import com.fninfohouse.rede.walk.rssiColor
import kotlinx.coroutines.delay

private data class Tool(val route: String, val title: String, val icon: ImageVector, val color: Color, val order: Int = 0)

private val TOOLS = listOf(
    Tool("diag", "Diagnóstico", Icons.Default.HealthAndSafety, Color(0xFF26C6A6), 1),
    Tool("walk", "Análise de\nCobertura Wi-Fi", Icons.Default.CameraAlt, Color(0xFFFF7043), 2),
    Tool("scan", "Dispositivos", Icons.Default.Devices, Color(0xFF42A5F5), 3),
    Tool("speed", "Velocidade", Icons.Default.Speed, Color(0xFFFFCA28), 4),
    Tool("wifi", "Redes Wi-Fi", Icons.Default.Wifi, Color(0xFF66BB6A), 5),
    Tool("band", "Testar\n2.4 x 5 GHz", Icons.Default.CompareArrows, Color(0xFF9CCC65), 6),
    Tool("report", "Relatório PDF", Icons.Default.PictureAsPdf, Color(0xFFEF5350)),
    Tool("chat", "Agente IA", Icons.Default.SmartToy, Color(0xFFAB47BC)),
    Tool("cams", "Câmeras / DVR", Icons.Default.Videocam, Color(0xFF29B6F6)),
    Tool("monitor", "Monitor\nde quedas", Icons.Default.MonitorHeart, Color(0xFFEC407A)),
    Tool("ping", "Ping", Icons.Default.NetworkPing, Color(0xFF26A69A)),
    Tool("ports?ip=", "Portas", Icons.Default.Security, Color(0xFFEF5350)),
    Tool("browser?url=", "Navegador PC", Icons.Default.Computer, Color(0xFF5C6BC0)),
    Tool("tools", "Utilitários", Icons.Default.Build, Color(0xFF8D6E63)),
    Tool("sites", "Locais e\nhistórico", Icons.Default.Place, Color(0xFF26C6A6)),
)

@Composable
fun HomeScreen(go: (String) -> Unit) {
    val ctx = LocalContext.current
    var links by remember { mutableStateOf<List<LinkInfo>>(emptyList()) }
    var wifi by remember { mutableStateOf<WifiNow?>(null) }
    var pub by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        pub = NetUtils.publicIp()
        while (true) {
            links = NetUtils.allLinks(ctx).filter { it.ip != null }
            wifi = NetUtils.wifiNow(ctx)
            delay(2000)
        }
    }
    val auto = com.fninfohouse.rede.net.AutoSuite

    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 8.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 56.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item(span = { GridItemSpan(3) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("FN Rede", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { go("settings") }) { Icon(Icons.Default.Settings, "Configurações") }
            }
        }
        // local do atendimento
        item(span = { GridItemSpan(3) }) {
            val site = com.fninfohouse.rede.net.Sites.active
            Card(Modifier.fillMaxWidth().clickable { go("sites") }, colors = CardDefaults.cardColors(containerColor = Color(0xFF123B34))) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Place, null, tint = Color(0xFF26C6A6), modifier = Modifier.size(20.dp))
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(site?.name ?: "Identificando local...", fontWeight = FontWeight.Bold, maxLines = 1, fontSize = 14.sp)
                        Text(site?.address?.ifBlank { null } ?: "Tudo salvo automaticamente neste local", style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                    Text("Trocar", color = Color(0xFF26C6A6), fontSize = 12.sp)
                }
            }
        }
        // conexão (compacta)
        item(span = { GridItemSpan(3) }) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    val w = wifi
                    if (w != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(w.ssid, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, modifier = Modifier.weight(1f))
                            Text("${w.rssi} dBm", color = rssiColor(w.rssi), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                        Text("${w.band} • canal ${w.channel} • ${w.standard} • link ${w.linkMbps} Mbps", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else Text(if (links.isEmpty()) "Sem rede conectada" else "Sem Wi-Fi", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    val lan = links.firstOrNull { it.transport.startsWith("Ethernet") } ?: links.firstOrNull { it.transport == "Wi-Fi" } ?: links.firstOrNull()
                    Text(listOfNotNull(lan?.let { "${it.transport} ${it.ip}" }, lan?.gateway?.let { "gw $it" }, pub?.let { "público $it" }).joinToString(" • "),
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                    if (links.any { it.transport.startsWith("Ethernet") })
                        Text("Cabo USB Ethernet conectado", color = Color(0xFFFFCA28), fontSize = 11.sp)
                }
            }
        }
        // testes automáticos
        if (auto.running || auto.lastDone.isNotBlank()) item(span = { GridItemSpan(3) }) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF1B2A4A))) {
                Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    if (auto.running) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Testes automáticos: ${auto.step}", fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
                            Text("Parar", color = Color(0xFFEF5350), fontSize = 12.sp, modifier = Modifier.clickable { auto.cancel() })
                        }
                        LinearProgressIndicator(progress = { auto.progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    } else {
                        Text(auto.lastDone, fontSize = 12.sp)
                        auto.lastReport?.let { f ->
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                Text("Abrir relatório", color = Color(0xFF26C6A6), fontSize = 12.sp, modifier = Modifier.clickable { openPdf(ctx, f, false) })
                                Text("Enviar", color = Color(0xFF26C6A6), fontSize = 12.sp, modifier = Modifier.clickable { openPdf(ctx, f, true) })
                            }
                        }
                    }
                }
            }
        }
        items(TOOLS) { t ->
            Card(Modifier.fillMaxWidth().height(76.dp).clickable { go(t.route) }) {
                Box(Modifier.fillMaxSize()) {
                    if (t.order > 0) Text("${t.order}", fontSize = 10.sp, color = t.color, fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.TopStart).padding(start = 6.dp, top = 3.dp))
                    Column(Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(t.icon, null, tint = t.color, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.height(2.dp))
                        Text(t.title, fontSize = 11.5.sp, lineHeight = 13.sp, textAlign = TextAlign.Center, maxLines = 2)
                    }
                }
            }
        }
        item(span = { GridItemSpan(3) }) { Spacer(Modifier.navigationBarsPadding()) }
    }
}
