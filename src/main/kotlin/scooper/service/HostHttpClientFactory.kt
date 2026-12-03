package scooper.service

import com.scoopai.tools.http.HttpClients
import com.scoopai.tools.http.ProxyConfig
import org.slf4j.LoggerFactory
import scooper.util.ScoopConfigManager
import java.net.http.HttpClient
import java.time.Duration

/** Builds host JDK clients through the same proxy seam as the engine. */
object HostHttpClientFactory {
    fun create(
        proxy: ProxyConfig = ProxyConfig.System,
        connectTimeout: Duration = Duration.ofSeconds(30),
        followRedirects: HttpClient.Redirect = HttpClient.Redirect.NORMAL,
    ): HttpClient = HttpClients.create(proxy, connectTimeout, followRedirects)

    /** Provider with JDK default proxy behavior, used when no provider is injected. */
    fun legacyProvider(): ProxyResolvingClientProvider =
        ProxyResolvingClientProvider(readProxyRaw = { "default" })
}

/**
 * Caches one client per raw scoop proxy string. The raw value is the key so
 * editing the setting always rebuilds the client, even when two raw values
 * map to the same ProxyConfig.
 */
class ProxyResolvingClientProvider(
    private val readProxyRaw: () -> String = { ScoopConfigManager.readScoopConfig().proxy },
    private val connectTimeout: Duration = Duration.ofSeconds(30),
    private val createClient: (ProxyConfig, Duration) -> HttpClient = HostHttpClientFactory::create,
) {
    private val logger = LoggerFactory.getLogger(javaClass)
    private var cachedRaw: String? = null
    private var cachedClient: HttpClient? = null

    fun current(): HttpClient {
        val raw = readProxyRaw()
        synchronized(this) {
            val existing = cachedClient
            if (existing != null && cachedRaw == raw) return existing
            val mapping = ScoopProxyMapper.map(raw)
            mapping.warning?.let { logger.warn(it) }
            // Replaced clients are not closed: close() waits for in-flight
            // exchanges and would block the request that triggered the change.
            val client = createClient(mapping.proxy, connectTimeout)
            cachedRaw = raw
            cachedClient = client
            return client
        }
    }
}
