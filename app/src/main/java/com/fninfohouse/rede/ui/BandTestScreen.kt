package com.fninfohouse.rede.ui

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fninfohouse.rede.net.*
import com.fninfohouse.rede.walk.rssiColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Compara 2.4 GHz x 5 GHz sem pedir senha: testa a faixa atual, você troca para a outra
 * (pelo Wi-Fi do Android) e o app detecta a troca e testa de novo sozinho.
 */
@Composable
fun BandTestScreen(onBack: () -> Unit, onBrowse: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var now by remember { mutableStateOf(NetUtils.wifiNow(ctx)) }
    var aps by remember { mutableStateOf(Session.lastAps) }
    var step by remember { mutableStateOf("") }
    var live by remember { mutableDoubleStateOf(0.0) }
    var running by remember { mutableStateOf(false) }
    var auto by remember { mutableStateOf(true) }
    val results = remember { mutableStateListOf<BandResult>().apply { addAll(Session.bandTest) } }

    fun test() {
        if (running) return
        running = true
        scope.launch {
            val r = BandTest.runCurrent(ctx, { step = it }, { live = it })
            if (r == null) step = "Conecte o celular a um Wi-Fi para testar."
            else {
                results.removeAll { it.band == r.band }
                results += r
                Session.bandTest = results.sortedBy { it.band }
                val other = if (r.band == "2.4 GHz") "5 GHz" else "2.4 GHz"
                step = if (results.none { it.band == other }) "Pronto. Agora conecte na rede de $other: o teste começa sozinho." else "Comparação concluída."
            }
            running = false
        }
    }

    LaunchedEffect(Unit) {
        WifiScan.scan(ctx).first.takeIf { it.isNotEmpty() }?.let { aps = it; Session.lastAps = it }
        var lastBssid = NetUtils.wifiNow(ctx)?.bssid
        while (true) {
            delay(2000)
            val w = NetUtils.wifiNow(ctx)
            now = w
            // trocou de faixa/rede: testa automaticamente a faixa que ainda falta
            if (auto && !running && w != null && w.bssid != lastBssid && results.isNotEmpty() && results.none { it.band == w.band }) {
                delay(3000) // espera a conexão estabilizar
                test()
            }
            lastBssid = w?.bssid
        }
    }

    val cur = now
    val ssid = cur?.ssid ?: ""
    val sameName24 = aps.filter { it.ssid == ssid && it.band == "2.4 GHz" }
    val sameName5 = aps.filter { it.ssid == ssid && it.band == "5 GHz" }
    val missingBand = when {
        results.none { it.band == "2.4 GHz" } && results.any { it.band == "5 GHz" } -> "2.4 GHz"
        results.none { it.band == "5 GHz" } && results.any { it.band == "2.4 GHz" } -> "5 GHz"
        else -> null
    }
    // redes da outra faixa que parecem ser do mesmo roteador (ex.: "Casa" e "Casa_5G")
    val candidates = missingBand?.let { b ->
        val root = ssid.lowercase().replace(Regex("[-_ ]?(5g|5ghz|2g|2\\.4|2\\.4g|2\\.4ghz)$"), "")
        aps.filter { it.band == b && root.length >= 3 && it.ssid.lowercase().startsWith(root) }.distinctBy { it.ssid }
    } ?: emptyList()

    Screen("Testar 2.4 GHz x 5 GHz", onBack) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            SectionCard("Conectado agora") {
                if (cur == null) Text("Sem Wi-Fi. Conecte o celular à rede do cliente.")
                else {
                    InfoRow("Rede", cur.ssid)
                    InfoRow("Faixa / canal", "${cur.band} • canal ${cur.channel}", if (cur.band == "5 GHz") Color(0xFF42A5F5) else Color(0xFF66BB6A))
                    InfoRow("Sinal", "${cur.rssi} dBm (${NetUtils.rssiQuality(cur.rssi)})", rssiColor(cur.rssi))
                    InfoRow("Taxa do link", "${cur.linkMbps} Mbps")
                }
            }
            Button(enabled = !running && cur != null, onClick = { test() }, modifier = Modifier.fillMaxWidth()) {
                Text(if (running) "Testando..." else "Testar ${cur?.band ?: ""} agora")
            }
            if (running) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
                Text("%.1f Mbps".format(live), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.CenterHorizontally))
            }
            if (step.isNotBlank()) Text(step, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 6.dp))

            missingBand?.let { b ->
                SectionCard("Próximo passo: conectar em $b") {
                    if (candidates.isNotEmpty()) Text("Rede(s) de $b encontradas: " + candidates.joinToString { "${it.ssid} (${it.rssi} dBm)" }, fontSize = 13.sp)
                    else if ((b == "5 GHz" && sameName5.isNotEmpty()) || (b == "2.4 GHz" && sameName24.isNotEmpty()))
                        Text("O roteador usa o mesmo nome (\"$ssid\") nas duas faixas e o celular escolhe sozinho. Para testar separado: separe os nomes no painel do roteador (ex.: \"$ssid\" e \"${ssid}_5G\") ou afaste-se/aproxime-se do roteador.", fontSize = 13.sp)
                    else Text("Nenhuma rede de $b deste roteador foi vista aqui (o 5 GHz alcança menos; aproxime-se do roteador).", fontSize = 13.sp)
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(onClick = {
                            val i = if (Build.VERSION.SDK_INT >= 29) Intent(Settings.Panel.ACTION_WIFI) else Intent(Settings.ACTION_WIFI_SETTINGS)
                            try { ctx.startActivity(i) } catch (_: Exception) { ctx.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
                        }, modifier = Modifier.weight(1f)) { Text("Trocar Wi-Fi", fontSize = 13.sp) }
                        NetUtils.activeLink(ctx)?.gateway?.let { gw ->
                            OutlinedButton(onClick = { onBrowse("http://$gw") }, modifier = Modifier.weight(1f)) { Text("Painel do roteador", fontSize = 13.sp) }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(auto, { auto = it }); Text("Testar automaticamente ao trocar de faixa", fontSize = 12.sp)
                    }
                }
            }

            if (results.isNotEmpty()) SectionCard("Comparação") {
                val sorted = results.sortedBy { it.band }
                Row(Modifier.fillMaxWidth()) {
                    Text("", Modifier.weight(0.34f))
                    sorted.forEach { Text(it.band, Modifier.weight(0.33f), fontWeight = FontWeight.Bold) }
                }
                CmpLine("Rede", sorted) { it.ssid }
                CmpLine("Canal", sorted) { "${it.channel}" }
                CmpLine("Sinal", sorted) { it.rssi?.let { r -> "$r dBm" } ?: "-" }
                CmpLine("Taxa do link", sorted) { it.linkMbps?.let { l -> "$l Mbps" } ?: "-" }
                CmpLine("Download", sorted) { it.downMbps?.let { d -> "%.1f Mbps".format(d) } ?: "-" }
                CmpLine("Upload", sorted) { it.upMbps?.let { d -> "%.1f Mbps".format(d) } ?: "-" }
                CmpLine("Ping internet", sorted) { it.pingMs?.let { p -> "%.0f ms".format(p) } ?: "-" }
                CmpLine("Roteador", sorted) { it.gwMs?.let { g -> "%.0f ms / %d%%".format(g, it.lossPct ?: 0) } ?: "-" }
                sorted.filter { it.error != null }.forEach { Text("${it.band}: ${it.error}", fontSize = 12.sp, color = Color(0xFFFFCA28)) }
                if (sorted.size == 2) Text(verdict(sorted), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                TextButton(onClick = { results.clear(); Session.bandTest = emptyList(); step = "" }) { Text("Refazer comparação", fontSize = 12.sp) }
            }
            Text("Os testes ficam salvos no local do atendimento e entram no relatório PDF.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
        }
    }
}

private fun verdict(r: List<BandResult>): String {
    val a = r.firstOrNull { it.band == "2.4 GHz" }; val b = r.firstOrNull { it.band == "5 GHz" }
    if (a == null || b == null) return ""
    val da = a.downMbps ?: 0.0; val db = b.downMbps ?: 0.0
    return when {
        db > da * 1.3 -> "5 GHz está %.0f%% mais rápido aqui. Use 5 GHz para TV, PC e celulares neste ponto.".format((db / maxOf(da, 0.1) - 1) * 100)
        da > db * 1.3 -> "2.4 GHz está mais rápido aqui (distância/paredes enfraquecem o 5 GHz). Considere um ponto de acesso mais perto."
        (a.gwMs ?: 0.0) > (b.gwMs ?: 0.0) * 2 -> "Velocidades parecidas, mas o 2.4 GHz responde pior (congestionado). Troque o canal do 2.4."
        else -> "Desempenho parecido nas duas faixas neste ponto."
    }
}

@Composable
private fun CmpLine(label: String, results: List<BandResult>, v: (BandResult) -> String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, Modifier.weight(0.34f), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        results.forEach { Text(v(it), Modifier.weight(0.33f), fontSize = 12.sp, maxLines = 1) }
    }
}
