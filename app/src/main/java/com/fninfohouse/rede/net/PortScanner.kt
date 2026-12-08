package com.fninfohouse.rede.net

import android.net.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger

enum class Risk(val label: String) { HIGH("Risco alto"), MEDIUM("Atenção"), LOW("Normal") }

data class PortInfo(val port: Int, val service: String, val risk: Risk, val advice: String)

object PortScanner {

    /** Portas comuns com explicação e risco. */
    val KNOWN: Map<Int, PortInfo> = listOf(
        PortInfo(21, "FTP", Risk.HIGH, "FTP envia senha sem criptografia. Desative ou troque por SFTP."),
        PortInfo(22, "SSH", Risk.MEDIUM, "Acesso remoto ao terminal. Use senha forte/chave e não exponha na internet."),
        PortInfo(23, "Telnet", Risk.HIGH, "Telnet é inseguro e muito usado por botnets (Mirai). Desative no equipamento."),
        PortInfo(25, "SMTP", Risk.MEDIUM, "Servidor de e-mail. Verifique se não é relay aberto."),
        PortInfo(53, "DNS", Risk.LOW, "Servidor DNS (normal em roteadores)."),
        PortInfo(67, "DHCP", Risk.LOW, "Servidor DHCP."),
        PortInfo(80, "HTTP (painel web)", Risk.MEDIUM, "Painel sem criptografia. Troque a senha padrão e não libere para a internet."),
        PortInfo(110, "POP3", Risk.MEDIUM, "E-mail sem criptografia."),
        PortInfo(135, "MS RPC", Risk.MEDIUM, "Serviço Windows. Não deve ficar exposto fora da rede local."),
        PortInfo(139, "NetBIOS", Risk.MEDIUM, "Compartilhamento Windows antigo. Desative se não usar."),
        PortInfo(143, "IMAP", Risk.MEDIUM, "E-mail sem criptografia."),
        PortInfo(161, "SNMP", Risk.MEDIUM, "Troque a comunidade 'public' padrão."),
        PortInfo(443, "HTTPS", Risk.LOW, "Painel/serviço web criptografado."),
        PortInfo(445, "SMB (compartilhamento)", Risk.HIGH, "Alvo de ransomware (WannaCry). Desative SMBv1, use senha e nunca exponha na internet."),
        PortInfo(515, "LPD (impressão)", Risk.LOW, "Impressão em rede."),
        PortInfo(554, "RTSP (vídeo)", Risk.MEDIUM, "Stream de câmera. Exija senha; câmeras sem senha ficam visíveis a qualquer um."),
        PortInfo(631, "IPP (impressão)", Risk.LOW, "Impressão em rede."),
        PortInfo(1433, "SQL Server", Risk.HIGH, "Banco de dados. Nunca exponha; use senha forte no 'sa'."),
        PortInfo(1723, "PPTP VPN", Risk.HIGH, "VPN PPTP é quebrável. Use WireGuard/OpenVPN/IPsec."),
        PortInfo(1900, "UPnP", Risk.MEDIUM, "UPnP pode abrir portas sozinho no roteador. Desative se não precisar."),
        PortInfo(2049, "NFS", Risk.MEDIUM, "Compartilhamento NFS."),
        PortInfo(3050, "Firebird", Risk.HIGH, "Banco Firebird (comum em sistemas comerciais). Restrinja ao servidor/rede local."),
        PortInfo(3306, "MySQL", Risk.HIGH, "Banco de dados. Restrinja à rede local."),
        PortInfo(3389, "RDP (Área de Trabalho Remota)", Risk.HIGH, "Muito atacado. Use VPN, NLA e senha forte; nunca libere direto no roteador."),
        PortInfo(5000, "UPnP/Synology/Flask", Risk.MEDIUM, "Serviço web. Verifique o que é."),
        PortInfo(5432, "PostgreSQL", Risk.HIGH, "Banco de dados. Restrinja à rede local."),
        PortInfo(5555, "ADB (depuração Android)", Risk.HIGH, "Permite controlar o aparelho Android/TV Box. Desative a depuração de rede."),
        PortInfo(5900, "VNC", Risk.HIGH, "Acesso remoto. Exija senha forte."),
        PortInfo(7547, "TR-069 (operadora)", Risk.MEDIUM, "Gerência remota da operadora. Normal em ONU/roteador de provedor."),
        PortInfo(8000, "DVR/HTTP alternativo", Risk.MEDIUM, "Comum em DVR Hikvision. Troque a senha padrão."),
        PortInfo(8008, "Chromecast/HTTP", Risk.LOW, "Cast do Google."),
        PortInfo(8009, "Chromecast", Risk.LOW, "Cast do Google."),
        PortInfo(8080, "HTTP alternativo", Risk.MEDIUM, "Painel web. Troque a senha padrão."),
        PortInfo(8291, "MikroTik Winbox", Risk.HIGH, "Não exponha o Winbox na internet; atualize o RouterOS."),
        PortInfo(8443, "HTTPS alternativo", Risk.LOW, "Painel web criptografado."),
        PortInfo(8728, "MikroTik API", Risk.MEDIUM, "Restrinja por firewall."),
        PortInfo(9100, "Impressão RAW", Risk.LOW, "Impressora de rede."),
        PortInfo(34567, "DVR genérico (XMEye)", Risk.HIGH, "DVRs XMEye têm falhas conhecidas. Atualize firmware e não exponha."),
        PortInfo(37777, "DVR Dahua/Intelbras", Risk.MEDIUM, "Troque a senha padrão; prefira acesso por P2P/nuvem a redirecionar porta."),
        PortInfo(49152, "UPnP", Risk.MEDIUM, "Serviço UPnP."),
        PortInfo(62078, "iPhone sync", Risk.LOW, "Serviço do iOS.")
    ).associateBy { it.port }

