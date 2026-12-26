package com.cleantv.app.adb

import android.content.Context
import android.net.wifi.WifiManager
import com.cleantv.app.data.TvDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

/**
 * Scans the current Wi-Fi subnet (/24) in parallel for Android TV / Fire TV devices
 * exposing ADB over Wi-Fi (TCP port 5555).
 */
class TvDiscovery(private val context: Context) {

    fun getLocalIpAddress(): String? {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                val addrs = intf.inetAddresses
                for (addr in addrs) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return addr.hostAddress
                    }
                }
            }
        } catch (_: Exception) {}

        // Fallback via WifiManager
        return try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val ip = wm.connectionInfo.ipAddress
            if (ip == 0) null
            else String.format(
                "%d.%d.%d.%d",
                ip and 0xff,
                ip shr 8 and 0xff,
                ip shr 16 and 0xff,
                ip shr 24 and 0xff
            )
        } catch (_: Exception) {
            null
        }
    }

    suspend fun scanSubnet(
        port: Int = 5555,
        timeoutMs: Int = 280,
        onProgress: ((Int, Int) -> Unit)? = null
    ): List<TvDevice> = withContext(Dispatchers.IO) {
        val localIp = getLocalIpAddress() ?: return@withContext emptyList()
        val subnetPrefix = localIp.substringBeforeLast(".")
        val semaphore = Semaphore(48)
        var scanned = 0
        val total = 254

        coroutineScope {
            val jobs = (1..254).map { hostNum ->
                async {
                    semaphore.withPermit {
                        val ip = "$subnetPrefix.$hostNum"
                        val found = if (ip != localIp && isPortOpen(ip, port, timeoutMs)) {
                            val name = tryResolveHostName(ip) ?: "TV ($ip)"
                            TvDevice(host = ip, port = port, name = name)
                        } else {
                            null
                        }
                        synchronized(this@coroutineScope) {
                            scanned++
                            onProgress?.invoke(scanned, total)
                        }
                        found
                    }
                }
            }
            jobs.awaitAll().filterNotNull().sortedBy { it.host }
        }
    }

    private fun isPortOpen(host: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun tryResolveHostName(ip: String): String? {
        return try {
            val addr = Inet4Address.getByName(ip)
            val host = addr.canonicalHostName
            if (host.isNullOrBlank() || host == ip) null else host.substringBefore(".")
        } catch (_: Exception) {
            null
        }
    }
}
