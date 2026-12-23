package com.fninfohouse.rede.report

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.fninfohouse.rede.net.*
import com.fninfohouse.rede.walk.WalkRender
import com.fninfohouse.rede.walk.qualityLabel
import com.fninfohouse.rede.walk.walkAdvice
import com.fninfohouse.rede.walk.walkSummaryText
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot

data class ReportInfo(
    val client: String, val place: String, val tech: String, val notes: String,
    val company: String, val phone: String,
    val diag: Boolean = true, val speed: Boolean = true, val wifi: Boolean = true,
    val devices: Boolean = true, val ports: Boolean = true, val walk: Boolean = true, val monitor: Boolean = true
)

/** Escreve páginas A4 com quebra automática. */
private class PdfWriter(private val footer: String) {
    val doc = PdfDocument()
    private val W = 595f; private val H = 842f; private val M = 36f
    private var page: PdfDocument.Page? = null
    lateinit var c: Canvas
    var y = M
    private var n = 0
    private val teal = Color.rgb(14, 124, 102)

    fun newPage() {
        page?.let { finishPage(it) }
        n++
        page = doc.startPage(PdfDocument.PageInfo.Builder(W.toInt(), H.toInt(), n).create())
        c = page!!.canvas; y = M
    }
    private fun finishPage(p: PdfDocument.Page) {
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 8f; color = Color.GRAY }
        p.canvas.drawLine(M, H - 30, W - M, H - 30, tp)
        p.canvas.drawText(footer, M, H - 18, tp)
        p.canvas.drawText("Página $n", W - M - 40, H - 18, tp)
        doc.finishPage(p)
    }
    fun close() { page?.let { finishPage(it) }; page = null }
    fun need(h: Float) { if (page == null || y + h > H - 40) newPage() }

    private fun layout(text: String, size: Float, bold: Boolean, color: Int, width: Float): StaticLayout {
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; isFakeBoldText = bold; this.color = color }
        return StaticLayout.Builder.obtain(text, 0, text.length, tp, width.toInt()).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
    }

    fun text(t: String, size: Float = 10f, bold: Boolean = false, color: Int = Color.rgb(30, 30, 30), x: Float = M, width: Float = W - 2 * M, gap: Float = 3f) {
        val l = layout(t, size, bold, color, width)
        need(l.height.toFloat())
        c.save(); c.translate(x, y); l.draw(c); c.restore()
        y += l.height + gap
    }

    fun h1(t: String) { need(40f); text(t, 18f, true, teal, gap = 6f) }
    fun h2(t: String) {
        need(36f); y += 8f
        val p = Paint().apply { color = teal }
        c.drawRect(M, y, M + 4, y + 16, p)
        text(t, 13f, true, teal, x = M + 10)
        val lp = Paint().apply { color = Color.rgb(220, 220, 220) }
        c.drawLine(M, y, W - M, y, lp); y += 4f
    }

    fun kv(k: String, v: String) {
        val kl = layout(k, 9.5f, false, Color.GRAY, 150f)
        val vl = layout(v, 9.5f, true, Color.rgb(30, 30, 30), W - 2 * M - 160f)
        val h = maxOf(kl.height, vl.height).toFloat()
        need(h)
        c.save(); c.translate(M, y); kl.draw(c); c.restore()
        c.save(); c.translate(M + 160f, y); vl.draw(c); c.restore()
        y += h + 2f
    }

    fun table(head: List<String>, rows: List<List<String>>, widths: List<Float>) {
        val total = W - 2 * M
        val ws = widths.map { it * total }
        fun row(cells: List<String>, bold: Boolean, bg: Int?) {
            val ls = cells.mapIndexed { i, s -> layout(s, 8.5f, bold, if (bold) Color.WHITE else Color.rgb(30, 30, 30), ws[i] - 6) }
            val h = (ls.maxOf { it.height } + 6).toFloat()
            need(h)
            if (bg != null) c.drawRect(M, y, M + total, y + h, Paint().apply { color = bg })
            var x = M
            ls.forEachIndexed { i, l -> c.save(); c.translate(x + 3, y + 3); l.draw(c); c.restore(); x += ws[i] }
            y += h
        }
        row(head, true, teal)
        rows.forEachIndexed { i, r -> row(r, false, if (i % 2 == 0) Color.rgb(244, 247, 246) else null) }
        y += 6f
    }

    fun image(b: Bitmap, w: Float, h: Float, x: Float = M) {
        need(h + 4)
        c.drawBitmap(b, null, RectF(x, y, x + w, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
        y += h + 4
    }

    /** Fotos lado a lado com legenda. */
    fun photoGrid(items: List<Pair<String, String>>) {
        val colW = (W - 2 * M - 12) / 2; val imgH = colW * 0.75f
        items.chunked(2).forEach { pair ->
            need(imgH + 34)
            val top = y
            pair.forEachIndexed { i, (cap, file) ->
                val x = M + i * (colW + 12)
                val bmp = try { BitmapFactory.decodeFile(file, BitmapFactory.Options().apply { inSampleSize = 2 }) } catch (_: Exception) { null }
                if (bmp != null) {
                    // recorte central 4:3
                    val sw = bmp.width; val sh = bmp.height
                    val tw: Int; val th: Int
                    if (sw * 3 > sh * 4) { th = sh; tw = sh * 4 / 3 } else { tw = sw; th = sw * 3 / 4 }
                    val src = android.graphics.Rect((sw - tw) / 2, (sh - th) / 2, (sw + tw) / 2, (sh + th) / 2)
                    c.drawBitmap(bmp, src, RectF(x, top, x + colW, top + imgH), Paint(Paint.FILTER_BITMAP_FLAG))
                }
                val l = layout(cap, 8.5f, true, Color.rgb(30, 30, 30), colW)
                c.save(); c.translate(x, top + imgH + 3); l.draw(c); c.restore()
            }
            y = top + imgH + 34
        }
    }
}

object ReportPdf {

    private fun f0(d: Double?) = d?.let { "%.0f".format(it) } ?: "-"
    private fun f1(d: Double?) = d?.let { "%.1f".format(it) } ?: "-"

    fun build(ctx: Context, info: ReportInfo, auto: Boolean = false): File {
        val now = Date()
        val df = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR"))
        val pw = PdfWriter("${info.company} • ${info.phone} • Relatório gerado pelo FN Rede em ${df.format(now)}")
        pw.newPage()

        // ---- cabeçalho ----
        pw.text(info.company, 20f, true, Color.rgb(14, 124, 102), gap = 0f)
        if (info.phone.isNotBlank()) pw.text(info.phone, 10f, color = Color.GRAY)
        pw.y += 4
        pw.h1("Relatório técnico de rede")
        if (info.client.isNotBlank()) pw.kv("Cliente", info.client)
        if (info.place.isNotBlank()) pw.kv("Local", info.place)
        if (info.tech.isNotBlank()) pw.kv("Técnico", info.tech)
        pw.kv("Data", df.format(now))
        if (info.notes.isNotBlank()) pw.kv("Observações", info.notes)

        // ---- conexão ----
        pw.h2("Conexão no momento do teste")
        NetUtils.allLinks(ctx).forEach { l -> pw.kv(l.transport, "IP ${l.ip ?: "-"}/${l.prefix} • gateway ${l.gateway ?: "-"} • DNS ${l.dns.joinToString()}") }
        NetUtils.wifiNow(ctx)?.let { w ->
            pw.kv("Wi-Fi", "${w.ssid} • ${w.band} canal ${w.channel} • ${w.standard}")
            pw.kv("Sinal / link", "${w.rssi} dBm (${NetUtils.rssiQuality(w.rssi)}) • ${w.linkMbps} Mbps")
        }

        // ---- diagnóstico ----
        val diag = Session.lastDiag
        if (info.diag && diag != null) {
            pw.h2("Diagnóstico")
            pw.text(diag.summary, 11f, true)
            diag.findings.forEach { f ->
                val col = when (f.sev) { Sev.OK -> Color.rgb(46, 125, 50); Sev.WARN -> Color.rgb(230, 140, 0); Sev.BAD -> Color.rgb(198, 40, 40) }
                val tag = when (f.sev) { Sev.OK -> "OK"; Sev.WARN -> "ATENÇÃO"; Sev.BAD -> "PROBLEMA" }
                pw.text("[$tag] ${f.title}", 10f, true, col, gap = 1f)
                pw.text(f.detail + if (f.fix.isNotBlank()) "\nSugestão: ${f.fix}" else "", 9f, gap = 5f)
            }
        }

        // ---- velocidade ----
        val hist = History.speeds(ctx)
        if (info.speed && (Session.lastSpeed != null || hist.isNotEmpty() || Session.bandTest.isNotEmpty())) {
            pw.h2("Velocidade")
            Session.lastSpeed?.let { r ->
                pw.kv("Último teste (${r.via})", "Download ${f1(r.downMbps)} Mbps • Upload ${f1(r.upMbps)} Mbps • Latência ${f0(r.pingMs)} ms • Jitter ${f0(r.jitterMs)} ms")
                if (r.pingDown > 0) pw.kv("Latência com carga", "Durante download ${f0(r.pingDown)} ms • durante upload ${f0(r.pingUp)} ms")
                if (r.isp.isNotBlank()) pw.kv("Provedor", "${r.isp}${if (r.location.isNotBlank()) " • ${r.location}" else ""} • servidor ${r.server}")
                pw.kv("Atende para", Usage.ratings(r).joinToString(" • ") { "${it.name} ${it.score}/5 (${it.note})" })
            }
            if (hist.isNotEmpty()) {
                pw.text("Histórico de medições", 10f, true)
                pw.table(listOf("Data", "Conexão", "Download", "Upload", "Latência"),
                    hist.take(15).map { listOf(it.dateText(), (it.via + " " + it.ssid).trim(), "${f1(it.down)} Mbps", "${f1(it.up)} Mbps", "${f0(it.ping)} ms") },
                    listOf(0.16f, 0.36f, 0.16f, 0.16f, 0.16f))
            }
            if (Session.bandTest.isNotEmpty()) {
                pw.text("Comparação por faixa (2.4 x 5 GHz)", 10f, true)
                pw.table(listOf("Faixa", "Rede / canal", "Sinal", "Taxa", "Roteador", "Down / Up"),
                    Session.bandTest.map { b -> listOf(b.band, "${b.ssid} ch${b.channel}", b.rssi?.let { "$it dBm" } ?: "-", b.linkMbps?.let { "$it Mbps" } ?: "-",
                        b.gwMs?.let { "${f0(it)} ms / ${b.lossPct}%" } ?: "-", (b.downMbps?.let { f1(it) } ?: "-") + " / " + (b.upMbps?.let { f1(it) } ?: "-") + " Mbps") },
                    listOf(0.12f, 0.30f, 0.13f, 0.13f, 0.17f, 0.15f))
            }
        }

        // ---- Wi-Fi ----
        if (info.wifi && Session.lastAps.isNotEmpty()) {
            pw.h2("Redes Wi-Fi no local")
            for (band in listOf("2.4 GHz", "5 GHz")) {
                if (Session.lastAps.none { it.band == band }) continue
                pw.text("$band: " + WifiScan.advise(Session.lastAps, band).text, 9.5f)
            }
            pw.table(listOf("Rede", "Faixa", "Canal", "Sinal", "Segurança"),
                Session.lastAps.take(20).map { listOf(it.ssid + if (it.connected) " (conectado)" else "", it.band, "${it.channel} (${it.widthMhz} MHz)", "${it.rssi} dBm", it.security) },
                listOf(0.36f, 0.12f, 0.18f, 0.14f, 0.20f))
        }

        // ---- dispositivos ----
        if (info.devices && Session.lastDevices.isNotEmpty()) {
            pw.h2("Dispositivos encontrados (${Session.lastDevices.size})")
            pw.table(listOf("IP", "Tipo", "Nome / marca / modelo", "MAC", "Portas"),
                Session.lastDevices.map { d ->
                    listOf(d.ip + if (d.otherSubnet) " *" else "", d.type.label, listOfNotNull(d.name, d.vendor, d.model).distinct().joinToString(" • "),
                        d.mac ?: "-", d.openPorts.joinToString(", ").ifBlank { "-" })
                },
                listOf(0.15f, 0.18f, 0.33f, 0.18f, 0.16f))
            if (Session.lastDevices.any { it.otherSubnet }) pw.text("* Equipamento com IP fora da faixa da rede (precisa ajustar o IP para acessar).", 8.5f, color = Color.GRAY)
            val risky = Session.lastDevices.flatMap { d -> d.openPorts.map { d to PortScanner.info(it) } }.filter { it.second.risk == Risk.HIGH }
            if (risky.isNotEmpty()) {
                pw.text("Portas de risco alto encontradas:", 10f, true, Color.rgb(198, 40, 40))
                risky.forEach { (d, p) -> pw.text("• ${d.ip} (${d.displayName()}): ${p.port} ${p.service} – ${p.advice}", 9f) }
            }
        }

        // ---- portas ----
        val lp = Session.lastPorts
        if (info.ports && lp != null) {
            pw.h2("Verificação de portas em ${lp.first}")
            if (lp.second.isEmpty()) pw.text("Nenhuma porta aberta encontrada.")
            else pw.table(listOf("Porta", "Serviço", "Risco", "Recomendação"),
                lp.second.map { listOf("${it.port}", it.service, it.risk.label, it.advice) }, listOf(0.1f, 0.2f, 0.13f, 0.57f))
        }

        // ---- histórico do local ----
        val runs = RunHistory.all()
        if (runs.size > 1) {
            pw.h2("Histórico de testes neste local (${runs.size})")
            val df2 = SimpleDateFormat("dd/MM/yy HH:mm", Locale("pt", "BR"))
            pw.table(listOf("Data", "Rede", "Sinal", "Download / Upload", "Ping", "Diagnóstico"),
                runs.takeLast(25).reversed().map { o ->
                    listOf(df2.format(Date(o.optLong("t"))), "${o.optString("ssid")} ${o.optString("band")}", "${o.optInt("rssi")} dBm",
                        "${f1(o.optDouble("down"))} / ${f1(o.optDouble("up"))} Mbps", "${f0(o.optDouble("ping"))} ms",
                        "${o.optInt("bad")} problema(s), ${o.optInt("warn")} alerta(s)")
                }, listOf(0.15f, 0.22f, 0.11f, 0.2f, 0.1f, 0.22f))
        }

        // ---- monitor de quedas ----
        if (info.monitor && MonitorState.startedAt > 0 && MonitorState.targets.isNotEmpty()) {
            val min = ((if (MonitorState.running) System.currentTimeMillis() else System.currentTimeMillis()) - MonitorState.startedAt) / 60000
            pw.h2("Monitoramento de quedas ($min min)")
            pw.table(listOf("Aparelho", "IP", "Disponibilidade", "Quedas", "Pior resposta"),
                MonitorState.targets.map { t -> listOf(t.name, t.ip, "%.1f%%".format(t.availability()), "${t.drops}", "${t.maxRtt} ms") },
                listOf(0.32f, 0.2f, 0.18f, 0.12f, 0.18f))
            if (MonitorState.events.isEmpty()) pw.text("Nenhuma queda registrada no período.", 9.5f)
            else pw.table(listOf("Horário", "Aparelho", "IP", "Tempo fora"),
                MonitorState.events.map { e -> listOf(e.timeText(), e.name, e.ip, e.durationText() + if (e.end == null) " (ainda fora)" else "") },
                listOf(0.18f, 0.37f, 0.2f, 0.25f))
        }

        // ---- caminhada ----
        val walksToPrint = if (info.walk) Session.walks.filter { it.points.size > 1 } else emptyList()
        for ((wi, wd) in walksToPrint.withIndex()) {
            pw.h2("Análise de Cobertura Wi-Fi" + (if (walksToPrint.size > 1) " ${wi + 1}" else "") + " – " + SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR")).format(Date(wd.startedAt)))
            pw.text(walkSummaryText(wd), 9.5f)
            val map = WalkRender.bitmap(wd, 900)
            pw.need(330f)
            pw.image(map, 320f, 320f)
            pw.text("Cores: verde = boa, amarelo = regular, vermelho = ruim (qualidade combina sinal, resposta do roteador e taxa). M = melhor, P = pior, R = local sugerido para repetidor, números = pontos medidos.", 8.5f, color = Color.GRAY)
            walkAdvice(wd, WalkRender.repeaterSpot(wd.points)).forEach { pw.text("• $it", 9.5f) }

            val snaps = wd.snaps.filter { it.file.isNotEmpty() }
            fun near(x: Float, y: Float) = snaps.minByOrNull { hypot(it.x - x, it.y - y) }
            val photos = mutableListOf<Pair<String, String>>()
            wd.points.minByOrNull { it.q }?.let { w -> near(w.x, w.y)?.let { photos += "P – Pior ponto: ${w.rssi} dBm, ${qualityLabel(w.q)}" to it.file } }
            wd.points.maxByOrNull { it.q }?.let { b -> near(b.x, b.y)?.let { photos += "M – Melhor ponto: ${b.rssi} dBm, ${qualityLabel(b.q)}" to it.file } }
            WalkRender.repeaterSpot(wd.points)?.let { r -> near(r.x, r.y)?.let { photos += "R – Local sugerido para repetidor: ${r.rssi} dBm" to it.file } }
            wd.snaps.filter { it.label != null && it.file.isNotEmpty() }.forEachIndexed { i, s -> photos += "${i + 1} – ${s.label}: ${s.rssi} dBm, ${qualityLabel(s.q)}" to s.file }
            if (photos.isNotEmpty()) { pw.text("Fotos dos pontos", 11f, true); pw.photoGrid(photos.distinctBy { it.second }) }
        }

        pw.close()
        val dir = File(Sites.activeDir(), "reports").apply { mkdirs() }
        val safe = info.client.ifBlank { "rede" }.replace(Regex("[^A-Za-z0-9À-ÿ ]"), "").trim().replace(' ', '_').take(30)
        val name = if (auto) "Relatorio_auto_${safe}_${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now)}.pdf"
            else "Relatorio_${safe}_${SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(now)}.pdf"
        val file = File(dir, name)
        file.outputStream().use { pw.doc.writeTo(it) }
        pw.doc.close()
        if (!auto) copyToDownloads(ctx, file)
        return file
    }

    /** Também salva em Downloads/FNRede para achar pelo gerenciador de arquivos. */
    private fun copyToDownloads(ctx: Context, f: File) {
        if (Build.VERSION.SDK_INT < 29) return
        try {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, f.name)
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/FNRede")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return
            ctx.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
        } catch (_: Exception) { }
    }
}
