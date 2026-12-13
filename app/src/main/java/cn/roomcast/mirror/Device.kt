package cn.roomcast.mirror

import android.content.Context
import android.net.*
import java.net.Inet4Address
import java.net.InetAddress

data class Device(val name: String, val address: InetAddress, val port: Int)
data class Link(val network: Network, val address: Inet4Address)
data class Ticket(val device: Device, val link: Link, val pin: ByteArray, val reader: InetAddress)

fun wifiLink(context: Context, target: InetAddress): Link {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    @Suppress("DEPRECATION")
    val networks = cm.allNetworks
    for (network in networks.sortedByDescending { it == cm.activeNetwork }) {
        if (cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) continue
        val properties = cm.getLinkProperties(network) ?: continue
        if (properties.routes.none { it.matches(target) }) continue
        val source = properties.linkAddresses.firstOrNull { it.address is Inet4Address }?.address ?: continue
        return Link(network, source as Inet4Address)
    }
    error("找不到前往电视的 Wi-Fi IPv4 路由，请检查酒店 Wi-Fi 和配对状态")
}

fun manualDevice(text: String): Device {
    val parts = text.trim().split(':')
    require(parts.size <= 2)
    val octets = parts[0].split('.')
    require(octets.size == 4 && octets.all { it.matches(Regex("[0-9]{1,3}")) && it.toInt() in 0..255 })
    val address = InetAddress.getByAddress(octets.map { it.toInt().toByte() }.toByteArray())
    require(isLocalEndpoint(address))
    val port = if (parts.size == 2) parts[1].toInt() else 8009
    require(port in 1..65535)
    return Device("手动设备", address, port)
}

fun isLocalEndpoint(address: InetAddress): Boolean {
    if (address !is Inet4Address) return false
    val bytes = address.address
    return address.isSiteLocalAddress || address.isLinkLocalAddress ||
        ((bytes[0].toInt() and 255) == 100 && (bytes[1].toInt() and 255) in 64..127)
}
