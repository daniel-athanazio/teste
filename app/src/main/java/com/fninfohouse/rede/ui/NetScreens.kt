package com.fninfohouse.rede.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fninfohouse.rede.net.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

fun typeIcon(t: DevType): ImageVector = when (t) {
    DevType.SELF -> Icons.Default.PhoneAndroid
    DevType.ROUTER -> Icons.Default.Router
    DevType.CAMERA -> Icons.Default.Videocam
    DevType.PRINTER -> Icons.Default.Print
    DevType.TV -> Icons.Default.Tv
    DevType.APPLE -> Icons.Default.PhoneIphone
    DevType.PHONE -> Icons.Default.Smartphone
    DevType.PC_WIN -> Icons.Default.DesktopWindows
    DevType.LINUX -> Icons.Default.Storage
    DevType.IOT -> Icons.Default.Lightbulb
    DevType.UNKNOWN -> Icons.Default.DeviceUnknown
}

@Composable
fun ScannerScreen(onBack: () -> Unit, onPorts: (String) -> Unit, onBrowse: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf(Session.lastDevices) }
    var running by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var phase by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Device?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var filter by remember { mutableStateOf<DevType?>(null) }

    fun start() {
        running = true
        job = scope.launch {
            val r = Discovery.scan(ctx,
                onProgress = { d, t, p -> progress = if (t == 0) 0f else d.toFloat() / t; phase = p },
                onDevice = { devices = it })
            devices = r; Session.lastDevices = r; running = false
            if (r.isEmpty()) phase = "Conecte-se a uma rede Wi-Fi ou cabo para varrer."
        }
    }
    LaunchedEffect(Unit) { if (devices.isEmpty()) start() }

    Screen("Dispositivos na rede", onBack, actions = {
        if (running) IconButton(onClick = { job?.cancel(); running = false }) { Icon(Icons.Default.Stop, "Parar") }
        else IconButton(onClick = { start() }) { Icon(Icons.Default.Refresh, "Varrer") }
    }) {
        val link = remember { NetUtils.lanLink(ctx) }
        Text("${link?.transport ?: "-"} • ${link?.ip ?: "-"}/${link?.prefix ?: ""} • ${devices.size} dispositivos", style = MaterialTheme.typography.bodySmall)
        if (running) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
            Text(phase, style = MaterialTheme.typography.bodySmall)
        } else if (phase.isNotBlank() && devices.isEmpty()) Text(phase)

        val counts = devices.groupingBy { it.type }.eachCount()
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text("Todos") })
            counts.entries.sortedByDescending { it.value }.forEach { (t, n) ->
                FilterChip(selected = filter == t, onClick = { filter = if (filter == t) null else t },
                    label = { Text("$n") }, leadingIcon = { Icon(typeIcon(t), null, Modifier.size(16.dp)) })
            }
        }
        val shown = devices.filter { filter == null || it.type == filter }
        LazyColumn(Modifier.fillMaxSize()) {
            items(shown.filter { !it.otherSubnet }, key = { it.ip }) { d -> DeviceRow(d) { selected = d } }
            val other = shown.filter { it.otherSubnet }
            if (other.isNotEmpty()) {
                item {
                    Text("Fora da sua faixa de IP (achados por protocolo do fabricante)", fontWeight = FontWeight.Bold,
                        color = Color(0xFFFFCA28), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
                }
                items(other, key = { "o" + it.ip }) { d -> DeviceRow(d) { selected = d } }
            }
        }
    }

    selected?.let { d -> DeviceDialog(d, onClose = { selected = null }, onPorts = { selected = null; onPorts(d.ip) }, onBrowse = { selected = null; onBrowse(it) }) }
}

