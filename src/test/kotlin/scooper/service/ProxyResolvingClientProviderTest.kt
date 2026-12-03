package scooper.service

import com.scoopai.tools.http.ProxyConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.net.Authenticator
import java.net.CookieHandler
import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpHeaders
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.time.Duration
import java.util.Optional
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLParameters

/** Minimal HttpClient seam used to observe which client each request selects. */
internal class ProxyRecordingHttpClient(
    private val responder: (HttpRequest) -> Pair<Int, Any> = { 200 to "{}" },
) : HttpClient() {
    val requests = mutableListOf<HttpRequest>()

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any?> send(
        request: HttpRequest,
        responseBodyHandler: HttpResponse.BodyHandler<T>,
    ): HttpResponse<T> {
        requests.add(request)
        val (status, body) = responder(request)
        return ProxyFakeResponse(status, body) as HttpResponse<T>
    }

    override fun <T : Any?> sendAsync(
        request: HttpRequest,
        responseBodyHandler: HttpResponse.BodyHandler<T>,
    ): CompletableFuture<HttpResponse<T>> = throw UnsupportedOperationException()

    override fun <T : Any?> sendAsync(
        request: HttpRequest,
        responseBodyHandler: HttpResponse.BodyHandler<T>,
        pushPromiseHandler: HttpResponse.PushPromiseHandler<T>,
    ): CompletableFuture<HttpResponse<T>> = throw UnsupportedOperationException()

    override fun cookieHandler(): Optional<CookieHandler> = Optional.empty()
    override fun connectTimeout(): Optional<Duration> = Optional.empty()
    override fun followRedirects(): HttpClient.Redirect = HttpClient.Redirect.NEVER
    override fun proxy(): Optional<ProxySelector> = Optional.empty()
    override fun sslContext(): SSLContext = SSLContext.getDefault()
    override fun sslParameters(): SSLParameters = SSLParameters()
    override fun authenticator(): Optional<Authenticator> = Optional.empty()
    override fun version(): HttpClient.Version = HttpClient.Version.HTTP_1_1
    override fun executor(): Optional<Executor> = Optional.empty()
    override fun newWebSocketBuilder(): WebSocket.Builder = throw UnsupportedOperationException()
}

internal class ProxyFakeResponse<T>(
    private val status: Int,
    private val body: T,
) : HttpResponse<T> {
    override fun statusCode(): Int = status
    override fun request(): HttpRequest? = null
    override fun previousResponse(): Optional<HttpResponse<T>> = Optional.empty()
    override fun headers(): HttpHeaders =
        HttpHeaders.of(emptyMap<String, List<String>>()) { _, _ -> true }
    override fun body(): T = body
    override fun sslSession(): Optional<javax.net.ssl.SSLSession> = Optional.empty()
    override fun uri(): URI = URI.create("http://localhost")
    override fun version(): HttpClient.Version = HttpClient.Version.HTTP_1_1
}

class ProxyResolvingClientProviderTest {

    @Test
    fun `same raw proxy value returns the cached client`() {
        var created = 0
        val provider = ProxyResolvingClientProvider(
            readProxyRaw = { "none" },
            createClient = { _, _ ->
                created++
                ProxyRecordingHttpClient()
            },
        )

        val first = provider.current()
        val second = provider.current()

        assertSame(first, second)
        assertEquals(1, created)
    }

    @Test
    fun `changed raw proxy value rebuilds the client`() {
        var raw = "none"
        var created = 0
        val provider = ProxyResolvingClientProvider(
            readProxyRaw = { raw },
            createClient = { _, _ ->
                created++
                ProxyRecordingHttpClient()
            },
        )

        val first = provider.current()
        raw = "default"
        val second = provider.current()

        assertNotSame(first, second)
        assertEquals(2, created)
    }

    @Test
    fun `raw values with the same policy still rebuild`() {
        var raw = ""
        var created = 0
        val provider = ProxyResolvingClientProvider(
            readProxyRaw = { raw },
            createClient = { _, _ ->
                created++
                ProxyRecordingHttpClient()
            },
        )

        provider.current()
        raw = "default"
        provider.current()

        assertEquals(2, created)
    }

    @Test
    fun `provider resolves the parsed proxy before building a client`() {
        var seen: ProxyConfig? = null
        val provider = ProxyResolvingClientProvider(
            readProxyRaw = { "user:pass@host:3128" },
            createClient = { proxy, _ ->
                seen = proxy
                ProxyRecordingHttpClient()
            },
        )

        provider.current()

        assertEquals(ProxyConfig.Custom("host", 3128, "user", "pass"), seen)
    }

    @Test
    fun `invalid raw proxy falls back to System without throwing`() {
        var seen: ProxyConfig? = null
        val provider = ProxyResolvingClientProvider(
            readProxyRaw = { "currentuser@host:3128" },
            createClient = { proxy, _ ->
                seen = proxy
                ProxyRecordingHttpClient()
            },
        )

        provider.current()

        assertEquals(ProxyConfig.System, seen)
        assertTrue(provider.current() === provider.current())
    }
}
