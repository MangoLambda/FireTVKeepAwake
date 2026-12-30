package ca.awake

import android.content.Context
import android.net.*
import android.net.nsd.*
import android.net.wifi.WifiManager
import java.net.*
import java.nio.ByteBuffer
import kotlinx.coroutines.*

data class Device(
    val ip: String,
    val port: Int = 5555,
    val name: String = "",
    val id: String = "",
    val open: Boolean = false,
) {
    val endpoint
        get() = "$ip:$port"
}

fun merge(list: List<Device>, next: Device): List<Device> {
    val old = list.firstOrNull { it.endpoint == next.endpoint } ?: return list + next
    return list.map {
        if (it != old) it
        else old.copy(name = old.name.ifBlank { next.name }, open = old.open || next.open)
    }
}

fun ipv4(ip: String): Int? {
    val parts = ip.split('.')
    if (
        parts.size != 4 ||
            parts.any {
                it.length !in 1..3 ||
                    it.any { c -> c !in '0'..'9' } ||
                    it.toInt() > 255 ||
                    it.toInt().toString() != it
            }
    )
        return null
    return parts.fold(0) { acc, s -> acc.shl(8) or s.toInt() }
}

fun address(ip: Int) = InetAddress.getByAddress(ByteBuffer.allocate(4).putInt(ip).array())

data class Subnet(val me: Int, val prefix: Int) {
    private val mask = -1 shl (32 - prefix)
    private val base = me and mask

    fun allows(host: Int) =
        prefix in 1..30 &&
            host != me &&
            host and mask == base &&
            host != base &&
            host != (base or mask.inv()) &&
            host.ushr(24) !in listOf(0, 127) &&
            host.ushr(24) < 224

    fun nearby(): List<Int> {
        val start = me and (-1 shl (32 - prefix.coerceAtLeast(24)))
        return (0..255).map { start + it }.filter(::allows).take(253)
    }
}

class NoLan : Exception()

class OffLan : Exception()

data class Lan(val network: Network, val subnet: Subnet) {
    fun target(d: Device): InetSocketAddress {
        val ip = ipv4(d.ip)?.takeIf(subnet::allows) ?: throw OffLan()
        return InetSocketAddress(address(ip), d.port)
    }
}

fun Context.lan(): Lan {
    val cm = getSystemService(ConnectivityManager::class.java)
    val net = cm.activeNetwork ?: throw NoLan()
    val caps = cm.getNetworkCapabilities(net) ?: throw NoLan()
    if (
        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
            !(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
    )
        throw NoLan()
    val link =
        cm.getLinkProperties(net)?.linkAddresses?.firstOrNull {
            it.address is Inet4Address && it.prefixLength in 1..30
        } ?: throw NoLan()
    return Lan(net, Subnet(ByteBuffer.wrap(link.address.address).int, link.prefixLength))
}

@Suppress("DEPRECATION")
suspend fun Context.discover(active: Boolean, emit: (Device) -> Unit) = coroutineScope {
    val lan = lan()
    val alive = coroutineContext.job
    fun offer(ip: String?, name: String) {
        if (alive.isActive && ip != null && ipv4(ip)?.let(lan.subnet::allows) == true)
            emit(Device(ip, name = name.take(72)))
    }
    val nsd = getSystemService(NsdManager::class.java)
    val listener =
        object : NsdManager.DiscoveryListener {
            override fun onServiceFound(s: NsdServiceInfo) {
                if (!alive.isActive) return
                runCatching {
                    nsd.resolveService(
                        s,
                        object : NsdManager.ResolveListener {
                            override fun onServiceResolved(info: NsdServiceInfo) {
                                if (info.port == 5555)
                                    offer(info.host?.hostAddress, info.serviceName)
                            }

                            override fun onResolveFailed(info: NsdServiceInfo, code: Int) {}
                        },
                    )
                }
            }

            override fun onServiceLost(s: NsdServiceInfo) {}

            override fun onDiscoveryStarted(s: String) {}

            override fun onDiscoveryStopped(s: String) {}

            override fun onStartDiscoveryFailed(s: String, c: Int) {}

            override fun onStopDiscoveryFailed(s: String, c: Int) {}
        }
    val lock = getSystemService(WifiManager::class.java)?.createMulticastLock("awake-discovery")
    runCatching { lock?.acquire() }
    runCatching { nsd.discoverServices("_adb._tcp.", NsdManager.PROTOCOL_DNS_SD, listener) }
    try {
        launch(Dispatchers.IO) {
            runCatching {
                DatagramSocket().use { socket ->
                    lan.network.bindSocket(socket)
                    socket.soTimeout = 350
                    val query =
                        ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: ssdp:all\r\n\r\n")
                            .toByteArray()
                    socket.send(
                        DatagramPacket(
                            query,
                            query.size,
                            InetAddress.getByName("239.255.255.250"),
                            1900,
                        )
                    )
                    val end = System.nanoTime() + 4_000_000_000
                    while (isActive && System.nanoTime() < end) {
                        val p = DatagramPacket(ByteArray(4096), 4096)
                        try {
                            socket.receive(p)
                        } catch (_: SocketTimeoutException) {
                            continue
                        }
                        val headers = String(p.data, 0, p.length)
                        if (
                            Regex(
                                    "fire[ -]?tv|amazon|dial-multiscreen|mediarenderer",
                                    RegexOption.IGNORE_CASE,
                                )
                                .containsMatchIn(headers)
                        )
                            offer(
                                p.address.hostAddress,
                                if (headers.contains("amazon", true)) "Amazon" else "",
                            )
                    }
                }
            }
        }
        if (active) {
            val hosts = lan.subnet.nearby()
            repeat(10) { worker ->
                launch(Dispatchers.IO) {
                    for (i in worker until hosts.size step 10) {
                        ensureActive()
                        val host = address(hosts[i])
                        runCatching {
                            lan.network.socketFactory.createSocket().use {
                                it.connect(InetSocketAddress(host, 5555), 380)
                            }
                            emit(Device(host.hostAddress!!, open = true))
                        }
                    }
                }
            }
        }
        delay(4800)
    } finally {
        runCatching { nsd.stopServiceDiscovery(listener) }
        if (lock?.isHeld == true) lock.release()
    }
}
