package scooper.service

import com.scoopai.core.ManifestResult
import com.scoopai.core.artifacts.ResumeData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import scooper.repository.ConfigRepository
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * A fatal Throwable escaping the engine must still end the run through
 * onFinished, otherwise the host stays in "generating" state forever.
 */
class ScoopAiBridgeFatalErrorTest {

    private class FatalErrorBridge(
        configRepository: ConfigRepository,
        checkpointService: InMemoryAiCheckpointService,
    ) : ScoopAiBridge(
        configRepository = configRepository,
        checkpointService = checkpointService,
    ) {
        val failure = AssertionError("boom")

        override suspend fun runGenerate(
            settings: AiSettingsSnapshot,
            url: String,
            userPrompt: String?,
            resumeData: ResumeData?,
            callbacks: GeneratorCallbacks,
            ignoreAppNames: Set<String>,
        ): ManifestResult {
            throw failure
        }
    }

    private class FakeRepo : ConfigRepository() {
        override fun getConfig() = scooper.data.UIConfig(
            aiProvider = "openai-compatible",
            aiApiKey = "k",
            aiBaseUrl = "http://127.0.0.1:9",
        )
        override fun setConfig(config: scooper.data.UIConfig) = Unit
    }

    /** Poll [predicate] on a worker thread until it holds or the test budget expires. */
    private suspend fun awaitPredicate(predicate: () -> Boolean) {
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { while (!predicate()) kotlinx.coroutines.delay(10) }
        }
    }

    @Test
    fun `Error thrown by runGenerate is reported once as failure and stops the bridge`() = runBlocking {
        val bridge = FatalErrorBridge(FakeRepo(), InMemoryAiCheckpointService())
        val finished = AtomicReference<Result<ManifestResult>?>(null)
        val callbackCount = AtomicInteger()
        try {
            bridge.startGenerate(
                url = "https://github.com/owner/repo",
                userPrompt = null,
                onPhase = {},
                onFinished = { result ->
                    callbackCount.incrementAndGet()
                    finished.set(result)
                },
            )

            awaitPredicate { finished.get() != null }

            val result = finished.get()!!
            assertTrue(result.isFailure, "a fatal Error must end the run in failure")
            val reported = result.exceptionOrNull()!!
            assertTrue(reported is AssertionError, "the reported failure must be the Error")
            // Coroutines may copy a Throwable for stack trace recovery, keeping the original as cause.
            assertTrue(
                reported === bridge.failure || reported.cause === bridge.failure,
                "the original Error must be preserved",
            )
            assertEquals(1, callbackCount.get(), "onFinished must be called exactly once")
            awaitPredicate { !bridge.isRunning }
            assertFalse(bridge.isRunning, "the bridge job must finish after the Error")
        } finally {
            bridge.close()
        }
    }
}
