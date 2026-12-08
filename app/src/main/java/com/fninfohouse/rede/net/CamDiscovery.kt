package com.fninfohouse.rede.net

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.SocketTimeoutException
import java.util.UUID

/** Equipamento achado por protocolo de fabricante (funciona mesmo em outra faixa de IP). */
data class FoundDevice(
    val ip: String,
    val mac: String? = null,
    val vendor: String? = null,
    val model: String? = null,
    val type: DevType = DevType.UNKNOWN,
    val serial: String? = null,
    val firmware: String? = null,
    val mask: String? = null,
    val gateway: String? = null,
    val httpPort: Int? = null,
    val note: String? = null,
    val protocol: String
)

/**
 * Descoberta estilo IP Utility (Intelbras/Dahua), SADP (Hikvision), ONVIF WS-Discovery e SNMP (impressoras).
 * Esses protocolos usam multicast/broadcast, então acham equipamentos mesmo com IP de outra faixa.
 */
object CamDiscovery {

    suspend fun all(ctx: Context): List<FoundDevice> = coroutineScope {
        val link = NetUtils.lanLink(ctx)
        val bcast = link?.ip?.let { ip ->
            val m = if (link.prefix == 0) 0 else (-1 shl (32 - link.prefix))
            NetUtils.intToIp(NetUtils.ipToInt(ip) or m.inv())
        }
        val jobs = listOf(
            async(Dispatchers.IO) { sadp() },
            async(Dispatchers.IO) { dhip() },
            async(Dispatchers.IO) { wsDiscovery() },
            async(Dispatchers.IO) { snmp(bcast) }
        )
        val list = jobs.awaitAll().flatten()
        // une resultados do mesmo IP
        list.groupBy { it.ip }.map { (_, g) ->
            g.reduce { a, b ->
                a.copy(
                    mac = a.mac ?: b.mac, vendor = a.vendor ?: b.vendor, model = a.model ?: b.model,
                    type = if (a.type != DevType.UNKNOWN) a.type else b.type, serial = a.serial ?: b.serial,
                    firmware = a.firmware ?: b.firmware, mask = a.mask ?: b.mask, gateway = a.gateway ?: b.gateway,
                    httpPort = a.httpPort ?: b.httpPort, note = a.note ?: b.note, protocol = a.protocol + "+" + b.protocol
                )
            }.let { it.copy(vendor = it.vendor ?: it.mac?.let { m -> Oui.vendor(ctx, m) }) }
        }
    }

    private fun normMac(m: String?): String? = m?.trim()?.uppercase()?.replace('-', ':')?.takeIf { it.length >= 12 }

    // ---------- Hikvision SADP ----------
    private fun sadp(): List<FoundDevice> {
        val out = mutableListOf<FoundDevice>()
        try {
            MulticastSocket(null as java.net.SocketAddress?).use { s ->
                s.reuseAddress = true
                s.bind(InetSocketAddress(37020))
                val grp = InetAddress.getByName("239.255.255.250")
                try { @Suppress("DEPRECATION") s.joinGroup(grp) } catch (_: Exception) { }
                s.soTimeout = 500
                val msg = "<?xml version=\"1.0\" encoding=\"utf-8\"?><Probe><Uuid>${UUID.randomUUID().toString().uppercase()}</Uuid><Types>inquiry</Types></Probe>".toByteArray()
                repeat(2) { s.send(DatagramPacket(msg, msg.size, grp, 37020)) }
                val end = System.currentTimeMillis() + 3000
                val buf = ByteArray(8192)
                val seen = HashSet<String>()
                while (System.currentTimeMillis() < end) {
                    try {
                        val p = DatagramPacket(buf, buf.size); s.receive(p)
                        val x = String(p.data, 0, p.length)
                        if (!x.contains("ProbeMatch")) continue
                        fun t(n: String) = Regex("<$n>([^<]*)</$n>").find(x)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
                        val ip = t("IPv4Address") ?: continue
                        if (!seen.add(ip)) continue
                        val desc = listOfNotNull(t("DeviceDescription"), t("DeviceType")).firstOrNull()
                        out += FoundDevice(
                            ip = ip, mac = normMac(t("MAC")), vendor = "Hikvision / compatível", model = desc,
                            type = DevType.CAMERA, serial = t("DeviceSN"), firmware = t("SoftwareVersion"),
                            mask = t("IPv4SubnetMask"), gateway = t("IPv4Gateway"), httpPort = t("HttpPort")?.toIntOrNull(),
                            note = if (t("Activated") == "false") "Não ativado (precisa criar senha pelo SADP)" else null,
                            protocol = "SADP"
                        )
                    } catch (_: SocketTimeoutException) { }
                }
            }
        } catch (_: Exception) { }
        return out
    }

