package scooper.service

import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import java.io.File
import java.net.URL
import java.net.URLClassLoader
import java.util.stream.Stream

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ScoopAiReleaseToolSetGuardTest {

    data class ToolSetCase(
        val className: String,
        val apiInterface: String,
        val toolNames: Set<String>,
    )

    companion object {
        private val TOOL_SETS = listOf(
            ToolSetCase(
                "com.scoopai.tools.github.JdkHttpGitHubApi",
                "com.scoopai.core.tools.api.GitHubApi",
                setOf(
                    "parseGitHubUrl",
                    "fetchRepoInfo",
                    "fetchLatestRelease",
                    "fetchAllReleases",
                    "listReleaseAssets",
                    "fetchFileContent",
                ),
            ),
            ToolSetCase(
                "com.scoopai.tools.web.JdkHttpWebFetcher",
                "com.scoopai.core.tools.api.WebFetcher",
                setOf("fetchWebPage", "fetchJson", "resolveRedirect"),
            ),
            ToolSetCase(
                "com.scoopai.tools.hash.StreamingHashComputer",
                "com.scoopai.core.tools.api.HashComputer",
                setOf("computeSha256FromUrl"),
            ),
            ToolSetCase(
                "com.scoopai.tools.archive.ZipArchiveInspector",
                "com.scoopai.core.tools.api.ArchiveInspector",
                setOf("listArchiveContents", "findExecutables", "detectInstallerType", "searchTextInArchive"),
            ),
            ToolSetCase(
                "com.scoopai.tools.manifest.FileManifestIo",
                "com.scoopai.core.tools.api.ManifestIo",
                setOf("validate", "write", "read"),
            ),
        )

        @JvmStatic
        fun toolSets(): Stream<Arguments> = TOOL_SETS.map { Arguments.of(it) }.stream()
    }

    private class ChildFirstLoader(urls: Array<URL>, parent: ClassLoader?) : URLClassLoader(urls, parent) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> = synchronized(getClassLoadingLock(name)) {
            var result = findLoadedClass(name)
            if (result == null) {
                result = if (name.startsWith("java.") || name.startsWith("javax.") ||
                    name.startsWith("jdk.") || name.startsWith("sun.") || name.startsWith("com.sun.")
                ) {
                    super.loadClass(name, false)
                } else {
                    try {
                        findClass(name)
                    } catch (_: ClassNotFoundException) {
                        super.loadClass(name, false)
                    }
                }
            }
            if (resolve) resolveClass(result)
            result
        }
    }

    private var releaseLoader: ChildFirstLoader? = null

    @BeforeAll
    fun openReleaseLoader() {
        // Prefer the proguardReleaseJars output: it is the direct result of the
        // release configuration and is not locked by a running Scooper.exe.
        val proguardDir = File("build/compose/tmp/main-release/proguard")
        val appDir = File("build/compose/binaries/main-release/app/Scooper/app")
        val jarDir = listOf(proguardDir, appDir).firstOrNull { dir ->
            dir.listFiles { file -> file.isFile && file.name.startsWith("scoop-ai-tools-jvm") }?.isNotEmpty() == true
        }
        assumeTrue(jarDir != null, "release build not found; run proguardReleaseJars first")

        val jars = jarDir!!.listFiles { file -> file.isFile && file.extension == "jar" }!!.toList()

        releaseLoader = ChildFirstLoader(jars.sortedBy { it.name }.map { it.toURI().toURL() }.toTypedArray(), javaClass.classLoader)
    }

    @AfterAll
    fun closeReleaseLoader() {
        releaseLoader?.close()
        releaseLoader = null
    }

    private fun loader(): ChildFirstLoader = releaseLoader ?: error("release loader is not open")

    /** Build a tool set without invoking a tool, using the same constructor inputs as DefaultToolRegistryFactory. */
    private fun instantiate(instanceClass: Class<*>, cache: () -> Any): Any {
        val constructor = instanceClass.declaredConstructors
            .filter { ctor -> ctor.parameterTypes.none { it.name == "kotlin.jvm.internal.DefaultConstructorMarker" } }
            .minByOrNull { it.parameterCount }
            ?: error("no usable constructor on ${instanceClass.name}")
        val args = constructor.parameterTypes.map { type ->
            when (type.name) {
                "com.scoopai.tools.cache.ScoopCacheManager" -> cache()
                "com.scoopai.core.agent.tools.ToolCallBudget" -> null
                else -> error("unsupported constructor parameter ${type.name} on ${instanceClass.name}")
            }
        }.toTypedArray()
        return constructor.newInstance(*args)
    }

    private fun newCache(classLoader: ClassLoader): Any =
        Class.forName("com.scoopai.tools.cache.ScoopCacheManager", true, classLoader)
            .getDeclaredConstructor().newInstance()

    private fun toolNames(tools: Any): Set<String> {
        @Suppress("UNCHECKED_CAST")
        val list = tools as Collection<Any>
        return list.map { it.javaClass.getMethod("getName").invoke(it) as String }.toSet()
    }

    @ParameterizedTest
    @MethodSource("toolSets")
    fun `release ToolSet asTools matches the declared Tool methods`(case: ToolSetCase) {
        val classLoader = loader()
        val instanceClass = Class.forName(case.className, true, classLoader)
        val cache = lazy { newCache(classLoader) }
        val toolSet = instantiate(instanceClass) { cache.value }

        assertEquals(case.toolNames, toolNames(instanceClass.getMethod("asTools").invoke(toolSet)), case.className)
    }

    @Test
    fun `release ToolSet classes keep api interfaces used by kotlin reflect metadata`() {
        val classLoader = loader()
        val kept = mutableSetOf<String>()
        TOOL_SETS.forEach { case ->
            val api = Class.forName(case.apiInterface, true, classLoader)
            assertTrue(api.isInterface, "${case.apiInterface} must stay an interface")
            val implementation = Class.forName(case.className, false, classLoader)
            assertTrue(
                implementation.interfaces.any { it.name == case.apiInterface },
                "${case.className} lost ${case.apiInterface} from its bytecode interfaces",
            )
            kept.add(case.apiInterface)
        }
        assertEquals(TOOL_SETS.map { it.apiInterface }.toSet(), kept)
    }

    /** Mirrors DefaultToolRegistryFactory.create using explicit arguments, so no default-marker call is needed. */
    private fun registryToolNames(classLoader: ClassLoader): Set<String> {
        val factoryClass = Class.forName("com.scoopai.tools.DefaultToolRegistryFactory", true, classLoader)
        val cache = newCache(classLoader)
        val gitHubApi = Class.forName(TOOL_SETS[0].className, true, classLoader).getDeclaredConstructor().newInstance()
        val webFetcher = Class.forName(TOOL_SETS[1].className, true, classLoader).getDeclaredConstructor().newInstance()
        val manifestIo = Class.forName(TOOL_SETS[4].className, true, classLoader).getDeclaredConstructor().newInstance()

        val create = factoryClass.declaredMethods.single { it.name == "create" && it.parameterCount == 11 }
        val proxy = Class.forName("com.scoopai.tools.http.ProxyConfig\$System", true, classLoader)
            .getField("INSTANCE").get(null)
        // Handler parameters are nullable in create; null is the default used by
        // DefaultScoopAiFactory when no host callbacks are wired. skipDownloadConfirm
        // prevents any of them from being called during construction.
        val registry = create.invoke(
            factoryClass.getDeclaredField("INSTANCE").get(null),
            proxy,
            cache,
            null,
            gitHubApi,
            webFetcher,
            manifestIo,
            emptyList<Any>(),
            null,
            null,
            null,
            true,
        )
        return toolNames(registry.javaClass.getMethod("getTools").invoke(registry))
    }

    @Test
    fun `release registry creates the same tools as the development classpath`() {
        val releaseNames = registryToolNames(loader())
        val devNames = registryToolNames(javaClass.classLoader)

        // From the five ToolSet sources: GitHub 6 + web 3 + hash 1 + archive 4 +
        // manifest 3, plus ask_user registered directly by DefaultToolRegistryFactory.
        assertEquals(18, releaseNames.size, "unexpected release tool count: $releaseNames")
        assertEquals(devNames, releaseNames, "release registry must match the development registry")
    }
}
