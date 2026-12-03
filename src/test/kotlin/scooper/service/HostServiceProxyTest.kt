package scooper.service

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.File

/** Host services resolve their HttpClient through the proxy provider per request. */
class HostServiceProxyTest {

    @TempDir
    lateinit var tempDir: File

    private fun providerWith(client: ProxyRecordingHttpClient, reads: () -> Unit): ProxyResolvingClientProvider =
        ProxyResolvingClientProvider(
            readProxyRaw = {
                reads()
                "none"
            },
            createClient = { _, _ -> client },
        )

    @Test
    fun `GitHubService resolves the client through the provider`() = runBlocking {
        val client = ProxyRecordingHttpClient { 200 to """{"tag_name":"v1.2.3"}""" }
        var reads = 0
        val service = GitHubService(providerWith(client) { reads++ })

        val release = service.fetchLatestRelease("owner", "repo")

        assertEquals("v1.2.3", release?.tag_name)
        assertEquals(1, reads)
        assertEquals(
            "https://api.github.com/repos/owner/repo/releases/latest",
            client.requests.single().uri().toString(),
        )
    }

    @Test
    fun `ScoopSearchService resolves the client through the provider`() = runBlocking {
        val client = ProxyRecordingHttpClient { 200 to """{"count":0,"value":[]}""" }
        var reads = 0
        val service = ScoopSearchService(providerWith(client) { reads++ })

        val result = service.search("test")

        assertEquals(0, result.count)
        assertEquals(1, reads)
        assertEquals("https://search.scooper.workers.dev/api/search", client.requests.single().uri().toString())
    }

    @Test
    fun `ManifestDownloader resolves the client through the provider`() {
        val client = ProxyRecordingHttpClient {
            200 to ByteArrayInputStream("payload".toByteArray())
        }
        var reads = 0
        val downloader = ManifestDownloader(providerWith(client) { reads++ })
        val dest = File(tempDir, "asset.bin")

        val result = downloader.download("http://example.invalid/asset.bin", dest, shouldCancel = { false })

        assertNotNull(result)
        assertEquals("payload", result!!.readText())
        assertEquals(1, reads)
        assertTrue(client.requests.any { it.method() == "GET" })
    }
}
