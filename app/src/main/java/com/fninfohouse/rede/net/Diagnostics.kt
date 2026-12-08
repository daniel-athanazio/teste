package com.fninfohouse.rede.net

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

import android.content.Context

enum class Sev { OK, WARN, BAD }

data class Finding(val sev: Sev, val title: String, val detail: String, val fix: String = "")

data class DiagReport(val findings: List<Finding>, val summary: String) {
    fun asText(): String = buildString {
        appendLine(summary)
        findings.forEach { f ->
            appendLine("- [${f.sev}] ${f.title}: ${f.detail}" + if (f.fix.isNotBlank()) " | Sugestão: ${f.fix}" else "")
        }
    }
}

/** Guarda os últimos resultados para o agente de IA usar como contexto. */
object Session {
    @Volatile var lastDiag: DiagReport? = null
    @Volatile var lastDevices: List<Device> = emptyList()
    @Volatile var lastSpeed: SpeedResult? = null
    @Volatile var lastAps: List<Ap> = emptyList()
    @Volatile var lastPorts: Pair<String, List<PortInfo>>? = null
    @Volatile var lastWalk: String? = null
    @Volatile var walkData: com.fninfohouse.rede.walk.WalkData? = null
    @Volatile var pendingUrl: String? = null
    var openRoute by androidx.compose.runtime.mutableStateOf<String?>(null)
    @Volatile var bandTest: List<BandResult> = emptyList()

    fun contextText(ctx: Context): String = buildString {
        val w = NetUtils.wifiNow(ctx)
        val links = NetUtils.allLinks(ctx)
        appendLine("Aparelho: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}")
        links.forEach { appendLine("Rede ativa: ${it.transport} iface=${it.iface} ip=${it.ip}/${it.prefix} gw=${it.gateway} dns=${it.dns}") }
        w?.let { appendLine("Wi-Fi: SSID=${it.ssid} RSSI=${it.rssi}dBm ${it.band} canal ${it.channel} link=${it.linkMbps}Mbps padrão=${it.standard}") }
        lastDiag?.let { appendLine("\nÚltimo diagnóstico:\n${it.asText()}") }
        lastSpeed?.let { s -> if (s.isp.isNotBlank()) appendLine("Provedor: ${s.isp} (${s.location}); servidor ${s.server}; ping em carga: download ${"%.0f".format(s.pingDown)}ms upload ${"%.0f".format(s.pingUp)}ms") }
        lastSpeed?.let { appendLine("Velocidade: ping ${"%.0f".format(it.pingMs)}ms jitter ${"%.0f".format(it.jitterMs)}ms down ${"%.1f".format(it.downMbps)}Mbps up ${"%.1f".format(it.upMbps)}Mbps via ${it.via}") }
        if (lastDevices.isNotEmpty()) {
            appendLine("\nDispositivos na rede (${lastDevices.size}):")
            lastDevices.take(60).forEach { d -> appendLine("- ${d.ip} ${d.type.label} ${d.vendor ?: ""} ${d.displayName()} portas=${d.openPorts}") }
        }
        if (lastAps.isNotEmpty()) {
            appendLine("\nRedes Wi-Fi próximas (top 20):")
            lastAps.take(20).forEach { a -> appendLine("- ${a.ssid} ${a.band} ch${a.channel} ${a.rssi}dBm ${a.security}${if (a.connected) " (conectado)" else ""}") }
        }
        lastPorts?.let { (h, ps) -> appendLine("\nPortas abertas em $h: " + ps.joinToString { "${it.port}/${it.service}(${it.risk.label})" }) }
        lastWalk?.let { appendLine("\nCaminhada de cobertura Wi-Fi: $it") }
        MonitorState.summaryText().takeIf { it.isNotBlank() }?.let { appendLine("\n$it") }
        if (bandTest.isNotEmpty()) {
            appendLine("\nTeste por faixa:")
            bandTest.forEach { b -> appendLine("- ${b.band} ${b.ssid} ch${b.channel}: RSSI ${b.rssi} link ${b.linkMbps}Mbps roteador ${b.gwMs?.let { "%.0f".format(it) }}ms perda ${b.lossPct}% down ${b.downMbps?.let { "%.1f".format(it) }} ${b.error ?: ""}") }
        }
    }
}

object Diagnostics {

