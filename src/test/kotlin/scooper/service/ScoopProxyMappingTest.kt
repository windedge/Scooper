package scooper.service

import com.scoopai.tools.http.ProxyConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import scooper.data.ScoopConfig
import scooper.data.UIConfig
import scooper.repository.ConfigRepository
import scooper.util.ScoopConfigManager
import java.io.File

/**
 * Table driven contract for the host mapping of the scoop proxy string into
 * the engine ProxyConfig. The grammar itself belongs to ScoopProxyParser;
 * these cases pin the host fallback and warning behavior.
 */
class ScoopProxyMappingTest {

    @TempDir
    lateinit var tempDir: File

    private data class Case(
        val raw: String,
        val expected: ProxyConfig,
        val invalid: Boolean,
    )

    private val cases = listOf(
        Case("", ProxyConfig.System, false),
        Case("default", ProxyConfig.System, false),
        Case("none", ProxyConfig.Direct, false),
        Case(
            "user:pass@host:3128",
            ProxyConfig.Custom("host", 3128, "user", "pass"),
            false,
        ),
        Case("currentuser@host:3128", ProxyConfig.System, true),
        Case("http://host:3128", ProxyConfig.System, true),
    )

    @Test
    fun `raw scoop values map to engine proxy policies`() {
        cases.forEach { case ->
            val result = ScoopProxyMapper.map(case.raw)
            assertEquals(case.expected, result.proxy, case.raw)
            assertEquals(case.invalid, result.warning != null, case.raw)
            if (case.invalid) assertTrue(result.warning!!.contains("Invalid proxy"), case.raw)
        }
    }

    @Test
    fun `null raw value maps to System without a warning`() {
        val result = ScoopProxyMapper.map(null)
        assertEquals(ProxyConfig.System, result.proxy)
        assertNull(result.warning)
    }

    @Test
    fun `readProxy reads the scoop config file and maps its proxy value`() {
        val file = File(tempDir, "config.json")
        file.writeText("{}")
        ScoopConfigManager.writeScoopConfig(ScoopConfig(proxy = "none"), file)
        val store = AiSettingsStore(FakeConfigRepository())

        assertEquals(ProxyConfig.Direct, store.readProxy(file))
    }

    @Test
    fun `readProxy falls back to System for an invalid scoop proxy value`() {
        val file = File(tempDir, "config.json")
        file.writeText("{}")
        ScoopConfigManager.writeScoopConfig(ScoopConfig(proxy = "currentuser@host:3128"), file)
        val store = AiSettingsStore(FakeConfigRepository())

        assertEquals(ProxyConfig.System, store.readProxy(file))
        assertFalse(store.readProxyMapping(file).warning.isNullOrBlank())
    }

    private class FakeConfigRepository : ConfigRepository() {
        private var config = UIConfig()
        override fun getConfig(): UIConfig = config
        override fun setConfig(config: UIConfig) {
            this.config = config
        }
    }
}