    // ---------- Dahua / Intelbras (DHIP) ----------
    private fun dhipPacket(): ByteArray {
        val json = """{"method":"DHDiscover.search","params":{"mac":"","uni":1}}""".toByteArray()
        val b = ByteArrayOutputStream()
        b.write(byteArrayOf(0x20, 0, 0, 0, 0x44, 0x48, 0x49, 0x50, 0, 0, 0, 0, 0, 0, 0, 0))
        fun le(v: Int) = byteArrayOf((v and 255).toByte(), (v shr 8 and 255).toByte(), (v shr 16 and 255).toByte(), (v shr 24 and 255).toByte())
        b.write(le(json.size)); b.write(le(0)); b.write(le(json.size)); b.write(le(0))
        b.write(json)
        return b.toByteArray()
    }

    private fun parseDhip(data: ByteArray, len: Int, from: String): FoundDevice? {
        val txt = String(data, 0, len, Charsets.UTF_8)
        val i = txt.indexOf('{'); if (i < 0) return null
        return try {
            val j = JSONObject(txt.substring(i))
            val di = j.optJSONObject("params")?.optJSONObject("deviceInfo") ?: return null
            val v4 = di.optJSONObject("IPv4Address")
            val ip = v4?.optString("IPAddress")?.takeIf { it.isNotBlank() } ?: from
            val model = listOf("DeviceType", "DetailType", "DeviceClass").map { di.optString(it) }.firstOrNull { it.isNotBlank() }
            val cls = (di.optString("DeviceClass") + " " + model).uppercase()
            val type = when {
                cls.contains("NVR") || cls.contains("DVR") || cls.contains("XVR") || cls.contains("MHDX") -> DevType.CAMERA
                cls.contains("IPC") || cls.contains("VIP") || cls.contains("VHD") -> DevType.CAMERA
                else -> DevType.CAMERA
            }
            val vendor = di.optString("Vendor").takeIf { it.isNotBlank() && it != "General" }
                ?: if (model?.uppercase()?.let { it.startsWith("VIP") || it.startsWith("MHDX") || it.startsWith("NVD") || it.startsWith("VHD") || it.startsWith("IM") } == true) "Intelbras" else "Intelbras / Dahua"
            FoundDevice(
                ip = ip, mac = normMac(di.optString("Mac")), vendor = vendor, model = model, type = type,
                serial = di.optString("SerialNo").takeIf { it.isNotBlank() }, firmware = di.optString("Version").takeIf { it.isNotBlank() },
                mask = v4?.optString("SubnetMask"), gateway = v4?.optString("DefaultGateway"),
                httpPort = di.optInt("HttpPort", 0).takeIf { it > 0 }, protocol = "DHIP"
            )
        } catch (_: Exception) { null }
    }

