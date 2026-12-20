package com.fninfohouse.rede.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fninfohouse.rede.net.Site
import com.fninfohouse.rede.net.Sites
import kotlinx.coroutines.delay

/** Lista de locais/atendimentos. Cada um guarda suas próprias análises e relatórios. */
@Composable
fun SitesScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val ver = Sites.version
    val list = remember(ver) { Sites.list() }
    var editing by remember { mutableStateOf<Site?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Site?>(null) }

    Screen("Locais de atendimento", onBack) {
        Text("Cada local guarda as suas análises (Wi-Fi, cabo, velocidade, dispositivos, cobertura, monitor) e relatórios. Ao chegar num novo cliente, crie um novo local.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = { creating = true }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) { Text("Novo local / atendimento") }
        LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { it.id }) { s ->
                val isActive = Sites.active?.id == s.id
                ListItem(
                    modifier = Modifier.clickable { Sites.activate(s); onBack() },
                    leadingContent = { Icon(if (isActive) Icons.Default.CheckCircle else Icons.Default.Place, null, tint = if (isActive) Color(0xFF66BB6A) else MaterialTheme.colorScheme.primary) },
                    headlineContent = { Text(s.name, fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal, maxLines = 1) },
                    supportingContent = {
                        Text(listOf(s.address, s.dateText(), s.ssids.joinToString(", ")).filter { it.isNotBlank() }.joinToString(" • ") + "\n" + Sites.summary(s),
                            fontSize = 11.sp, maxLines = 3)
                    },
                    trailingContent = {
                        Row {
                            IconButton(onClick = { editing = s }) { Icon(Icons.Default.Edit, "Editar") }
                            IconButton(onClick = { deleting = s }) { Icon(Icons.Default.Delete, "Apagar") }
                        }
                    }
                )
                HorizontalDivider()
            }
        }
    }

    if (creating) SiteDialog(null, onDismiss = { creating = false }) { name, addr ->
        val h = Sites.here(ctx)
        Sites.create(name, addr, h.ssid, h.gateway, h.lat, h.lon); creating = false; onBack()
    }
    editing?.let { s ->
        SiteDialog(s, onDismiss = { editing = null }) { name, addr -> s.name = name.ifBlank { s.name }; s.address = addr; Sites.save(s); editing = null }
    }
    deleting?.let { s ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Apagar \"${s.name}\"?") },
            text = { Text("Todas as análises, fotos e relatórios deste local serão apagados.") },
            confirmButton = { TextButton(onClick = { Sites.delete(s); deleting = null }) { Text("Apagar", color = Color(0xFFEF5350)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } })
    }
}

@Composable
fun SiteDialog(s: Site?, suggested: String = "", onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var name by remember { mutableStateOf(s?.name ?: suggested) }
    var addr by remember { mutableStateOf(s?.address ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (s == null) "Novo local" else "Editar local") },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text("Cliente / nome do local") }, singleLine = true)
                OutlinedTextField(addr, { addr = it }, label = { Text("Endereço (opcional)") }, singleLine = true)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name, addr) }) { Text("Salvar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

/** Verifica, ao abrir o app, se você chegou num local diferente do atendimento ativo. */
object SiteCheck { val asked = mutableSetOf<String>() }

@Composable
fun SiteChangeWatcher() {
    val ctx = LocalContext.current
    var ask by remember { mutableStateOf<Sites.Here?>(null) }
    var match by remember { mutableStateOf<Site?>(null) }
    var creating by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(1500)
        while (true) {
            val h = Sites.here(ctx)
            val key = "${h.ssid}|${h.gateway}|${h.lat?.let { "%.3f".format(it) }}|${h.lon?.let { "%.3f".format(it) }}"
            val a = Sites.active
            val hasInfo = h.ssid != null || h.lat != null
            if (hasInfo && key !in SiteCheck.asked && ask == null) {
                if (a != null && Sites.matches(a, h)) {
                    Sites.learn(h)
                } else {
                    val m = Sites.findMatch(h)
                    if (a == null && m != null) { Sites.activate(m); SiteCheck.asked += key }
                    else { match = m?.takeIf { it.id != a?.id }; ask = h }
                }
            }
            delay(20_000)
        }
    }
    ask?.let { h ->
        val a = Sites.active
        val k = "${h.ssid}|${h.gateway}|${h.lat?.let { "%.3f".format(it) }}|${h.lon?.let { "%.3f".format(it) }}"
        if (creating) SiteDialog(null, suggested = h.ssid?.let { "Rede $it" } ?: "", onDismiss = { creating = false }) { name, addr ->
            Sites.create(name, addr, h.ssid, h.gateway, h.lat, h.lon); SiteCheck.asked += k; creating = false; ask = null
        } else AlertDialog(
            onDismissRequest = { SiteCheck.asked += k; ask = null },
            icon = { Icon(Icons.Default.Place, null) },
            title = { Text(if (a == null) "Novo local de atendimento" else "Você mudou de local?") },
            text = {
                Text((if (h.ssid != null) "Rede atual: ${h.ssid}. " else "") +
                    (if (a != null) "O atendimento ativo é \"${a.name}\". " else "") +
                    "Para não misturar redes e relatórios de clientes diferentes, as análises daqui devem ficar num local próprio.", fontSize = 13.sp)
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = { creating = true }) { Text("Criar novo local") }
                    match?.let { m -> TextButton(onClick = { Sites.activate(m); Sites.learn(h); SiteCheck.asked += k; ask = null }) { Text("Voltar para \"${m.name}\"") } }
                    if (a != null) TextButton(onClick = { Sites.learn(h); SiteCheck.asked += k; ask = null }) { Text("Continuar em \"${a.name}\"") }
                }
            }
        )
    }
}
