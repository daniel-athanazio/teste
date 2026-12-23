package com.fninfohouse.rede.ui

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.net.http.SslError
import android.os.Environment
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.fninfohouse.rede.ai.ChatMsg
import com.fninfohouse.rede.ai.ClaudeClient
import com.fninfohouse.rede.ai.Prefs
import com.fninfohouse.rede.net.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

// ---------------- Diagnóstico ----------------
@Composable
fun DiagScreen(onBack: () -> Unit, onChat: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf(Session.lastDiag) }
    var step by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    fun run() { running = true; scope.launch { report = Diagnostics.run(ctx) { step = it }; running = false } }
    LaunchedEffect(Unit) { if (report == null) run() }

    Screen("Diagnóstico da rede", onBack) {
        if (running) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(step, style = MaterialTheme.typography.bodySmall) }
        report?.let { r ->
            Text(r.summary, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 8.dp))
            LazyColumn(Modifier.weight(1f)) {
                items(r.findings) { f ->
                    SectionCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(when (f.sev) { Sev.OK -> Icons.Default.CheckCircle; Sev.WARN -> Icons.Default.Warning; Sev.BAD -> Icons.Default.Error }, null, tint = sevColor(f.sev))
                            Spacer(Modifier.width(8.dp))
                            Text(f.title, fontWeight = FontWeight.Bold)
                        }
                        Text(f.detail, style = MaterialTheme.typography.bodySmall)
                        if (f.fix.isNotBlank()) Text("➜ " + f.fix, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { run() }, enabled = !running, modifier = Modifier.weight(1f)) { Text("Refazer") }
            Button(onClick = onChat, modifier = Modifier.weight(1f)) { Icon(Icons.Default.SmartToy, null); Text(" Perguntar à IA") }
        }
    }
}

// ---------------- Agente IA ----------------
@Composable
fun ChatScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val msgs = remember { chatHistory }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    fun send(text: String) {
        if (text.isBlank() || busy) return
        msgs += ChatMsg("user", text.trim()); input = ""; busy = true
        scope.launch {
            listState.animateScrollToItem(msgs.size)
            val context = withContext(Dispatchers.IO) { Session.contextText(ctx) }
            val ans = ClaudeClient.ask(ctx, msgs.toList(), context)
            msgs += ChatMsg("assistant", ans); busy = false
            listState.animateScrollToItem(msgs.size)
        }
    }

    Screen("Agente de Rede (IA)", onBack, actions = {
        IconButton(onClick = { msgs.clear() }) { Icon(Icons.Default.DeleteSweep, "Limpar") }
    }) {
        Text("O agente recebe automaticamente os resultados dos testes (diagnóstico, Wi-Fi, velocidade, dispositivos, portas, análise de cobertura).",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState) {
            if (msgs.isEmpty()) item {
                Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "Analise minha rede e diga o que melhorar",
                        "A internet está lenta, o que pode ser?",
                        "O Wi-Fi cai toda hora no quarto",
                        "Quais dispositivos da rede são um risco?",
                        "Onde coloco um repetidor?"
                    ).forEach { q -> SuggestionChip(onClick = { send(q) }, label = { Text(q) }) }
                }
            }
            items(msgs) { m ->
                val mine = m.role == "user"
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                    SelectionContainer {
                        Text(m.text, Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (mine) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surfaceVariant).padding(10.dp))
                    }
                }
            }
            if (busy) item { Text("Analisando...", style = MaterialTheme.typography.bodySmall) }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), placeholder = { Text("Descreva o problema...") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send(input) }))
            IconButton(onClick = { send(input) }, enabled = !busy) { Icon(Icons.AutoMirrored.Filled.Send, "Enviar") }
        }
    }
}

/** Mantém a conversa enquanto o app estiver aberto. */
private val chatHistory = mutableStateListOf<ChatMsg>()

