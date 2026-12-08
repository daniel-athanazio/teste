package com.fninfohouse.rede.net

import android.content.Context
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

enum class DevType(val label: String) {
    SELF("Este celular"),
    ROUTER("Roteador / Gateway"),
    CAMERA("Câmera / DVR / NVR"),
    PRINTER("Impressora"),
    TV("Smart TV / Chromecast / TV Box"),
    APPLE("iPhone / iPad / Mac"),
    PHONE("Celular / Tablet"),
    PC_WIN("Computador Windows"),
    LINUX("Linux / NAS / Servidor"),
    IOT("IoT / Casa inteligente"),
    UNKNOWN("Desconhecido")
}

data class Device(
    val ip: String,
    var hostname: String? = null,
    var name: String? = null,
    var vendor: String? = null,
    var model: String? = null,
    var type: DevType = DevType.UNKNOWN,
    val openPorts: MutableSet<Int> = sortedSetOf(),
    val services: MutableSet<String> = sortedSetOf(),
    var httpTitle: String? = null,
    var httpServer: String? = null,
    var isGateway: Boolean = false,
    var isSelf: Boolean = false,
    var mac: String? = null,
    var serial: String? = null,
    var firmware: String? = null,
    var note: String? = null,
    var otherSubnet: Boolean = false,
    var httpPort: Int? = null
) {
    fun displayName(): String = name ?: model ?: hostname ?: ip
}

object Discovery {

    val FINGER_PORTS = intArrayOf(
        21, 22, 23, 53, 80, 139, 443, 445, 515, 554, 631, 1900, 3389, 5000, 5555,
        7000, 8000, 8008, 8009, 8080, 8443, 9100, 34567, 37777, 49152, 62078
    )

    private val MDNS_TYPES = listOf(
        "_http._tcp.", "_ipp._tcp.", "_printer._tcp.", "_pdl-datastream._tcp.", "_googlecast._tcp.",
        "_airplay._tcp.", "_raop._tcp.", "_smb._tcp.", "_workstation._tcp.", "_companion-link._tcp.",
        "_hap._tcp.", "_androidtvremote2._tcp.", "_amzn-wplay._tcp.", "_spotify-connect._tcp.",
        "_device-info._tcp.", "_scanner._tcp.", "_uscan._tcp.", "_onvif._tcp.", "_rtsp._tcp."
    )

    private val BRANDS = linkedMapOf(
        "tp-link" to "TP-Link", "tplink" to "TP-Link", "mercusys" to "Mercusys", "intelbras" to "Intelbras",
        "huawei" to "Huawei", "zte" to "ZTE", "mikrotik" to "MikroTik", "routeros" to "MikroTik",
        "d-link" to "D-Link", "dlink" to "D-Link", "tenda" to "Tenda", "multilaser" to "Multilaser",
        "ubiquiti" to "Ubiquiti", "unifi" to "Ubiquiti", "cisco" to "Cisco", "fiberhome" to "FiberHome",
        "nokia" to "Nokia", "sagemcom" to "Sagemcom", "askey" to "Askey", "arris" to "Arris",
        "technicolor" to "Technicolor", "mitrastar" to "MitraStar", "greatek" to "Greatek",
        "hikvision" to "Hikvision", "app-webs" to "Hikvision", "dahua" to "Dahua", "jfl" to "JFL",
        "giga security" to "Giga", "xmeye" to "XMEye (genérico)", "uniview" to "Uniview",
        "hewlett" to "HP", "laserjet" to "HP", "deskjet" to "HP", "officejet" to "HP", "hp " to "HP",
        "epson" to "Epson", "brother" to "Brother", "canon" to "Canon", "kyocera" to "Kyocera",
        "ricoh" to "Ricoh", "elgin" to "Elgin", "bematech" to "Bematech",
        "samsung" to "Samsung", "lg" to "LG", "webos" to "LG", "xiaomi" to "Xiaomi", "redmi" to "Xiaomi",
        "poco" to "Xiaomi", "mi box" to "Xiaomi", "motorola" to "Motorola", "moto " to "Motorola",
        "apple" to "Apple", "iphone" to "Apple", "ipad" to "Apple", "macbook" to "Apple", "imac" to "Apple",
        "sony" to "Sony", "bravia" to "Sony", "philips" to "Philips", "tcl" to "TCL", "roku" to "Roku",
        "amazon" to "Amazon", "echo" to "Amazon", "fire tv" to "Amazon", "google" to "Google",
        "chromecast" to "Google", "nest" to "Google", "positivo" to "Positivo", "dell" to "Dell",
        "lenovo" to "Lenovo", "acer" to "Acer", "asus" to "ASUS", "synology" to "Synology",
        "qnap" to "QNAP", "raspberry" to "Raspberry Pi", "espressif" to "Espressif (IoT)",
        "tuya" to "Tuya (IoT)", "sonoff" to "Sonoff", "shelly" to "Shelly", "positivo casa" to "Positivo Casa Inteligente"
    )