    private fun dhip(): List<FoundDevice> {
        val out = HashMap<String, FoundDevice>()
        val pkt = dhipPacket()
        val end = System.currentTimeMillis() + 3000
        val t1 = Thread {
            try {
                MulticastSocket(null as java.net.SocketAddress?).use { s ->
                    s.reuseAddress = true; s.bind(InetSocketAddress(37810))
                    val grp = InetAddress.getByName("239.255.255.251")
                    try { @Suppress("DEPRECATION") s.joinGroup(grp) } catch (_: Exception) { }
                    s.soTimeout = 400
                    repeat(2) { s.send(DatagramPacket(pkt, pkt.size, grp, 37810)) }
                    val buf = ByteArray(8192)
                    while (System.currentTimeMillis() < end) {
                        try {
                            val p = DatagramPacket(buf, buf.size); s.receive(p)
                            parseDhip(p.data, p.length, p.address.hostAddress ?: "")?.let { synchronized(out) { out[it.ip] = it } }
                        } catch (_: SocketTimeoutException) { }
                    }
                }
            } catch (_: Exception) { }
        }
        val t2 = Thread {
            try {
                DatagramSocket().use { s ->
                    s.broadcast = true; s.soTimeout = 400
                    repeat(2) { s.send(DatagramPacket(pkt, pkt.size, InetAddress.getByName("255.255.255.255"), 5050)) }
                    val buf = ByteArray(8192)
                    while (System.currentTimeMillis() < end) {
                        try {
                            val p = DatagramPacket(buf, buf.size); s.receive(p)
                            parseDhip(p.data, p.length, p.address.hostAddress ?: "")?.let { synchronized(out) { out[it.ip] = it } }
                        } catch (_: SocketTimeoutException) { }
                    }
                }
            } catch (_: Exception) { }
        }
        t1.start(); t2.start(); t1.join(); t2.join()
        return out.values.toList()
    }

    // ---------- ONVIF / WS-Discovery ----------
    private fun wsProbe(types: String?): ByteArray = ("""<?xml version="1.0" encoding="UTF-8"?><e:Envelope xmlns:e="http://www.w3.org/2003/05/soap-envelope" xmlns:w="http://schemas.xmlsoap.org/ws/2004/08/addressing" xmlns:d="http://schemas.xmlsoap.org/ws/2005/04/discovery" xmlns:dn="http://www.onvif.org/ver10/network/wsdl"><e:Header><w:MessageID>uuid:${UUID.randomUUID()}</w:MessageID><w:To e:mustUnderstand="true">urn:schemas-xmlsoap-org:ws:2005:04:discovery</w:To><w:Action e:mustUnderstand="true">http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</w:Action></e:Header><e:Body><d:Probe>""" +
        (if (types != null) "<d:Types>$types</d:Types>" else "") + "</d:Probe></e:Body></e:Envelope>").toByteArray()

    private fun wsDiscovery(): List<FoundDevice> {
        val out = HashMap<String, FoundDevice>()
        try {
            DatagramSocket().use { s ->
                s.soTimeout = 400
                val grp = InetAddress.getByName("239.255.255.250")
                for (m in listOf(wsProbe("dn:NetworkVideoTransmitter"), wsProbe(null))) s.send(DatagramPacket(m, m.size, grp, 3702))
                val end = System.currentTimeMillis() + 3000
                val buf = ByteArray(16384)
                while (System.currentTimeMillis() < end) {
                    try {
                        val p = DatagramPacket(buf, buf.size); s.receive(p)
                        val x = String(p.data, 0, p.length)
                        val xaddr = Regex("XAddrs>([^<]+)<").find(x)?.groupValues?.get(1) ?: ""
                        val ip = Regex("https?://([0-9.]+)").find(xaddr)?.groupValues?.get(1) ?: p.address.hostAddress ?: continue
                        val types = Regex("Types>([^<]+)<").find(x)?.groupValues?.get(1) ?: ""
                        val scopes = Regex("Scopes>([^<]+)<").find(x)?.groupValues?.get(1) ?: ""
                        fun scope(k: String) = Regex("onvif://www\\.onvif\\.org/$k/([^ ]+)").find(scopes)?.groupValues?.get(1)?.let { java.net.URLDecoder.decode(it, "UTF-8") }
                        val isCam = types.contains("NetworkVideoTransmitter") || scopes.contains("onvif")
                        val isPrinter = types.contains("Print", true)
                        val port = Regex("https?://[0-9.]+:(\\d+)").find(xaddr)?.groupValues?.get(1)?.toIntOrNull()
                        val f = FoundDevice(
                            ip = ip, mac = normMac(scope("MAC") ?: scope("mac")), vendor = scope("name")?.takeIf { !isPrinter },
                            model = scope("hardware") ?: scope("name"),
                            type = when { isCam -> DevType.CAMERA; isPrinter -> DevType.PRINTER; types.contains("Computer", true) -> DevType.PC_WIN; else -> DevType.UNKNOWN },
                            httpPort = port, protocol = if (isCam) "ONVIF" else "WSD"
                        )
                        out[ip] = out[ip]?.let { o -> if (o.type == DevType.UNKNOWN) f else o } ?: f
                    } catch (_: SocketTimeoutException) { }
                }
            }
        } catch (_: Exception) { }
        return out.values.toList()
    }