// ---------------- Navegador modo PC ----------------
private const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(onBack: () -> Unit, start: String?) {
    val ctx = LocalContext.current
    val gw = remember { NetUtils.lanLink(ctx)?.gateway }
    var url by remember { mutableStateOf(start?.takeIf { it.isNotBlank() } ?: gw?.let { "http://$it" } ?: "http://192.168.0.1") }
    var desktop by remember { mutableStateOf(true) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var auth by remember { mutableStateOf<HttpAuthHandler?>(null) }
    var authHost by remember { mutableStateOf("") }
    var mobileUa by remember { mutableStateOf("") }

    fun go(u: String) {
        val full = if (u.startsWith("http://") || u.startsWith("https://")) u else "http://$u"
        url = full; web?.loadUrl(full)
    }

    BackHandler(enabled = web?.canGoBack() == true) { web?.goBack() }

    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, Modifier.size(40.dp)) { Icon(Icons.Default.Close, "Fechar") }
            androidx.compose.foundation.text.BasicTextField(
                url, { url = it }, singleLine = true,
                textStyle = LocalTextStyle.current.copy(fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { go(url) }),
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 12.dp, vertical = 9.dp)
            )
            IconButton(onClick = { web?.reload() }, Modifier.size(40.dp)) { Icon(Icons.Default.Refresh, "Recarregar") }
            Box {
                IconButton(onClick = { menu = true }, Modifier.size(40.dp)) { Icon(Icons.Default.MoreVert, "Mais") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(if (desktop) "✓ Modo PC" else "Modo PC") }, onClick = {
                        menu = false; desktop = !desktop
                        web?.settings?.userAgentString = if (desktop) DESKTOP_UA else mobileUa
                        web?.reload()
                    })
                    HorizontalDivider()
                    listOfNotNull(gw?.let { it to "Roteador ($it)" }, "192.168.0.1" to "192.168.0.1", "192.168.1.1" to "192.168.1.1",
                        "10.0.0.1" to "10.0.0.1", "192.168.100.1" to "192.168.100.1 (ONU)", "192.168.15.1" to "192.168.15.1 (Vivo)")
                        .distinctBy { it.first }.forEach { (ip, label) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; go("http://$ip") })
                        }
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Voltar página") }, onClick = { menu = false; web?.goBack() })
                    DropdownMenuItem(text = { Text("Limpar cookies/login") }, onClick = { menu = false; CookieManager.getInstance().removeAllCookies(null); web?.clearCache(true); web?.reload() })
                }
            }
        }
        if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        AndroidView(modifier = Modifier.fillMaxSize(), factory = { c ->
            WebView(c).apply {
                mobileUa = settings.userAgentString
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.setSupportZoom(true)
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                settings.javaScriptCanOpenWindowsAutomatically = true
                settings.setSupportMultipleWindows(false)
                settings.userAgentString = DESKTOP_UA
                CookieManager.getInstance().setAcceptCookie(true)
                if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    try {
                        androidx.webkit.WebViewCompat.addDocumentStartJavaScript(this,
                            "try{if(navigator.userAgent.indexOf('Windows')>=0){Object.defineProperty(navigator,'platform',{get:function(){return 'Win32'}});" +
                            "Object.defineProperty(navigator,'maxTouchPoints',{get:function(){return 0}});window.ontouchstart=undefined;delete window.ontouchstart;}}catch(e){}",
                            setOf("*"))
                    } catch (_: Exception) { }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) { progress = newProgress }
                }
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, u: String?) {
                        u?.let { url = it }
                        if (desktop) view.evaluateJavascript(
                            "(function(){var m=document.querySelector('meta[name=viewport]');if(m){m.setAttribute('content','width=1280');}})()", null)
                    }
                    @SuppressLint("WebViewClientOnReceivedSslError")
                    override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler, error: SslError?) {
                        handler.proceed() // painéis de roteador usam certificado autoassinado
                    }
                    override fun onReceivedHttpAuthRequest(view: WebView?, handler: HttpAuthHandler, host: String?, realm: String?) {
                        authHost = host ?: ""; auth = handler
                    }
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
                }
                setDownloadListener { dUrl, ua, cd, mime, _ ->
                    try {
                        val name = URLUtil.guessFileName(dUrl, cd, mime)
                        val req = DownloadManager.Request(Uri.parse(dUrl))
                            .addRequestHeader("User-Agent", ua)
                            .addRequestHeader("Cookie", CookieManager.getInstance().getCookie(dUrl) ?: "")
                            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                        (c.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
                        android.widget.Toast.makeText(c, "Baixando $name", android.widget.Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        android.widget.Toast.makeText(c, "Não foi possível baixar: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
                loadUrl(url)
                web = this
            }
        })
    }

    auth?.let { h ->
        var user by remember { mutableStateOf("admin") }
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { h.cancel(); auth = null },
            title = { Text("Login em $authHost") },
            text = {
                Column {
                    OutlinedTextField(user, { user = it }, label = { Text("Usuário") }, singleLine = true)
                    OutlinedTextField(pass, { pass = it }, label = { Text("Senha") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                }
            },
            confirmButton = { TextButton(onClick = { h.proceed(user, pass); auth = null }) { Text("Entrar") } },
            dismissButton = { TextButton(onClick = { h.cancel(); auth = null }) { Text("Cancelar") } }
        )
    }
}

// ---------------- Utilitários ----------------
@Composable
fun ToolsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Screen("Utilitários", onBack) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            // DNS
            var name by remember { mutableStateOf("google.com") }
            var dnsOut by remember { mutableStateOf("") }
            SectionCard("Consulta DNS") {
                OutlinedTextField(name, { name = it.trim() }, label = { Text("Domínio") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(onClick = { scope.launch { dnsOut = NetUtils.dnsResolve(name)?.let { "${it.first} ms\n" + it.second.joinToString("\n") } ?: "Não resolveu" } }) { Text("Consultar") }
                if (dnsOut.isNotBlank()) Text(dnsOut, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }

            // Traceroute
            var trHost by remember { mutableStateOf("8.8.8.8") }
            val hops = remember { mutableStateListOf<String>() }
            var trRun by remember { mutableStateOf(false) }
            SectionCard("Traceroute (rota até o destino)") {
                OutlinedTextField(trHost, { trHost = it.trim() }, label = { Text("Destino") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(enabled = !trRun, onClick = {
                    hops.clear(); trRun = true
                    scope.launch { traceroute(trHost) { hops += it }; trRun = false }
                }) { Text(if (trRun) "Rastreando..." else "Iniciar") }
                hops.forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
            }

            // Wake on LAN
            var mac by remember { mutableStateOf("") }
            var wolMsg by remember { mutableStateOf("") }
            SectionCard("Ligar PC pela rede (Wake-on-LAN)") {
                OutlinedTextField(mac, { mac = it }, label = { Text("MAC do PC (AA:BB:CC:DD:EE:FF)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(onClick = { scope.launch { wolMsg = wakeOnLan(ctx, mac) } }) { Text("Enviar pacote mágico") }
                if (wolMsg.isNotBlank()) Text(wolMsg)
            }

            // Calculadora de sub-rede
            var cidr by remember { mutableStateOf(NetUtils.lanLink(ctx)?.let { "${it.ip}/${it.prefix}" } ?: "192.168.0.10/24") }
            SectionCard("Calculadora de sub-rede") {
                OutlinedTextField(cidr, { cidr = it.trim() }, label = { Text("IP/prefixo") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                subnetInfo(cidr)?.forEach { (k, v) -> InfoRow(k, v) } ?: Text("Formato inválido")
            }
        }
    }
}

private fun subnetInfo(cidr: String): List<Pair<String, String>>? = try {
    val (ip, pf) = cidr.split("/").let { Pair(it[0], it.getOrElse(1) { "24" }.toInt()) }
    require(pf in 0..32)
    val mask = if (pf == 0) 0 else (-1 shl (32 - pf))
    val n = NetUtils.ipToInt(ip) and mask
    val b = n or mask.inv()
    listOf(
        "Máscara" to NetUtils.intToIp(mask),
        "Rede" to NetUtils.intToIp(n),
        "Broadcast" to NetUtils.intToIp(b),
        "Primeiro host" to NetUtils.intToIp(n + 1),
        "Último host" to NetUtils.intToIp(b - 1),
        "Hosts utilizáveis" to "${maxOf(0L, (1L shl (32 - pf)) - 2)}"
    )
} catch (_: Exception) { null }

private suspend fun traceroute(host: String, onHop: (String) -> Unit) = withContext(Dispatchers.IO) {
    for (ttl in 1..30) {
        try {
            val t = System.nanoTime()
            val p = ProcessBuilder("/system/bin/ping", "-c", "1", "-W", "2", "-t", "$ttl", host).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText(); p.waitFor()
            val ms = (System.nanoTime() - t) / 1_000_000
            val from = Regex("[Ff]rom ([0-9.]+)").find(out)?.groupValues?.get(1)
            val reply = Regex("bytes from ([0-9.]+)").find(out)?.groupValues?.get(1)
            val line = when {
                reply != null -> "%2d  %-15s  %d ms  (destino)".format(ttl, reply, ms)
                from != null -> "%2d  %-15s  %d ms".format(ttl, from, ms)
                else -> "%2d  *".format(ttl)
            }
            withContext(Dispatchers.Main) { onHop(line) }
            if (reply != null) break
        } catch (e: Exception) { withContext(Dispatchers.Main) { onHop("Erro: ${e.message}") }; break }
    }
}

private suspend fun wakeOnLan(ctx: Context, macText: String): String = withContext(Dispatchers.IO) {
    try {
        val mac = macText.split(":", "-").map { it.toInt(16).toByte() }
        require(mac.size == 6)
        val pkt = ByteArray(6) { 0xFF.toByte() } + (1..16).flatMap { mac }.toByteArray()
        val l = NetUtils.lanLink(ctx) ?: return@withContext "Sem rede local"
        val pf = l.prefix
        val mask = if (pf == 0) 0 else (-1 shl (32 - pf))
        val bc = NetUtils.intToIp(NetUtils.ipToInt(l.ip!!) or mask.inv())
        DatagramSocket().use { s ->
            s.broadcast = true
            for (port in intArrayOf(9, 7)) s.send(DatagramPacket(pkt, pkt.size, InetAddress.getByName(bc), port))
        }
        "Pacote enviado para $bc (portas 9 e 7)."
    } catch (e: Exception) { "MAC inválido ou erro: ${e.message}" }
}

// ---------------- Configurações ----------------
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var key by remember { mutableStateOf(Prefs.apiKey(ctx)) }
    var model by remember { mutableStateOf(Prefs.model(ctx)) }
    var step by remember { mutableStateOf(Prefs.stepLen(ctx).toString()) }
    var company by remember { mutableStateOf(Prefs.company(ctx)) }
    var phone by remember { mutableStateOf(Prefs.phone(ctx)) }
    var saved by remember { mutableStateOf(false) }
    Screen("Configurações", onBack) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            SectionCard("Agente de IA (Claude)") {
                Text("Crie uma chave em console.anthropic.com > API Keys. O uso é cobrado por consumo pela Anthropic.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(key, { key = it }, label = { Text("Chave da API") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(model, { model = it }, label = { Text("Modelo") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            SectionCard("Automático") {
                var autoOn by remember { mutableStateOf(com.fninfohouse.rede.net.AutoSuite.enabled(ctx)) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(autoOn, { autoOn = it; Prefs.put(ctx, "auto_tests", if (it) "1" else "0") })
                    Text("  Ao abrir/conectar num Wi-Fi: identificar o local pelo GPS, rodar diagnóstico, Wi-Fi, dispositivos e velocidade e gerar o relatório", fontSize = 12.sp)
                }
            }
            SectionCard("Empresa (cabeçalho do PDF)") {
                OutlinedTextField(company, { company = it }, label = { Text("Nome da empresa") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(phone, { phone = it }, label = { Text("Telefone / WhatsApp") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            SectionCard("Análise de Cobertura Wi-Fi") {
                com.fninfohouse.rede.walk.CalibrateCard()
            }
            Button(onClick = {
                Prefs.save(ctx, key, model, Prefs.stepLen(ctx))
                Prefs.put(ctx, "company", company); Prefs.put(ctx, "phone", phone); saved = true
            }, modifier = Modifier.fillMaxWidth()) { Text("Salvar") }
            if (saved) Text("Salvo.", color = Color(0xFF66BB6A))
            Spacer(Modifier.height(16.dp))
            Text("FN Rede • FN Info House", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