    val TOP_PORTS: List<Int> = (KNOWN.keys + listOf(
        20, 69, 81, 88, 111, 389, 465, 587, 593, 636, 873, 990, 993, 995, 1080, 1194, 1883, 2000, 2082, 2083,
        2222, 3000, 3128, 4000, 4443, 4567, 5060, 5353, 5672, 6379, 6667, 7000, 7001, 8001, 8081, 8088, 8181,
        8888, 9000, 9090, 9200, 10000, 27017, 32400
    )).distinct().sorted()

    fun info(port: Int) = KNOWN[port] ?: PortInfo(port, "Desconhecido", Risk.MEDIUM, "Porta aberta não identificada. Verifique qual programa a usa.")

    suspend fun scan(
        host: String, ports: List<Int>, timeoutMs: Int = 400, net: Network? = null,
        onProgress: (Int, Int) -> Unit, onOpen: (PortInfo) -> Unit
    ): List<PortInfo> = coroutineScope {
        val sem = Semaphore(100)
        val done = AtomicInteger()
        val open = java.util.Collections.synchronizedList(mutableListOf<PortInfo>())
        ports.map { p ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    if (NetUtils.tcpOpen(host, p, timeoutMs, net)) {
                        val i = info(p); open += i; onOpen(i)
                    }
                    onProgress(done.incrementAndGet(), ports.size)
                }
            }
        }.awaitAll()
        open.sortedBy { it.port }
    }

    fun parsePorts(text: String): List<Int> {
        val out = mutableSetOf<Int>()
        text.split(",", " ", ";").map { it.trim() }.filter { it.isNotEmpty() }.forEach { tok ->
            if ("-" in tok) {
                val (a, b) = tok.split("-").map { it.trim().toIntOrNull() ?: 0 }
                if (a in 1..65535 && b in a..65535) out += (a..b)
            } else tok.toIntOrNull()?.takeIf { it in 1..65535 }?.let { out += it }
        }
        return out.sorted()
    }
}
