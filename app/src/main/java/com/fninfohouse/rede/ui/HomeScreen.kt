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
import com.fninfohouse.rede.net.LinkInfo
import com.fninfohouse.rede.net.NetUtils
import com.fninfohouse.rede.net.WifiNow
import com.fninfohouse.rede.walk.rssiColor
import kotlinx.coroutines.delay

private data class Tool(val route: String, val title: String, val icon: ImageVector, val color: Color)

private val TOOLS = listOf(
    Tool("diag", "Diagnóstico", Icons.Default.HealthAndSafety, Color(0xFF26C6A6)),
    Tool("chat", "Agente IA", Icons.Default.SmartToy, Color(0xFFAB47BC)),
    Tool("scan", "Dispositivos", Icons.Default.Devices, Color(0xFF42A5F5)),
    Tool("cams", "Câmeras / DVR", Icons.Default.Videocam, Color(0xFF29B6F6)),
    Tool("wifi", "Redes Wi-Fi", Icons.Default.Wifi, Color(0xFF66BB6A)),
    Tool("band", "Testar 2.4 x 5G", Icons.Default.CompareArrows, Color(0xFF9CCC65)),
    Tool("walk", "Análise de Cobertura Wi-Fi", Icons.Default.CameraAlt, Color(0xFFFF7043)),
    Tool("speed", "Velocidade", Icons.Default.Speed, Color(0xFFFFCA28)),
    Tool("coverage", "Mapa de cobertura", Icons.Default.Map, Color(0xFF42A5F5)),
    Tool("monitor", "Monitor de quedas", Icons.Default.MonitorHeart, Color(0xFFEC407A)),
    Tool("ping", "Ping", Icons.Default.NetworkPing, Color(0xFF26A69A)),
    Tool("ports?ip=", "Portas", Icons.Default.Security, Color(0xFFEF5350)),
    Tool("browser?url=", "Navegador PC", Icons.Default.Computer, Color(0xFF5C6BC0)),
    Tool("tools", "Utilitários", Icons.Default.Build, Color(0xFF8D6E63)),
    Tool("report", "Relatório PDF", Icons.Default.PictureAsPdf, Color(0xFFEF5350)),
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
            links = NetUtils.allLinks(ctx)
            wifi = NetUtils.wifiNow(ctx)
            delay(2000)
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 8.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(span = { GridItemSpan(3) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("FN Rede", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { go("settings") }) { Icon(Icons.Default.Settings, "Configurações") }
            }
        }
        item(span = { GridItemSpan(3) }) {
            val site = com.fninfohouse.rede.net.Sites.active
            Card(Modifier.fillMaxWidth().clickable { go("sites") }, colors = CardDefaults.cardColors(containerColor = Color(0xFF123B34))) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Place, null, tint = Color(0xFF26C6A6))
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(site?.name ?: "Nenhum local ativo", fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(site?.let { listOf(it.address, "análises salvas automaticamente").filter { t -> t.isNotBlank() }.joinToString(" • ") }
                            ?: "Toque para criar o local do atendimento", style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                    Text("Trocar", color = Color(0xFF26C6A6), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        item(span = { GridItemSpan(3) }) {
            SectionCard("Conexão atual") {
                if (links.isEmpty()) Text("Sem rede conectada")
                links.forEach { l ->
                    InfoRow(l.transport, "${l.ip ?: "-"}/${l.prefix}", if (l.transport.startsWith("Ethernet")) Color(0xFFFFCA28) else Color.Unspecified)
                    if (l.gateway != null) InfoRow("  Gateway", l.gateway)
                }
                wifi?.let { w ->
                    InfoRow("Wi-Fi", w.ssid)
                    InfoRow("Sinal", "${w.rssi} dBm • ${NetUtils.rssiQuality(w.rssi)}", rssiColor(w.rssi))
                    InfoRow("Faixa / canal", "${w.band} • canal ${w.channel} • ${w.standard}")
                    InfoRow("Link", "${w.linkMbps} Mbps (tx ${w.txMbps} / rx ${w.rxMbps})")
                }
                InfoRow("IP público", pub ?: "...")
                if (links.any { it.transport.startsWith("Ethernet") })
                    Text("Adaptador USB Ethernet detectado. Use Velocidade para testar o cabo.", color = Color(0xFFFFCA28), style = MaterialTheme.typography.bodySmall)
            }
        }
        items(TOOLS) { t ->
            Card(Modifier.fillMaxWidth().aspectRatio(1.15f).clickable { go(t.route) }) {
                Column(Modifier.fillMaxSize().padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(t.icon, null, tint = t.color, modifier = Modifier.size(30.dp))
                    Spacer(Modifier.height(4.dp))
                    Text(t.title, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                }
            }
        }
    }
}
