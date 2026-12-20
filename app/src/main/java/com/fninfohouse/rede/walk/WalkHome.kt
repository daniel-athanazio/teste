package com.fninfohouse.rede.walk

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fninfohouse.rede.ai.Prefs
import com.fninfohouse.rede.net.Session
import com.fninfohouse.rede.net.Sites
import com.fninfohouse.rede.ui.Screen
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Início da Análise de Cobertura Wi-Fi: análises salvas deste local + calibração. */
@Composable
fun WalkHome(onBack: () -> Unit, onStart: () -> Unit, onOpen: (WalkData) -> Unit) {
    var list by remember { mutableStateOf(Session.walks.filter { it.points.size > 1 }.reversed()) }
    var del by remember { mutableStateOf<WalkData?>(null) }
    Screen("Análise de Cobertura Wi-Fi", onBack) {
        Text("Local: ${Sites.active?.name ?: "novo local (criado ao iniciar)"}", fontWeight = FontWeight.SemiBold)
        Text("Ande pelos cômodos com o celular em pé e a câmera para frente. O app mede sinal, resposta do roteador e taxa a cada passo e marca no mapa as áreas ruins, com fotos. Tudo é salvo automaticamente neste local.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = onStart, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) { Text("Iniciar nova análise") }
        CalibrateCard()
        if (list.isNotEmpty()) Text("Análises salvas neste local", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { it.id }) { w ->
                ListItem(
                    modifier = Modifier.clickable { onOpen(w) },
                    headlineContent = { Text("${SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR")).format(Date(w.startedAt))} • ${w.ssid} ${w.band}", maxLines = 1) },
                    supportingContent = {
                        val worst = w.points.minOf { it.q }
                        Text("${"%.0f".format(w.distance)} m • ${w.points.size} medições • pior qualidade $worst (${qualityLabel(worst)})", fontSize = 12.sp)
                    },
                    trailingContent = { IconButton(onClick = { del = w }) { Icon(Icons.Default.Delete, "Apagar") } }
                )
                HorizontalDivider()
            }
        }
    }
    del?.let { w ->
        AlertDialog(onDismissRequest = { del = null }, title = { Text("Apagar esta análise?") },
            text = { Text("O mapa e as fotos desta análise serão removidos.") },
            confirmButton = { TextButton(onClick = { WalkStore.delete(w); list = list.filter { it.id != w.id }; del = null }) { Text("Apagar", color = Color(0xFFEF5350)) } },
            dismissButton = { TextButton(onClick = { del = null }) { Text("Cancelar") } })
    }
}

/** Calibra o passo: ande uma distância conhecida e o app ajusta o cálculo de distância. */
@Composable
fun CalibrateCard() {
    val ctx = LocalContext.current
    var dist by remember { mutableStateOf("10") }
    var running by remember { mutableStateOf(false) }
    var steps by remember { mutableIntStateOf(0) }
    var msg by remember { mutableStateOf("Passo atual: ${"%.2f".format(Prefs.stepLen(ctx))} m") }
    val tracker = remember { PdrTracker(ctx, { Prefs.kWeinberg(ctx) }) { _, _, _ -> steps++ } }
    DisposableEffect(Unit) { onDispose { tracker.stop() } }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp)) {
            Text("Calibrar distância (recomendado)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text("Marque no chão uma distância conhecida (ex.: 10 m), toque Iniciar, ande normalmente segurando o celular como na análise e toque Parar no final.",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(dist, { dist = it.replace(',', '.') }, label = { Text("Metros") }, singleLine = true, modifier = Modifier.width(100.dp))
                Spacer(Modifier.width(8.dp))
                if (!running) Button(onClick = { steps = 0; tracker.stepFactors.clear(); tracker.start(); running = true; msg = "Andando... 0 passos" }) { Text("Iniciar") }
                else Button(onClick = {
                    tracker.stop(); running = false
                    val d = dist.toFloatOrNull() ?: 10f
                    val sum = tracker.stepFactors.sum()
                    if (steps < 5 || sum <= 0f) msg = "Poucos passos detectados ($steps). Ande pelo menos 5 m e tente de novo."
                    else {
                        val step = (d / steps).coerceIn(0.3f, 1.2f)
                        Prefs.saveCalibration(ctx, step, d / sum)
                        msg = "Calibrado: $steps passos, passo médio ${"%.2f".format(step)} m"
                    }
                }) { Text("Parar") }
            }
            Text(if (running) "Andando... $steps passos" else msg, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
        }
    }
}