@Composable
private fun DeviceRow(d: Device, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { Icon(typeIcon(d.type), null, tint = if (d.isGateway) Color(0xFFFFCA28) else MaterialTheme.colorScheme.primary) },
        headlineContent = { Text(d.displayName(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(listOfNotNull(d.ip, d.vendor, d.type.label, d.mac).joinToString(" • "), style = MaterialTheme.typography.bodySmall, maxLines = 2)
        },
        trailingContent = { if (d.openPorts.isNotEmpty()) Text("${d.openPorts.size}p", style = MaterialTheme.typography.labelSmall) }
    )
    HorizontalDivider()
}

@Composable
fun DeviceDialog(d: Device, onClose: () -> Unit, onPorts: () -> Unit, onBrowse: (String) -> Unit) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    var panels by remember { mutableStateOf<List<PanelUrl>?>(null) }
    var probing by remember { mutableStateOf(false) }
    LaunchedEffect(d.ip) {
        if (!d.otherSubnet && !d.isSelf) {
            probing = true
            panels = PanelProbe.find(d.ip, d.openPorts, d.httpPort, NetUtils.lanLink(ctx)?.network)
            probing = false
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(typeIcon(d.type), null) },
        title = { Text(d.displayName(), maxLines = 2) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                InfoRow("IP", d.ip)
                InfoRow("Tipo", d.type.label)
                d.vendor?.let { InfoRow("Marca", it) }
                d.model?.let { InfoRow("Modelo", it) }
                d.mac?.let { InfoRow("MAC", it) }
                d.serial?.let { InfoRow("Serial", it) }
                d.firmware?.let { InfoRow("Firmware", it) }
                d.hostname?.let { InfoRow("Hostname", it) }
                d.httpTitle?.let { InfoRow("Página web", it) }
                if (d.services.isNotEmpty()) InfoRow("Serviços", d.services.joinToString(", "))
                InfoRow("Portas abertas", if (d.openPorts.isEmpty()) "-" else d.openPorts.joinToString(", "))
                d.note?.let { Text(it, color = Color(0xFFFFCA28), style = MaterialTheme.typography.bodySmall) }
                if (d.otherSubnet) Text("Este equipamento está em outra faixa de IP. Para acessar o painel, mude o IP dele (no programa do fabricante) ou configure um IP fixo da mesma faixa num PC.",
                    color = Color(0xFFFFCA28), style = MaterialTheme.typography.bodySmall)
                val risky = d.openPorts.map { PortScanner.info(it) }.filter { it.risk == Risk.HIGH }
                if (risky.isNotEmpty()) Text("⚠ Portas de risco: " + risky.joinToString { "${it.port} ${it.service}" }, color = Color(0xFFEF5350), style = MaterialTheme.typography.bodySmall)

                if (!d.otherSubnet && !d.isSelf) {
                    Spacer(Modifier.height(8.dp))
                    Text("Painel web", fontWeight = FontWeight.Bold)
                    when {
                        probing -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Text("  procurando painel...", style = MaterialTheme.typography.bodySmall)
                        }
                        panels.isNullOrEmpty() -> Text("Nenhum painel web respondeu neste aparelho.", style = MaterialTheme.typography.bodySmall)
                        else -> panels!!.take(5).forEach { p ->
                            val ok = p.code in 200..399 || p.code == 401 || p.code == 403
                            OutlinedButton(onClick = { onBrowse(p.url) }, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), contentPadding = PaddingValues(8.dp)) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text(p.url.removePrefix("http://"), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text((p.title ?: "") + "  [${if (p.code == 401) "pede login" else if (ok) "ok" else "erro ${p.code}"}]",
                                        fontSize = 10.sp, color = if (ok) Color(0xFF66BB6A) else Color(0xFFEF5350), maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row {
                if (d.mac != null) TextButton(onClick = { clip.setText(AnnotatedString(d.mac!!)) }) { Text("Copiar MAC") }
                if (!d.otherSubnet && !d.isSelf) TextButton(onClick = {
                    MonitorState.add(d.ip, d.displayName(), d.openPorts.firstOrNull())
                    android.widget.Toast.makeText(ctx, "Adicionado ao Monitor de quedas", android.widget.Toast.LENGTH_SHORT).show()
                }) { Text("Monitorar") }
                if (!d.otherSubnet) TextButton(onClick = onPorts) { Text("Portas") }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Fechar") } }
    )
}

/** Busca só por protocolos de fabricante: rápida e acha IP de outra faixa. */
@Composable
fun CamsScreen(onBack: () -> Unit, onBrowse: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<Device>>(emptyList()) }
    var running by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Device?>(null) }
    fun run() {
        running = true
        scope.launch {
            val wm = ctx.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)
            val lock = wm?.createMulticastLock("fnrede-cam")?.apply { setReferenceCounted(false); acquire() }
            val link = NetUtils.lanLink(ctx)
            val mask = link?.let { if (it.prefix == 0) 0 else (-1 shl (32 - it.prefix)) } ?: 0
            val myNet = link?.ip?.let { NetUtils.ipToInt(it) and mask }
            try {
                list = CamDiscovery.all(ctx).map { f ->
                    Device(f.ip, name = f.model, vendor = f.vendor, model = f.model, type = f.type, mac = f.mac, serial = f.serial,
                        firmware = f.firmware, note = listOfNotNull(f.note, f.mask?.let { "Máscara $it • Gateway ${f.gateway ?: "-"}" }).joinToString("\n").ifBlank { null },
                        otherSubnet = myNet != null && (try { NetUtils.ipToInt(f.ip) and mask } catch (_: Exception) { -1 }) != myNet,
                        httpPort = f.httpPort).also { it.services += f.protocol }
                }.sortedBy { it.type.ordinal }
            } finally { lock?.release() }
            running = false
        }
    }
    LaunchedEffect(Unit) { run() }
    Screen("Câmeras, DVR e impressoras", onBack, actions = {
        IconButton(onClick = { run() }, enabled = !running) { Icon(Icons.Default.Refresh, "Buscar") }
    }) {
        Text("Busca igual ao IP Utility (Intelbras/Dahua), SADP (Hikvision), ONVIF e SNMP: mostra MAC e modelo, inclusive de equipamentos com IP de outra faixa.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (running) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp))
        if (!running && list.isEmpty()) Text("Nada encontrado. Verifique se está no mesmo switch/roteador dos equipamentos.", modifier = Modifier.padding(vertical = 8.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { it.ip + it.mac }) { d ->
                ListItem(
                    modifier = Modifier.clickable { selected = d },
                    leadingContent = { Icon(typeIcon(d.type), null, tint = if (d.otherSubnet) Color(0xFFFFCA28) else MaterialTheme.colorScheme.primary) },
                    headlineContent = { Text("${d.ip}  ${d.model ?: ""}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        Text(listOfNotNull(d.vendor, d.mac, d.services.joinToString(), if (d.otherSubnet) "outra faixa" else null).joinToString(" • "),
                            style = MaterialTheme.typography.bodySmall)
                    }
                )
                HorizontalDivider()
            }
        }
    }
    selected?.let { d -> DeviceDialog(d, onClose = { selected = null }, onPorts = { selected = null }, onBrowse = { selected = null; onBrowse(it) }) }
}

@Composable
fun PingScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf(NetUtils.activeLink(ctx)?.gateway ?: "8.8.8.8") }
    var count by remember { mutableStateOf("20") }
    val lines = remember { mutableStateListOf<String>() }
    var result by remember { mutableStateOf<PingResult?>(null) }
    var running by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    Screen("Ping", onBack) {
        OutlinedTextField(host, { host = it.trim() }, label = { Text("Host / IP") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Roteador" to (NetUtils.activeLink(ctx)?.gateway ?: ""), "Google" to "8.8.8.8", "Cloudflare" to "1.1.1.1").forEach { (n, h) ->
                AssistChip(onClick = { host = h }, label = { Text(n) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(count, { count = it.filter(Char::isDigit) }, label = { Text("Pacotes") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(100.dp))
            Spacer(Modifier.width(10.dp))
            Button(enabled = !running && host.isNotBlank(), onClick = {
                running = true; lines.clear(); result = null
                scope.launch {
                    result = NetUtils.ping(host, count.toIntOrNull()?.coerceIn(1, 500) ?: 20, 0.5) { l ->
                        scope.launch { lines += l; listState.animateScrollToItem(lines.size) }
                    }
                    running = false
                }
            }) { Text(if (running) "Pingando..." else "Iniciar") }
        }
        result?.let { r ->
            SectionCard("Resultado") {
                InfoRow("Recebidos", "${r.received}/${r.sent} (perda ${r.lossPct}%)", if (r.lossPct > 2) Color(0xFFEF5350) else Color(0xFF66BB6A))
                InfoRow("Mín / Méd / Máx", "%.1f / %.1f / %.1f ms".format(r.min, r.avg, r.max))
                InfoRow("Jitter", "%.1f ms".format(r.jitter))
            }
        }
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            items(lines) { Text(it, fontFamily = FontFamily.Monospace, fontSize = 10.sp) }
        }
    }
}

@Composable
fun PortsScreen(onBack: () -> Unit, ip: String?) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf(ip?.takeIf { it.isNotBlank() } ?: NetUtils.activeLink(ctx)?.gateway ?: "") }
    var mode by remember { mutableIntStateOf(0) }
    var custom by remember { mutableStateOf("1-1024") }
    val open = remember { mutableStateListOf<PortInfo>() }
    var progress by remember { mutableFloatStateOf(0f) }
    var running by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }

    Screen("Portas e vulnerabilidades", onBack) {
        OutlinedTextField(host, { host = it.trim() }, label = { Text("IP do dispositivo") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(mode == 0, { mode = 0 }, { Text("Principais (${PortScanner.TOP_PORTS.size})") })
            FilterChip(mode == 1, { mode = 1 }, { Text("1-1024") })
            FilterChip(mode == 2, { mode = 2 }, { Text("Personalizado") })
        }
        if (mode == 2) OutlinedTextField(custom, { custom = it }, label = { Text("Ex.: 80,443,8000-8100") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(enabled = !running && host.isNotBlank(), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), onClick = {
            val ports = when (mode) { 0 -> PortScanner.TOP_PORTS; 1 -> (1..1024).toList(); else -> PortScanner.parsePorts(custom) }
            open.clear(); running = true; done = false; progress = 0f
            scope.launch {
                val net = NetUtils.lanLink(ctx)?.network
                val r = PortScanner.scan(host, ports, 500, net, { d, t -> progress = d.toFloat() / t }, { })
                open.addAll(r); Session.lastPorts = Pair(host, r)
                running = false; done = true
            }
        }) { Text(if (running) "Verificando..." else "Verificar portas") }
        if (running) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        if (done) {
            val high = open.count { it.risk == Risk.HIGH }
            Text(
                if (open.isEmpty()) "Nenhuma porta aberta encontrada." else "${open.size} porta(s) aberta(s), $high de risco alto.",
                fontWeight = FontWeight.Bold, color = if (high > 0) Color(0xFFEF5350) else Color(0xFF66BB6A),
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(open) { p ->
                val c = when (p.risk) { Risk.HIGH -> Color(0xFFEF5350); Risk.MEDIUM -> Color(0xFFFFCA28); Risk.LOW -> Color(0xFF66BB6A) }
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${p.port}", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.width(64.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.service, fontWeight = FontWeight.SemiBold)
                            Text(p.risk.label, color = c, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Text(p.advice, style = MaterialTheme.typography.bodySmall)
                }
            }
            item {
                Text("Use apenas em redes suas ou de clientes que autorizaram a verificação.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 10.dp))
            }
        }
    }
}
