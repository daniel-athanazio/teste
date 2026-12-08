package com.fninfohouse.rede.net

import android.net.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

data class PanelUrl(val url: String, val code: Int, val title: String?)

/** Descobre o endereço real do painel web (evita abrir páginas que dão 404). */
object PanelProbe {

    private val WEB_PORTS = listOf(80, 8080, 8000, 81, 88, 8081, 8888, 5000, 8899, 443, 8443, 4433)

    private val PATHS = listOf(
        "/", "/index.html", "/index.htm", "/login.html", "/login.htm", "/login.asp", "/login.cgi",
        "/doc/page/login.asp",            // Hikvision
        "/webpages/login.html",           // TP-Link
        "/cgi-bin/luci",                  // OpenWrt
        "/web/index.html", "/ui/", "/admin/", "/html/index.html",
        "/hp/device/this.LCDispatcher",   // HP
        "/PRESENTATION/HTML/TOP/INDEX.HTML", // Epson
        "/general/status.html",           // Brother
        "/main.html", "/home.html", "/cgi-bin/webproc"
    )

    private fun get(url: String, net: Network?): PanelUrl? = try {
        val u = URL(url)
        val c = (net?.openConnection(u) ?: u.openConnection()) as HttpURLConnection
        if (c is javax.net.ssl.HttpsURLConnection) TrustAll.apply(c)
        c.connectTimeout = 1800; c.readTimeout = 2200
        c.instanceFollowRedirects = false
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
        val code = c.responseCode
        val body = try { (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { r -> val cb = CharArray(12000); val n = r.read(cb); if (n > 0) String(cb, 0, n) else "" } } catch (_: Exception) { "" } ?: ""
        val title = Regex("<title[^>]*>([^<]{1,80})</title>", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1)?.trim()
        val loc = c.getHeaderField("Location")
        c.disconnect()
        when {
            code in 300..399 && loc != null -> PanelUrl(URL(u, loc).toString(), code, title ?: "redireciona")
            else -> PanelUrl(url, code, title)
        }
    } catch (_: Exception) { null }

    private fun ok(p: PanelUrl) = p.code in 200..299 || p.code == 401 || p.code == 403 || p.code in 300..399

    /** Retorna os painéis que responderam (melhores primeiro). */
    suspend fun find(ip: String, openPorts: Set<Int>, extraPort: Int? = null, net: Network? = null): List<PanelUrl> = coroutineScope {
        val ports = (listOfNotNull(extraPort) + WEB_PORTS.filter { it in openPorts || openPorts.isEmpty() }).distinct()
            .ifEmpty { listOf(80, 8080, 443) }
        ports.map { port ->
            async(Dispatchers.IO) {
                val scheme = if (port == 443 || port == 8443 || port == 4433) "https" else "http"
                val base = "$scheme://$ip" + if ((scheme == "http" && port == 80) || (scheme == "https" && port == 443)) "" else ":$port"
                val root = get("$base/", net)
                if (root != null && ok(root)) return@async listOf(root)
                // raiz deu 404/erro: tenta caminhos conhecidos
                val found = mutableListOf<PanelUrl>()
                for (p in PATHS.drop(1)) {
                    val r = get(base + p, net) ?: continue
                    if (ok(r)) { found += r; if (found.size >= 2) break }
                }
                if (found.isEmpty() && root != null) found += root // mostra mesmo com erro, para o usuário saber
                found
            }
        }.awaitAll().flatten()
            .sortedWith(compareBy<PanelUrl> { if (ok(it)) 0 else 1 }.thenBy { if (it.code == 200) 0 else 1 })
    }

    suspend fun quickOk(url: String, net: Network?) = withContext(Dispatchers.IO) { get(url, net)?.let { ok(it) } ?: false }
}