    suspend fun run(ctx: Context, onStep: (String) -> Unit): DiagReport {
        val f = mutableListOf<Finding>()
        onStep("Verificando conexão")
        val link = NetUtils.activeLink(ctx)
        if (link == null) {
            val r = DiagReport(listOf(Finding(Sev.BAD, "Sem rede", "O celular não está conectado a nenhuma rede.", "Conecte ao Wi-Fi ou cabo e repita.")), "Sem conexão")
            Session.lastDiag = r; return r
        }
        f += Finding(Sev.OK, "Conectado via ${link.transport}", "IP ${link.ip}/${link.prefix}, gateway ${link.gateway ?: "?"}")

        val w = NetUtils.wifiNow(ctx)
        if (link.transport == "Wi-Fi" && w != null) {
            onStep("Analisando sinal Wi-Fi")
            when {
                w.rssi < -80 -> f += Finding(Sev.BAD, "Sinal Wi-Fi muito fraco (${w.rssi} dBm)", "Abaixo de -80 dBm a conexão cai e fica lenta.", "Aproxime-se do roteador, instale repetidor/mesh ou um AP cabeado nesta área.")
                w.rssi < -70 -> f += Finding(Sev.WARN, "Sinal Wi-Fi fraco (${w.rssi} dBm)", "Bom é acima de -65 dBm.", "Reposicione o roteador (alto, central, longe de paredes grossas/espelhos) ou use repetidor.")
                else -> f += Finding(Sev.OK, "Sinal Wi-Fi ${NetUtils.rssiQuality(w.rssi).lowercase()} (${w.rssi} dBm)", "${w.band}, canal ${w.channel}, link ${w.linkMbps} Mbps")
            }
            if (w.band == "2.4 GHz" && w.rssi > -60)
                f += Finding(Sev.WARN, "Conectado em 2.4 GHz com sinal forte", "Perto do roteador o 5 GHz é bem mais rápido.", "Separe os nomes das redes 2.4/5 GHz ou ative 'band steering' no roteador.")
            if (w.linkMbps in 1..72)
                f += Finding(Sev.WARN, "Velocidade de link baixa (${w.linkMbps} Mbps)", "O celular negociou uma taxa baixa com o roteador.", "Verifique largura de canal (40/80 MHz), modo 'n/ac' ativo e interferência.")
        }

        if (link.gateway != null) {
            onStep("Ping no roteador")
            val g = NetUtils.ping(link.gateway, 10, 0.3)
            when {
                g.received == 0 -> f += Finding(Sev.BAD, "Roteador não responde ao ping", "Gateway ${link.gateway} sem resposta.", "Alguns roteadores bloqueiam ping. Se a internet também falha, reinicie o roteador e verifique cabos.")
                g.lossPct > 10 || g.avg > 30 -> f += Finding(Sev.WARN, "Rede local instável", "Perda ${g.lossPct}%, média ${"%.0f".format(g.avg)} ms até o roteador (ideal < 10 ms).", "Interferência Wi-Fi ou roteador sobrecarregado. Troque o canal, reinicie, verifique quantos aparelhos conectados.")
                else -> f += Finding(Sev.OK, "Rede local OK", "Roteador responde em ${"%.0f".format(g.avg)} ms, perda ${g.lossPct}%")
            }
        }

        onStep("Testando DNS")
        val dns = NetUtils.dnsResolve("google.com")
        if (dns == null) f += Finding(Sev.BAD, "DNS não resolve nomes", "Não foi possível resolver google.com.", "Configure DNS 1.1.1.1 e 8.8.8.8 no roteador ou DHCP.")
        else if (dns.first > 300) f += Finding(Sev.WARN, "DNS lento (${dns.first} ms)", "Sites demoram a começar a abrir.", "Troque o DNS do roteador para 1.1.1.1 / 8.8.8.8.")
        else f += Finding(Sev.OK, "DNS OK", "Resolveu em ${dns.first} ms")

        onStep("Ping na internet")
        val i = NetUtils.ping("8.8.8.8", 15, 0.3)
        when {
            i.received == 0 && dns == null -> f += Finding(Sev.BAD, "Sem acesso à internet", "Nem DNS nem ping externo funcionam.", "Verifique a ONU/modem (luz LOS vermelha = problema na fibra, ligue para o provedor), cabo WAN e PPPoE no roteador.")
            i.received == 0 -> f += Finding(Sev.WARN, "Ping externo bloqueado", "8.8.8.8 não responde, mas DNS funciona.", "Pode ser bloqueio de ICMP do provedor/rede. Faça o teste de velocidade.")
            i.lossPct > 5 -> f += Finding(Sev.BAD, "Perda de pacotes na internet (${i.lossPct}%)", "Causa travamentos em chamadas e jogos.", "Se a rede local está OK, o problema é no provedor: registre reclamação com este resultado.")
            i.avg > 100 -> f += Finding(Sev.WARN, "Latência alta (${"%.0f".format(i.avg)} ms)", "Ideal abaixo de 50 ms.", "Verifique se alguém está fazendo download pesado; ative QoS no roteador.")
            i.jitter > 30 -> f += Finding(Sev.WARN, "Jitter alto (${"%.0f".format(i.jitter)} ms)", "Instabilidade que atrapalha chamadas de vídeo.", "Prefira cabo ou 5 GHz; ative QoS.")
            else -> f += Finding(Sev.OK, "Internet OK", "Latência ${"%.0f".format(i.avg)} ms, jitter ${"%.0f".format(i.jitter)} ms, perda ${i.lossPct}%")
        }

        if (link.dns.any { it.startsWith("192.168.") || it.startsWith("10.") } && dns != null && dns.first > 150)
            f += Finding(Sev.WARN, "DNS passa pelo roteador", "O roteador repassa as consultas e pode ser o gargalo.", "Configure DNS público diretamente no DHCP do roteador.")

        val bad = f.count { it.sev == Sev.BAD }; val warn = f.count { it.sev == Sev.WARN }
        val summary = when {
            bad > 0 -> "Encontrei $bad problema(s) grave(s) e $warn alerta(s)."
            warn > 0 -> "Rede funcionando, com $warn ponto(s) de atenção."
            else -> "Tudo certo com a rede."
        }
        return DiagReport(f, summary).also { Session.lastDiag = it }
    }
}
