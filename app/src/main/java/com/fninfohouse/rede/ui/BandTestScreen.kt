package com.fninfohouse.rede.ui

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fninfohouse.rede.ai.Prefs
import com.fninfohouse.rede.net.*
import com.fninfohouse.rede.walk.rssiColor
import kotlinx.coroutines.launch

/** Conecta separadamente na faixa 2.4 GHz e na 5 GHz da mesma rede e compara. */
@Composable
fun BandTestScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var aps by remember { mutableStateOf(Session.lastAps) }
    var ssid by remember { mutableStateOf(NetUtils.wifiNow(ctx)?.ssid ?: "") }
    var pass by remember { mutableStateOf("") }
    var step by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    val results = remember { mutableStateListOf<BandResult>().apply { addAll(Session.bandTest) } }

    LaunchedEffect(Unit) { aps = WifiScan.scan(ctx).first.also { Session.lastAps = it } }
    LaunchedEffect(ssid) { pass = Prefs.get(ctx, "pw_$ssid") }

    val ssids = aps.map { it.ssid }.filter { !it.startsWith("(") }.distinct()
    val mine = aps.filter { it.ssid == ssid }
    val ap24 = mine.filter { it.band == "2.4 GHz" }.maxByOrNull { it.rssi }
    val ap5 = mine.filter { it.band == "5 GHz" }.maxByOrNull { it.rssi }

    fun runTest(list: List<Ap>) {
        if (Build.VERSION.SDK_INT < 29) { step = "Requer Android 10 ou superior."; return }
        Prefs.put(ctx, "pw_$ssid", pass)
        running = true
        scope.launch {
            for (ap in list) {
                val r = BandTest.test(ctx, ap, pass) { step = it }
                results.removeAll { it.band == r.band && it.ssid == r.ssid }
                results += r
            }
            Session.bandTest = results.toList()
            step = "Concluído. O celular volta para a rede normal sozinho."
            running = false
        }
    }

    Screen("Testar 2.4 GHz x 5 GHz", onBack) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Escolha a rede. O app conecta em cada faixa separadamente (pelo BSSID) e mede sinal, taxa, resposta do roteador e download. O Android vai pedir para confirmar a conexão.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ssids.take(15).forEach { s -> FilterChip(s == ssid, { ssid = s }, { Text(s, maxLines = 1) }) }
            }
            SectionCard(ssid.ifBlank { "Nenhuma rede escolhida" }) {
                InfoRow("2.4 GHz", ap24?.let { "canal ${it.channel} • ${it.rssi} dBm" } ?: "não encontrada", ap24?.let { rssiColor(it.rssi) } ?: Color.Gray)
                InfoRow("5 GHz", ap5?.let { "canal ${it.channel} • ${it.rssi} dBm" } ?: "não encontrada", ap5?.let { rssiColor(it.rssi) } ?: Color.Gray)
                if (mine.firstOrNull()?.security != "Aberta")
                    OutlinedTextField(pass, { pass = it }, label = { Text("Senha do Wi-Fi") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(enabled = !running && ap24 != null, onClick = { runTest(listOfNotNull(ap24)) }, modifier = Modifier.weight(1f)) { Text("Só 2.4") }
                OutlinedButton(enabled = !running && ap5 != null, onClick = { runTest(listOfNotNull(ap5)) }, modifier = Modifier.weight(1f)) { Text("Só 5G") }
                Button(enabled = !running && (ap24 != null || ap5 != null), onClick = { runTest(listOfNotNull(ap24, ap5)) }, modifier = Modifier.weight(1.2f)) { Text("Ambas") }
            }
            if (running) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
            if (step.isNotBlank()) Text(step, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 4.dp))

            if (results.isNotEmpty()) {
                SectionCard("Comparação") {
                    Row(Modifier.fillMaxWidth()) {
                        Text("", Modifier.weight(0.34f))
                        results.forEach { Text(it.band, Modifier.weight(0.33f), fontWeight = FontWeight.Bold) }
                    }
                    val line: @Composable (String, (BandResult) -> String) -> Unit = { label, v -> CmpLine(label, results, v) }
                    line("Canal") { "${it.channel}" }
                    line("Sinal") { it.rssi?.let { r -> "$r dBm" } ?: "-" }
                    line("Taxa do link") { it.linkMbps?.let { l -> "$l Mbps" } ?: "-" }
                    line("Roteador") { it.gwMs?.let { g -> "%.0f ms".format(g) } ?: "-" }
                    line("Perda") { it.lossPct?.let { l -> "$l%" } ?: "-" }
                    line("Download") { it.downMbps?.let { d -> "%.1f Mbps".format(d) } ?: "-" }
                    results.filter { it.error != null }.forEach { Text("${it.band}: ${it.error}", style = MaterialTheme.typography.bodySmall, color = Color(0xFFFFCA28)) }
                    if (results.size == 2) Text(verdict(results), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                }
            }
            TextButton(onClick = {
                val i = if (Build.VERSION.SDK_INT >= 29) Intent(Settings.Panel.ACTION_WIFI) else Intent(Settings.ACTION_WIFI_SETTINGS)
                try { ctx.startActivity(i) } catch (_: Exception) { }
            }) { Text("Abrir Wi-Fi do Android para trocar de rede manualmente") }
        }
    }
}

private fun verdict(r: List<BandResult>): String {
    val a = r.firstOrNull { it.band == "2.4 GHz" }; val b = r.firstOrNull { it.band == "5 GHz" }
    if (a == null || b == null) return ""
    val da = a.downMbps ?: 0.0; val db = b.downMbps ?: 0.0
    return when {
        b.rssi != null && b.rssi < -75 -> "Neste ponto o 5 GHz está fraco: use o 2.4 GHz aqui ou coloque um repetidor."
        db > da * 1.3 -> "O 5 GHz é mais rápido aqui. Prefira 5 GHz para TV, PC e celulares neste local."
        da > db * 1.3 -> "O 2.4 GHz está melhor aqui (provável distância/paredes). Considere um ponto de acesso mais próximo."
        (a.gwMs ?: 0.0) > (b.gwMs ?: 0.0) * 2 -> "Respostas mais estáveis no 5 GHz; o 2.4 GHz deve estar congestionado. Troque o canal do 2.4."
        else -> "Desempenho parecido nas duas faixas neste ponto."
    }
}

@Composable
private fun CmpLine(label: String, results: List<BandResult>, v: (BandResult) -> String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, Modifier.weight(0.34f), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        results.forEach { Text(v(it), Modifier.weight(0.33f), fontSize = 12.sp) }
    }
}
