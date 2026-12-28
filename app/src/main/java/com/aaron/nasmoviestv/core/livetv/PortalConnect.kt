package com.aaron.nasmoviestv.core.livetv

import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * IPTV HTTP stack: every A/AAAA via [AllRecordsDns], 60s connect (same as iPhone Sable),
 * no proxy, no shared failed-route cache. OkHttp itself performs the TCP connect so the
 * platform Network is used (no unbound raw Socket preflight).
 */
object AllRecordsDns : Dns {
    private val lock = Any()
    private val preferred = LinkedHashMap<String, List<InetAddress>>()

    fun prefer(host: String, first: List<InetAddress>) {
        if (host.isBlank() || first.isEmpty()) return
        synchronized(lock) { preferred[host.trim().lowercase().trimStart('[').trimEnd(']')] = first.toList() }
    }

    fun clear() = synchronized(lock) { preferred.clear() }

    override fun lookup(hostname: String): List<InetAddress> {
        val raw = try {
            InetAddress.getAllByName(hostname).toList()
        } catch (e: Exception) {
            throw UnknownHostException(hostname).initCause(e)
        }
        if (raw.isEmpty()) throw UnknownHostException(hostname)
        val pref = synchronized(lock) { preferred[hostname.lowercase()] }
        return order(if (pref != null) pref + raw else raw)
    }

    /** Interleave AAAA and A so both families are tried (happy eyeballs), IPv6 first. */
    fun order(addrs: List<InetAddress>): List<InetAddress> {
        val v6 = addrs.filterIsInstance<Inet6Address>()
        val v4 = addrs.filterIsInstance<Inet4Address>()
        val other = addrs.filter { it !is Inet4Address && it !is Inet6Address }
        val out = ArrayList<InetAddress>(addrs.size)
        var i = 0
        while (i < v6.size || i < v4.size) {
            if (i < v6.size) out += v6[i]
            if (i < v4.size) out += v4[i]
            i++
        }
        out += other
        return out.distinctBy { it.hostAddress }
    }
}

object PortalConnect {
    /** Matches iPhone Sable URLSession timeoutInterval (60s). */
    const val CONNECT_TIMEOUT_MS = 60_000
    /** After the typed URL has been tried, extra ports use a short connect so dead ports don't stall. */
    const val ALT_CONNECT_TIMEOUT_MS = 8_000
    /** Extra HTTP ports when the user didn't type one. 25461 is the classic Xtream panel port. */
    val altHttpPorts = listOf(8080, 8000, 25461, 2095, 2082)

    /**
     * A dedicated client (fresh [ConnectionPool] / route database) so a failed port 80
     * isn't remembered and skipped. No proxy; all A/AAAA via [AllRecordsDns].
     */
    fun client(lenientTls: Boolean, connectTimeoutMs: Int = CONNECT_TIMEOUT_MS): OkHttpClient {
        val b = OkHttpClient.Builder()
            .connectTimeout(connectTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .proxy(Proxy.NO_PROXY)
            .dns(AllRecordsDns)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectionPool(ConnectionPool(8, 1, TimeUnit.MINUTES))
        return if (lenientTls) PortalTls.lenient(b.build()) else b.build()
    }

    fun evict(vararg clients: OkHttpClient) {
        clients.forEach { runCatching { it.connectionPool.evictAll() } }
    }

    fun shortError(e: Throwable): String {
        val m = (e.message ?: e.javaClass.simpleName).replace('\n', ' ')
        return when {
            m.contains("timeout", true) || m.contains("timed out", true) || m.contains("after ") -> "timed out"
            m.contains("ECONNREFUSED", true) || m.contains("refused", true) -> "refused"
            m.contains("ENETUNREACH", true) || m.contains("EHOSTUNREACH", true) || m.contains("unreachable", true) -> "unreachable"
            m.contains("SSL", true) || m.contains("certificate", true) || m.contains("Hostname", true) -> "tls"
            m.contains("Unable to resolve", true) || m.contains("UnknownHost", true) -> "no dns"
            else -> m.take(80)
        }
    }
}