    suspend fun scan(
        ctx: Context,
        onProgress: (done: Int, total: Int, phase: String) -> Unit,
        onDevice: (List<Device>) -> Unit
    ): List<Device> = coroutineScope {
        val link = NetUtils.lanLink(ctx) ?: return@coroutineScope emptyList()
        val myIp = link.ip ?: return@coroutineScope emptyList()
        val net = link.network
        val hosts = NetUtils.subnetHosts(myIp, link.prefix)
        val devices = ConcurrentHashMap<String, Device>()

        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java)
        val lock = wm?.createMulticastLock("fnrede")?.apply { setReferenceCounted(false); acquire() }

        try {
            // descoberta passiva em paralelo
            val ssdpJob = async(Dispatchers.IO) { ssdp() }
            val mdnsJob = async(Dispatchers.IO) { mdns(ctx) }
            val camJob = async(Dispatchers.IO) { CamDiscovery.all(ctx) }

            // varredura ativa
            val sem = Semaphore(64)
            val done = java.util.concurrent.atomic.AtomicInteger()
            hosts.map { h ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        if (NetUtils.hostAlive(h, 450, net)) {
                            devices.getOrPut(h) { Device(h) }
                            onDevice(snapshot(devices))
                        }
                        onProgress(done.incrementAndGet(), hosts.size, "Procurando dispositivos")
                    }
                }
            }.awaitAll()

            onProgress(0, 1, "Lendo UPnP / mDNS")
            val ssdp = ssdpJob.await()
            val mdns = mdnsJob.await()
            ssdp.forEach { (ip, info) ->
                val d = devices.getOrPut(ip) { Device(ip) }
                info.friendly?.let { d.name = d.name ?: it }
                info.manufacturer?.let { d.vendor = it }
                info.model?.let { d.model = it }
                info.deviceType?.let { d.services += "UPnP:" + it.substringAfterLast(":device:").substringBefore(":") }
                info.server?.let { d.httpServer = d.httpServer ?: it }
            }
            mdns.forEach { s ->
                val d = devices.getOrPut(s.ip) { Device(s.ip) }
                d.services += s.type.trim('.').removeSuffix("._tcp").removeSuffix("._udp").trimStart('_')
                if (d.name == null && s.name.isNotBlank()) d.name = s.name
                s.model?.let { d.model = d.model ?: it }
            }
            val mask = if (link.prefix == 0) 0 else (-1 shl (32 - link.prefix))
            val myNet = NetUtils.ipToInt(myIp) and mask
            camJob.await().forEach { f ->
                val same = try { (NetUtils.ipToInt(f.ip) and mask) == myNet } catch (_: Exception) { false }
                val d = devices.getOrPut(f.ip) { Device(f.ip) }
                synchronized(d) {
                    d.mac = d.mac ?: f.mac; d.vendor = f.vendor ?: d.vendor; d.model = f.model ?: d.model
                    d.serial = f.serial; d.firmware = f.firmware; d.note = f.note; d.httpPort = f.httpPort
                    d.otherSubnet = !same
                    d.services += f.protocol
                    if (f.type != DevType.UNKNOWN) d.type = f.type
                }
            }
            onDevice(snapshot(devices))

            // impressão digital de cada dispositivo
            val list = devices.values.filter { !it.otherSubnet }
            val fp = java.util.concurrent.atomic.AtomicInteger()
            list.map { d ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        fingerprint(d, net)
                        if (d.ip == myIp) { d.isSelf = true; d.name = d.name ?: android.os.Build.MODEL }
                        if (d.ip == link.gateway) d.isGateway = true
                        classify(d)
                        onProgress(fp.incrementAndGet(), list.size, "Identificando tipo e marca")
                        onDevice(snapshot(devices))
                    }
                }
            }.awaitAll()

            // garante gateway e este aparelho na lista
            link.gateway?.let { g -> devices.getOrPut(g) { Device(g, isGateway = true, type = DevType.ROUTER) } }
            devices.getOrPut(myIp) { Device(myIp, isSelf = true, type = DevType.SELF, name = android.os.Build.MODEL, vendor = android.os.Build.MANUFACTURER) }
            snapshot(devices).also(onDevice)
        } finally {
            lock?.release()
        }
    }

    private fun snapshot(m: Map<String, Device>): List<Device> =
        m.values.sortedBy { NetUtils.ipToInt(it.ip).toLong() and 0xffffffffL }.map { synchronized(it) { it.copy(openPorts = it.openPorts.toSortedSet(), services = it.services.toSortedSet()) } }

    private suspend fun fingerprint(d: Device, net: Network?) = coroutineScope {
        FINGER_PORTS.map { p -> async { if (NetUtils.tcpOpen(d.ip, p, 350, net)) synchronized(d) { d.openPorts += p } } }.awaitAll()
        if (d.hostname == null) d.hostname = NetUtils.reverseDns(d.ip)
        netbiosName(d.ip)?.let { nb -> synchronized(d) { if (d.name == null) d.name = nb; d.services += "NetBIOS" } }
        val httpPort = listOf(80, 8080, 8000, 443).firstOrNull { it in d.openPorts }
        if (httpPort != null) httpBanner(d.ip, httpPort, net)?.let { (title, server) ->
            d.httpTitle = title; if (server != null) d.httpServer = server
        }
    }

    fun classify(d: Device) {
        val text = listOfNotNull(d.name, d.vendor, d.model, d.hostname, d.httpTitle, d.httpServer, d.services.joinToString(" "))
            .joinToString(" ").lowercase() + " "
        if (d.vendor == null) d.vendor = BRANDS.entries.firstOrNull { text.contains(it.key) }?.value
        val p = d.openPorts
        val fromProtocol = d.type.takeIf { it != DevType.UNKNOWN && it != DevType.SELF && it != DevType.ROUTER }
        d.type = fromProtocol?.takeIf { !d.isSelf && !d.isGateway } ?: when {
            d.isSelf -> DevType.SELF
            d.isGateway -> DevType.ROUTER
            37777 in p || 34567 in p || 8000 in p && 554 in p || text.contains("hikvision") || text.contains("dahua") ||
                text.contains("onvif") || text.contains("nvr") || text.contains("dvr") || text.contains("camera") || text.contains("ipcam") -> DevType.CAMERA
            9100 in p || 631 in p || 515 in p || text.contains("printer") || text.contains("ipp") || text.contains("laserjet") ||
                text.contains("epson") || text.contains("impressora") -> DevType.PRINTER
            8008 in p || 8009 in p || text.contains("googlecast") || text.contains("androidtv") || text.contains("roku") ||
                text.contains("webos") || text.contains("smart tv") || text.contains("bravia") || text.contains("amzn") || text.contains("mediarenderer") -> DevType.TV
            62078 in p || text.contains("apple") || text.contains("iphone") || text.contains("ipad") || text.contains("companion-link") ||
                text.contains("airplay") -> DevType.APPLE
            3389 in p || 445 in p && 139 in p || text.contains("netbios") && 22 !in p || text.contains("desktop-") -> DevType.PC_WIN
            5555 in p || text.contains("android") || text.contains("galaxy") || text.contains("redmi") || text.contains("motorola") -> DevType.PHONE
            22 in p || text.contains("synology") || text.contains("qnap") || text.contains("linux") || text.contains("raspberry") -> DevType.LINUX
            text.contains("hap") || text.contains("espressif") || text.contains("tuya") || text.contains("sonoff") || text.contains("shelly") -> DevType.IOT
            (80 in p || 443 in p) && (text.contains("router") || text.contains("roteador") || text.contains("gateway") || text.contains("tp-link") ||
                text.contains("intelbras") || text.contains("mikrotik")) -> DevType.ROUTER
            else -> DevType.UNKNOWN
        }
    }

    // ---------- SSDP / UPnP ----------
    data class UpnpInfo(val server: String?, val friendly: String?, val manufacturer: String?, val model: String?, val deviceType: String?)

    private suspend fun ssdp(): Map<String, UpnpInfo> = withContext(Dispatchers.IO) {
        val locs = HashMap<String, Pair<String?, String?>>() // ip -> (location, server)
        try {
            MulticastSocket().use { s ->
                s.soTimeout = 800
                val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: ssdp:all\r\n\r\n").toByteArray()
                val grp = InetAddress.getByName("239.255.255.250")
                repeat(2) { s.send(DatagramPacket(msg, msg.size, grp, 1900)) }
                val end = System.currentTimeMillis() + 3500
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < end) {
                    try {
                        val pk = DatagramPacket(buf, buf.size)
                        s.receive(pk)
                        val txt = String(pk.data, 0, pk.length)
                        val ip = pk.address.hostAddress ?: continue
                        val loc = Regex("(?im)^location:\\s*(.+)$").find(txt)?.groupValues?.get(1)?.trim()
                        val srv = Regex("(?im)^server:\\s*(.+)$").find(txt)?.groupValues?.get(1)?.trim()
                        if (!locs.containsKey(ip) || locs[ip]?.first == null) locs[ip] = Pair(loc, srv)
                    } catch (_: java.net.SocketTimeoutException) { }
                }
            }
        } catch (_: Exception) { }
        locs.mapValues { (_, v) ->
            val xml = v.first?.let { fetch(it, 2500) }
            fun tag(t: String) = xml?.let { Regex("<$t>([^<]{1,120})</$t>", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)?.trim() }
            UpnpInfo(v.second, tag("friendlyName"), tag("manufacturer"), tag("modelName")?.let { m -> listOfNotNull(m, tag("modelNumber")).distinct().joinToString(" ") }, tag("deviceType"))
        }
    }

    // ---------- mDNS / Bonjour ----------
    data class MdnsHit(val ip: String, val name: String, val type: String, val model: String?)

    private suspend fun mdns(ctx: Context): List<MdnsHit> {
        val nsd = ctx.getSystemService(NsdManager::class.java) ?: return emptyList()
        val found = mutableListOf<NsdServiceInfo>()
        val listeners = mutableListOf<NsdManager.DiscoveryListener>()
        for (t in MDNS_TYPES) {
            val l = object : NsdManager.DiscoveryListener {
                override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {}
                override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
                override fun onDiscoveryStarted(serviceType: String?) {}
                override fun onDiscoveryStopped(serviceType: String?) {}
                override fun onServiceFound(info: NsdServiceInfo) { synchronized(found) { found += info } }
                override fun onServiceLost(info: NsdServiceInfo?) {}
            }
            try { nsd.discoverServices(t, NsdManager.PROTOCOL_DNS_SD, l); listeners += l } catch (_: Exception) { }
        }
        delay(5000)
        listeners.forEach { try { nsd.stopServiceDiscovery(it) } catch (_: Exception) { } }
        val out = mutableListOf<MdnsHit>()
        val unique = synchronized(found) { found.distinctBy { it.serviceName + it.serviceType } }.take(60)
        for (s in unique) {
            val r = withTimeoutOrNull(2500) { resolve(nsd, s) } ?: continue
            @Suppress("DEPRECATION")
            val ip = r.host?.hostAddress ?: continue
            if (ip.contains(":")) continue
            val attrs = r.attributes
            val model = listOf("md", "model", "ty", "product", "usb_MDL").firstNotNullOfOrNull { k -> attrs[k]?.let { String(it) } }
            out += MdnsHit(ip, r.serviceName ?: "", r.serviceType ?: s.serviceType ?: "", model)
        }
        return out
    }

    @Suppress("DEPRECATION")
    private suspend fun resolve(nsd: NsdManager, s: NsdServiceInfo): NsdServiceInfo? = suspendCancellableCoroutine { c ->
        try {
            nsd.resolveService(s, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) { if (c.isActive) c.resume(null) }
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) { if (c.isActive) c.resume(serviceInfo) }
            })
        } catch (_: Exception) { if (c.isActive) c.resume(null) }
    }

    // ---------- NetBIOS (nomes de PCs Windows) ----------
    private suspend fun netbiosName(ip: String): String? = withContext(Dispatchers.IO) {
        try {
            DatagramSocket().use { s ->
                s.soTimeout = 600
                val q = byteArrayOf(
                    0x12, 0x34, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0x20,
                    0x43, 0x4B, *ByteArray(30) { 0x41 }, 0, 0, 0x21, 0, 1
                )
                s.send(DatagramPacket(q, q.size, InetAddress.getByName(ip), 137))
                val buf = ByteArray(1024)
                val pk = DatagramPacket(buf, buf.size)
                s.receive(pk)
                val n = buf[56].toInt() and 0xff
                for (i in 0 until n) {
                    val off = 57 + i * 18
                    if (off + 18 > pk.length) break
                    val name = String(buf, off, 15).trim()
                    val suffix = buf[off + 15].toInt() and 0xff
                    val group = (buf[off + 16].toInt() and 0x80) != 0
                    if (suffix == 0 && !group && name.isNotBlank()) return@withContext name
                }
                null
            }
        } catch (_: Exception) { null }
    }

    // ---------- HTTP ----------
    private suspend fun httpBanner(ip: String, port: Int, net: Network?): Pair<String?, String?>? = withContext(Dispatchers.IO) {
        try {
            val scheme = if (port == 443) "https" else "http"
            val url = URL("$scheme://$ip:$port/")
            val c = (net?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
            if (c is javax.net.ssl.HttpsURLConnection) TrustAll.apply(c)
            c.connectTimeout = 1500; c.readTimeout = 1500
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "Mozilla/5.0")
            val server = c.getHeaderField("Server") ?: c.getHeaderField("WWW-Authenticate")
            val body = try { c.inputStream } catch (e: Exception) { c.errorStream }?.bufferedReader()?.use { r ->
                val cb = CharArray(16000); val n = r.read(cb); if (n > 0) String(cb, 0, n) else ""
            } ?: ""
            val title = Regex("<title[^>]*>([^<]{1,100})</title>", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1)?.trim()
            Pair(title, server)
        } catch (_: Exception) { null }
    }

    private fun fetch(u: String, timeout: Int): String? = try {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = timeout; c.readTimeout = timeout
        c.inputStream.bufferedReader().use { it.readText() }
    } catch (_: Exception) { null }
}
