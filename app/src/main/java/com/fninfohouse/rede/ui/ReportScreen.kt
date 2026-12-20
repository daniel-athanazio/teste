package com.fninfohouse.rede.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.fninfohouse.rede.ai.Prefs
import com.fninfohouse.rede.net.History
import com.fninfohouse.rede.net.Session
import com.fninfohouse.rede.net.Sites
import com.fninfohouse.rede.report.ReportInfo
import com.fninfohouse.rede.report.ReportPdf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

fun openPdf(ctx: Context, f: File, share: Boolean) {
    try {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        val i = if (share) Intent(Intent.ACTION_SEND).apply { type = "application/pdf"; putExtra(Intent.EXTRA_STREAM, uri) }
        else Intent(Intent.ACTION_VIEW).apply { setDataAndType(uri, "application/pdf") }
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(i, if (share) "Enviar relatório" else "Abrir relatório"))
    } catch (e: Exception) {
        android.widget.Toast.makeText(ctx, "Não foi possível abrir: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
    }
}

@Composable
fun ReportScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val site = Sites.active
    var client by remember { mutableStateOf(site?.name?.takeIf { !it.startsWith("Rede ") && !it.startsWith("Local ") } ?: "") }
    var place by remember { mutableStateOf(site?.address ?: "") }
    var tech by remember { mutableStateOf(Prefs.tech(ctx)) }
    var notes by remember { mutableStateOf("") }
    var diag by remember { mutableStateOf(true) }
    var speed by remember { mutableStateOf(true) }
    var wifi by remember { mutableStateOf(true) }
    var devs by remember { mutableStateOf(true) }
    var ports by remember { mutableStateOf(true) }
    var walk by remember { mutableStateOf(true) }
    var mon by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var last by remember { mutableStateOf<File?>(null) }
    var files by remember { mutableStateOf(listFiles(ctx)) }

    Screen("Relatório PDF", onBack) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            SectionCard("Dados do atendimento") {
                OutlinedTextField(client, { client = it }, label = { Text("Cliente") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(place, { place = it }, label = { Text("Local / endereço") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(tech, { tech = it }, label = { Text("Técnico") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(notes, { notes = it }, label = { Text("Observações") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            }
            SectionCard("Incluir no relatório") {
                Check("Diagnóstico", diag, Session.lastDiag != null) { diag = it }
                Check("Velocidade + histórico", speed, Session.lastSpeed != null || History.speeds(ctx).isNotEmpty() || Session.bandTest.isNotEmpty()) { speed = it }
                Check("Redes Wi-Fi e canais", wifi, Session.lastAps.isNotEmpty()) { wifi = it }
                Check("Dispositivos da rede", devs, Session.lastDevices.isNotEmpty()) { devs = it }
                Check("Verificação de portas", ports, Session.lastPorts != null) { ports = it }
                Check("Monitor de quedas", mon, com.fninfohouse.rede.net.MonitorState.startedAt > 0) { mon = it }
                Check("Análise de Cobertura Wi-Fi (mapas + fotos)", walk, Session.walks.any { it.points.isNotEmpty() }) { walk = it }
                Text("Itens em cinza ainda não foram medidos nesta sessão: rode o teste antes.", style = MaterialTheme.typography.bodySmall)
            }
            Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                busy = true
                Prefs.put(ctx, "tech", tech)
                scope.launch {
                    // guarda nome/endereço no local
                    Sites.ensure().let { s -> if (client.isNotBlank()) s.name = client; if (place.isNotBlank()) s.address = place; Sites.save(s) }
                    last = withContext(Dispatchers.IO) {
                        try {
                            ReportPdf.build(ctx, ReportInfo(client, place, tech, notes, Prefs.company(ctx), Prefs.phone(ctx), diag, speed, wifi, devs, ports, walk, mon))
                        } catch (e: Exception) { null }
                    }
                    files = listFiles(ctx); busy = false
                    if (last == null) android.widget.Toast.makeText(ctx, "Erro ao gerar o PDF", android.widget.Toast.LENGTH_LONG).show()
                }
            }) { Text(if (busy) "Gerando..." else "Gerar PDF") }
            last?.let { f ->
                Text("Salvo também em Downloads/FNRede.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { openPdf(ctx, f, false) }, Modifier.weight(1f)) { Text("Abrir") }
                    Button(onClick = { openPdf(ctx, f, true) }, Modifier.weight(1f)) { Text("Enviar (WhatsApp...)") }
                }
            }
            if (files.isNotEmpty()) {
                Text("Relatórios deste local", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
                files.forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(f.name.removePrefix("Relatorio_").removeSuffix(".pdf"), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        IconButton(onClick = { openPdf(ctx, f, false) }) { Icon(Icons.Default.OpenInNew, "Abrir") }
                        IconButton(onClick = { openPdf(ctx, f, true) }) { Icon(Icons.Default.Share, "Enviar") }
                        IconButton(onClick = { f.delete(); files = listFiles(ctx) }) { Icon(Icons.Default.Delete, "Apagar") }
                    }
                }
            }
        }
    }
}

private fun listFiles(@Suppress("UNUSED_PARAMETER") ctx: Context) = Sites.active?.let { File(Sites.dir(it), "reports").listFiles()?.sortedByDescending { f -> f.lastModified() } } ?: emptyList()

@Composable
private fun Check(label: String, value: Boolean, available: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(value && available, onChange, enabled = available)
        Text(label, color = if (available) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f))
    }
}
