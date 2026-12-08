package com.fninfohouse.rede.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fninfohouse.rede.net.*
import kotlinx.coroutines.delay

@Composable
fun MonitorScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var ip by remember { mutableStateOf("") }
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        if (MonitorState.targets.isEmpty()) {
            NetUtils.lanLink(ctx)?.gateway?.let { MonitorState.add(it, "Roteador") }
            MonitorState.add("8.8.8.8", "Internet (Google)")
        }
        while (true) { delay(1000); tick = System.currentTimeMillis() }
    }
    val running = MonitorState.running

    Screen("Monitor de quedas", onBack) {
        Text("Testa cada aparelho a cada ${MonitorState.intervalSec}s em segundo plano. Depois de 3 falhas seguidas marca a queda, avisa e registra para o relatório.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!running) Button(onClick = {
                MonitorState.events.clear()
                MonitorState.targets.forEach { it.checks = 0; it.fails = 0; it.drops = 0; it.up = null; it.consecutive = 0; it.downSince = null; it.downTotalMs = 0; it.maxRtt = 0 }
                MonitorService.start(ctx)
            }, enabled = MonitorState.targets.isNotEmpty(), modifier = Modifier.weight(1f)) { Text("Iniciar") }
            else Button(onClick = { MonitorService.stop(ctx) }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828)), modifier = Modifier.weight(1f)) { Text("Parar") }
            OutlinedButton(onClick = {
                Session.lastDevices.filter { !it.isSelf && !it.otherSubnet }.forEach { d -> MonitorState.add(d.ip, d.displayName(), d.openPorts.firstOrNull()) }
            }, enabled = Session.lastDevices.isNotEmpty(), modifier = Modifier.weight(1f)) { Text("Todos do scanner", fontSize = 12.sp) }
        }
        if (Session.lastDevices.isEmpty()) Text("Dica: rode o scanner de Dispositivos para adicionar todos de uma vez, ou use \"Monitorar\" no aparelho.", style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(ip, { ip = it.trim() }, label = { Text("Adicionar IP") }, singleLine = true, modifier = Modifier.weight(1f))
            TextButton(onClick = { if (ip.isNotBlank()) { MonitorState.add(ip, ip); ip = "" } }) { Text("Adicionar") }
        }
        if (running) {
            val min = (tick - MonitorState.startedAt).coerceAtLeast(0) / 60000
            Text("Rodando há $min min • ${MonitorState.events.size} queda(s)", fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 4.dp))
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(MonitorState.targets.toList(), key = { it.ip }) { t ->
                val c = when (t.up) { true -> Color(0xFF66BB6A); false -> Color(0xFFEF5350); null -> Color.Gray }
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(c))
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(t.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text("${t.ip} • ${t.rtt?.let { "$it ms" } ?: if (t.up == false) "FORA DO AR" else "-"} • disp. ${"%.1f".format(t.availability())}% • ${t.drops} queda(s)",
                            style = MaterialTheme.typography.bodySmall, color = if (t.up == false) c else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!running) IconButton(onClick = { MonitorState.targets.remove(t) }) { Icon(Icons.Default.Close, "Remover") }
                }
                HorizontalDivider()
            }
            if (MonitorState.events.isNotEmpty()) {
                item { Text("Quedas registradas", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)) }
                items(MonitorState.events.toList().reversed()) { e ->
                    Text("${e.timeText()}  ${e.name} (${e.ip}) – fora ${e.durationText(if (tick > 0) tick else System.currentTimeMillis())}${if (e.end == null) " • ainda fora" else ""}",
                        style = MaterialTheme.typography.bodySmall, color = if (e.end == null) Color(0xFFEF5350) else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}
