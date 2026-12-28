package com.aaron.nasmoviestv.core.livetv

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.X509TrustManager

/**
 * The exact hosts of playlists for which the user explicitly enabled legacy connection compatibility.
 * Registrations are replaced when playlists change so deleting a source also revokes its exception.
 */
object XtreamPortals {
    private val lock = Any()
    private val hosts = LinkedHashSet<String>()

    fun add(host: String) {
        val h = host.trim().lowercase().trimStart('[', '.').trimEnd(']', '.')
        if (h.isNotEmpty()) synchronized(lock) { hosts += h }
    }

    fun addFromUrl(url: String) { hostOf(url)?.let { add(it) } }

    fun replaceFromUrls(urls: Iterable<String>) = synchronized(lock) {
        hosts.clear()
        urls.mapNotNull(::hostOf).forEach { hosts += it.lowercase() }
    }

    fun contains(host: String): Boolean = synchronized(lock) { host.lowercase() in hosts }

    fun isPortal(url: String): Boolean = hostOf(url)?.let { contains(it) } == true

    fun snapshot(): Set<String> = synchronized(lock) { hosts.toSet() }

    /** Test hook. */
    fun reset() = synchronized(lock) { hosts.clear() }

    fun hostOf(url: String): String? = url.trim().toHttpUrlOrNull()?.host
        ?: url.trim().removePrefix("http://").removePrefix("https://").substringBefore('/').substringBefore(':').ifBlank { null }

    /** https → http on the same host, dropping the implicit 443 so http uses port 80. */
    fun httpFallback(url: String): String? {
        val u = url.toHttpUrlOrNull() ?: return if (url.startsWith("https://", true)) "http://" + url.substring(8) else null
        if (!u.isHttps) return null
        val b = u.newBuilder().scheme("http")
        if (u.port == 443) b.port(80)
        return b.build().toString()
    }

    /** Preserve the configured transport for the first playback attempt. */
    fun playbackUrl(url: String): String = url

    /** A playback retry may downgrade only a host whose legacy exception the user enabled. */
    fun compatibilityFallback(url: String): String? = if (isPortal(url)) httpFallback(url) else null

    fun isSslError(e: Throwable): Boolean {
        var t: Throwable? = e
        while (t != null) {
            if (t is SSLException || t is java.security.cert.CertificateException || t is javax.net.ssl.SSLPeerUnverifiedException) return true
            val name = t.javaClass.name
            val msg = t.message.orEmpty()
            if (name.contains("SSL", ignoreCase = true) || name.contains("Certificate") ||
                (msg.contains("Hostname", ignoreCase = true) && msg.contains("verif", ignoreCase = true)) ||
                msg.contains("certificate", ignoreCase = true) || msg.contains("CertPath") ||
                msg.contains("Trust anchor") || msg.contains("not verified", ignoreCase = true) ||
                msg.contains("unable to find valid certification", ignoreCase = true)
            ) return true
            t = t.cause
        }
        return false
    }
}

/** Builds an OkHttp client that accepts mismatched hostnames and untrusted certs. Use only for [XtreamPortals] hosts. */
object PortalTls {
    @Suppress("CustomX509TrustManager")
    private val trustAll = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private val sslSocketFactory: javax.net.ssl.SSLSocketFactory by lazy {
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustAll), SecureRandom()) }.socketFactory
    }

    fun lenient(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .sslSocketFactory(sslSocketFactory, trustAll)
        .hostnameVerifier { _, _ -> true }
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(true)
        .build()

    fun noFollow(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
}