    // ---------- SNMP (impressoras, switches, roteadores) ----------
    private val OIDS = listOf(
        "1.3.6.1.2.1.1.1.0",          // sysDescr
        "1.3.6.1.2.1.1.5.0",          // sysName
        "1.3.6.1.2.1.25.3.2.1.3.1",   // hrDeviceDescr (modelo da impressora)
        "1.3.6.1.2.1.2.2.1.6.1",      // MAC interface 1
        "1.3.6.1.2.1.2.2.1.6.2"       // MAC interface 2
    )

    private fun snmp(subnetBroadcast: String?): List<FoundDevice> {
        val out = HashMap<String, FoundDevice>()
        try {
            DatagramSocket().use { s ->
                s.broadcast = true; s.soTimeout = 400
                val req = Snmp.getRequest("public", OIDS)
                for (dst in listOfNotNull("255.255.255.255", subnetBroadcast).distinct())
                    try { s.send(DatagramPacket(req, req.size, InetAddress.getByName(dst), 161)) } catch (_: Exception) { }
                val end = System.currentTimeMillis() + 2500
                val buf = ByteArray(4096)
                while (System.currentTimeMillis() < end) {
                    try {
                        val p = DatagramPacket(buf, buf.size); s.receive(p)
                        val ip = p.address.hostAddress ?: continue
                        val vb = Snmp.parseResponse(buf.copyOf(p.length))
                        val descr = vb["1.3.6.1.2.1.1.1.0"]?.let { Snmp.str(it) } ?: ""
                        val hr = vb["1.3.6.1.2.1.25.3.2.1.3.1"]?.let { Snmp.str(it) }
                        val mac = listOf("1.3.6.1.2.1.2.2.1.6.1", "1.3.6.1.2.1.2.2.1.6.2").firstNotNullOfOrNull { o -> vb[o]?.let { Snmp.mac(it) } }
                        val text = (descr + " " + (hr ?: "")).lowercase()
                        val printer = hr != null || listOf("printer", "laserjet", "epson", "brother", "kyocera", "ricoh", "canon", "lexmark", "xerox", "samsung m", "elgin").any { text.contains(it) }
                        out[ip] = FoundDevice(
                            ip = ip, mac = mac, model = hr ?: descr.take(80).ifBlank { null },
                            vendor = null, type = if (printer) DevType.PRINTER else DevType.UNKNOWN,
                            note = vb["1.3.6.1.2.1.1.5.0"]?.let { "Nome: " + Snmp.str(it) }, protocol = "SNMP"
                        )
                    } catch (_: SocketTimeoutException) { }
                }
            }
        } catch (_: Exception) { }
        return out.values.toList()
    }
}

