package scooper.service

import com.scoopai.tools.http.ProxyConfig
import com.scoopai.tools.http.ScoopProxyParser
import scooper.util.ScoopConfigManager
import java.io.File

/** Mapped proxy policy plus a warning marker for invalid scoop config values. */
data class ProxyMapping(
    val proxy: ProxyConfig,
    val warning: String?,
)

/** Host seam between the scoop config.json proxy string and the engine parser. */
object ScoopProxyMapper {
    fun map(raw: String?): ProxyMapping {
        return when (val parsed = ScoopProxyParser.parse(raw)) {
            is ScoopProxyParser.Result.Ok -> ProxyMapping(parsed.config, null)
            is ScoopProxyParser.Result.Invalid -> ProxyMapping(
                ProxyConfig.System,
                "Invalid proxy setting '${parsed.raw}': ${parsed.reason}",
            )
        }
    }

    fun map(file: File): ProxyMapping = map(ScoopConfigManager.readScoopConfig(file).proxy)
}