/** SNMP v1 mínimo (GetRequest + leitura da resposta). */
object Snmp {
    private fun len(n: Int): ByteArray = when {
        n < 128 -> byteArrayOf(n.toByte())
        n < 256 -> byteArrayOf(0x81.toByte(), n.toByte())
        else -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte())
    }
    private fun tlv(tag: Int, v: ByteArray) = byteArrayOf(tag.toByte()) + len(v.size) + v
    private fun oid(s: String): ByteArray {
        val p = s.split(".").map { it.toLong() }
        val b = ByteArrayOutputStream()
        b.write((p[0] * 40 + p[1]).toInt())
        for (x in p.drop(2)) {
            val tmp = mutableListOf<Int>(); var v = x
            tmp += (v and 0x7f).toInt(); v = v shr 7
            while (v > 0) { tmp += ((v and 0x7f) or 0x80).toInt(); v = v shr 7 }
            tmp.reversed().forEach { b.write(it) }
        }
        return b.toByteArray()
    }

    fun getRequest(community: String, oids: List<String>): ByteArray {
        val vbs = oids.fold(ByteArray(0)) { acc, o -> acc + tlv(0x30, tlv(0x06, oid(o)) + byteArrayOf(0x05, 0)) }
        val pdu = tlv(0xA0, tlv(0x02, byteArrayOf(0x31)) + tlv(0x02, byteArrayOf(0)) + tlv(0x02, byteArrayOf(0)) + tlv(0x30, vbs))
        return tlv(0x30, tlv(0x02, byteArrayOf(0)) + tlv(0x04, community.toByteArray()) + pdu)
    }

    private class Node(val tag: Int, val start: Int, val len: Int)

    private fun read(b: ByteArray, pos: Int): Node? {
        if (pos + 2 > b.size) return null
        val tag = b[pos].toInt() and 0xff
        var l = b[pos + 1].toInt() and 0xff; var hdr = 2
        if (l and 0x80 != 0) {
            val n = l and 0x7f; l = 0
            for (i in 0 until n) l = (l shl 8) or (b[pos + 2 + i].toInt() and 0xff)
            hdr += n
        }
        if (pos + hdr + l > b.size) return null
        return Node(tag, pos + hdr, l)
    }

    private fun children(b: ByteArray, n: Node): List<Node> {
        val out = mutableListOf<Node>(); var p = n.start
        while (p < n.start + n.len) { val c = read(b, p) ?: break; out += c; p = c.start + c.len }
        return out
    }

    private fun oidStr(b: ByteArray, n: Node): String {
        val parts = mutableListOf<Long>()
        val first = b[n.start].toInt() and 0xff
        parts += (first / 40).toLong(); parts += (first % 40).toLong()
        var v = 0L
        for (i in n.start + 1 until n.start + n.len) {
            val x = b[i].toInt() and 0xff
            v = (v shl 7) or (x and 0x7f).toLong()
            if (x and 0x80 == 0) { parts += v; v = 0 }
        }
        return parts.joinToString(".")
    }

    /** Retorna OID -> bytes do valor. */
    fun parseResponse(b: ByteArray): Map<String, ByteArray> {
        val out = HashMap<String, ByteArray>()
        try {
            val msg = read(b, 0) ?: return out
            val pdu = children(b, msg).getOrNull(2) ?: return out
            val vbl = children(b, pdu).getOrNull(3) ?: return out
            for (vb in children(b, vbl)) {
                val kv = children(b, vb); if (kv.size < 2) continue
                val v = kv[1]
                if (v.tag == 0x80 || v.tag == 0x81 || v.tag == 0x82 || v.tag == 0x05) continue
                out[oidStr(b, kv[0])] = b.copyOfRange(v.start, v.start + v.len)
            }
        } catch (_: Exception) { }
        return out
    }

    fun str(v: ByteArray) = String(v, Charsets.ISO_8859_1).filter { it.code in 32..126 || it.code > 160 }.trim()
    fun mac(v: ByteArray): String? = if (v.size == 6 && v.any { it.toInt() != 0 }) v.joinToString(":") { "%02X".format(it) } else null
}

/** Fabricante pelo MAC (base OUI incluída no app). */
object Oui {
    @Volatile private var map: Map<String, String>? = null
    fun vendor(ctx: Context, mac: String): String? {
        val m = map ?: synchronized(this) {
            map ?: try {
                ctx.assets.open("oui.txt").bufferedReader().useLines { seq ->
                    seq.mapNotNull { l -> val t = l.split('\t'); if (t.size >= 2) t[0] to t[1] else null }.toMap()
                }
            } catch (_: Exception) { emptyMap() }.also { map = it }
        }
        val key = mac.uppercase().replace(":", "").replace("-", "").take(6)
        return m[key]
    }
}
