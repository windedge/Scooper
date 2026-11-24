# Create Manifest flow improvements

## Background

The scooper and scoop-ai Create flow (conversation to manifest, Test Install, Save to Bucket) works, but reliability, interaction, and user experience still leave room for improvement. This design covers nine P0/P1/P2 items across both sides: scooper (Compose Desktop GUI) and scoop-ai (KMP agent library).

## Overview

| # | Item | Priority | Side | Effort | Depends on |
|---|------|----------|------|--------|------------|
| 1 | Fix crash on empty reasoning response | P0 | scoop-ai | M | none |
| 2 | Test Connection in Settings.AI | P0 | scooper | M | #8 first (shared mapping table) |
| 3 | Resume from checkpoint (in memory) | P0 | both | M | scoop-ai API, same version as #1 (0.1.1) |
| 4 | Refine conversation | P1 | both | M-L | #4a API; UI after #6/#7 |
| 5 | AskUser dialog | P1 | both | M | #5a API |
| 6 | In-place manifest editing | P1 | scooper | S | none |
| 7 | Progress transparency | P2 | both | S-M | #7a API |
| 8 | Error translation | P2 | scooper | S | none |
| 9 | Commit hint after Save | P2 | scooper | S | none |

## 1. Fix crash on empty reasoning response (P0, scoop-ai)

### Current behavior and problem

`subgraphWithTask` forces `tool_choice=required`. After our `downgradeToolChoice` interceptor downgrades it to `auto`, a DeepSeek reasoner may emit only thinking content in a key Koog does not recognize. The response then has neither content nor tool calls, and Koog parses it as `parts=[]`. The built-in retry condition is not satisfied (it requires Text parts and the model has no ToolChoice capability), so Koog throws `IllegalStateException "Subgraph with task must always call tools"`.

### Solution

- Root fix: add a response rewriter `reasoningFallbackToContent` in `core/.../llm/ResponseInterceptors.kt`, modeled on `normalizeMissingCreated`. When content is blank and there are no tool calls, map `reasoning_content` / `reasoning` / `reasoningContent` to content. It must map to content rather than keep the reasoning key: with `parts=[Reasoning]` neither edge matches and the throw still happens (Koog `AIAgentEdges.kt:53-60` requires `MessagePart.Text`).
- B1: `openAICompatibleCapabilities` removes `LLMCapability.ToolChoice` for DeepSeek model names, activating Koog's built-in "DO NOT CHAT CALL TOOLS" retry (`AIAgentSubgraphExt.kt:747`, up to `ASSISTANT_RESPONSE_REPEAT_MAX=3` retries).
- B2: keep `downgradeToolChoice` (Koog serialization of toolChoice is not gated by capabilities).
- Rewriter chain: `normalizeMissingCreated(reasoningFallbackToContent(raw), 0L)`.
- `ScoopManifestGenerator` already has `modelWithoutToolChoice` as a second safeguard; `reviewAgent` still uses the original model, which is the incremental value of B1.

### Test points

Follow TDD. In `ResponseInterceptorsTest`, write the failing case first (missing content, reasoning key only, expect content filled in). `LlmProviderFactoryTest` asserts that DeepSeek model capabilities do not contain ToolChoice.

## 2. Test Connection in Settings.AI (P0, scooper)

### Solution

Add `AiConnectionTester` using the JDK HttpClient directly in scooper, not the Koog executor. Koog wraps HTTP errors in `LLMClientException` and loses status codes; a direct call classifies them precisely in under 100 lines. Send a minimal request (for example "ping", `maxTokens=1`) and map the result to readable text.

### Error mapping table

Shared with #8 through `AiErrorTranslator`:

- 401: check apiKey
- 404: baseUrl probably already contains /v1
- model 404: wrong model id
- timeout: network unreachable
- 429: rate limited
- 5xx: server error

### UI

Add a "Test Connection" button and a result row to Settings.AI. Success shows the model name and latency; failure shows the classified reason and a suggestion. Run asynchronously so the UI never blocks.

### Files

- `service/AiConnectionTester.kt` (new)
- `service/AiErrorTranslator.kt` (new)
- `viewmodels/SettingsViewModel.kt`
- `ui/Settings.kt`

## 3. Resume from checkpoint (P0, both)

### Confirmed constraints

Memory is sufficient (the GUI lives in one process; nothing is written to disk). Keep the CLI file checkpoint unchanged.

### scoop-ai side

- Capture point: the existing `onPhaseOutput` callback (no structural change and a stable checkpoint nodePath).
- `ScoopManifestGenerator` gains an optional `phaseOutputListener` parameter.
- `CheckpointResume` gains `ResumeData.fromPhaseOutputs(url, researchJson, analyzeJson, runId)`.

### scooper side

- `ScoopAiBridge` holds `InMemoryCheckpoint(url, runId, researchJson, analyzeJson)`.
- Cancellation does not discard the checkpoint; only changing the URL resets it.
- `CreateState` gains `resumableStages` and `lastRunFailedOrCancelled`.
- UI: show "Retry from research/analyze" when a run fails.

### Version compatibility

The in-memory checkpoint is used within one process and one version, so no schema version is needed.

## 4. Refine conversation (P1, both)

### Solution

Add a separate `ScoopManifestGenerator.refine(manifest, instruction, context: RefineSessionContext?, maxAutoRetries=2)` instead of reusing the strategy graph's refine subgraph, so checkpoint nodePath and the existing verify loop stay untouched.

- Deterministic guard: restore previous values if the LLM unexpectedly changes key fields such as version or url.
- `PhasePrompts` gains `buildUserRefinePrompt`.
- `Types.kt` gains `RefineSessionContext`.
- scooper Composer routing: empty URL plus non-empty note plus an existing manifest triggers refine instead of a new task.
- After success, clear testResult and replace the old manifest card with the new one.

## 5. AskUser dialog (P1, both)

### scoop-ai side

- `SafeAskUser` gains `@Volatile responseProvider: (suspend (String) -> String)?`, which takes precedence over nonInteractive and falls back to `DEFAULT_RESPONSE` for non-cancellation exceptions.
- `ScoopAiConfig` gains an `askUser` field defaulting to null, preserving 0.1.0 binary compatibility.
- `DefaultScoopAiFactory` wires it up.

### scooper side

- `CompletableDeferred` plus `CreateState.pendingQuestion` drives a question card with single-choice options.
- After 180s, answer `DEFAULT` automatically.
- Cross-talk risk is covered by scooper's single-task model (running guard); document this in KDoc.

## 6. In-place manifest editing (P1, scooper)

Add an edit mode to `ManifestPreviewCard`: toggle read-only Text and a monospace `BasicTextField`, validate JSON on save, and update `CreateState.manifestJson` only when valid. Test Install and Save to Bucket follow the updated manifest. This is the smallest item and has no dependencies.

## 7. Progress transparency (P2, both)

- scoop-ai: add a `ToolActivity(Started/Finished)` sealed interface and an `onToolActivity` callback in core, reusing `handleEvents`.
- scooper: use a CONFLATED channel with 250ms `collectLatest` throttling, render one activityLine in the conversation (small dim text, for example "Downloading xx.msi..." or "Computing sha256..."), and scroll automatically.

## 8. Error translation (P2, scooper)

`AiErrorTranslator`: an `ErrorCategory` enum (`NETWORK`, `AUTH`, `MODEL_NOT_FOUND`, `BAD_PATH`, `RATE_LIMIT`, `SERVER`, `BAD_GATEWAY`, `EMPTY_RESPONSE`, `PARSE_ERROR`, `UNKNOWN`) plus table-driven copy. It extends the existing `sanitizeError` in `CreateViewModel` and is shared with #2. A table is easy to unit test.

## 9. Commit hint after Save (P2, scooper), implemented

`GitHistoryService.isGitBucket` decides. After saving into a git bucket, `SaveResultPanel` shows a conditional git commit hint (command plus Copy) on the result card. Discover visibility does not depend on committing (Save already upserts into the app index). No automatic commit.

## Versions and implementation strategy

- Publish scoop-ai 0.1.1 to mavenLocal and bump the version in scooper's `build.gradle.kts` to avoid same-version cache hits.
- All scoop-ai changes add optional parameters, preserving 0.1.0 binary compatibility.

## Batches

1. Batch 1 (scoop-ai 0.1.1): TDD implementation of #1; include #3a (`phaseOutputListener` plus `fromPhaseOutputs` plus mock assertions) and #7a (`ToolActivity` plus `onToolActivity`); all `:core:test` and `:tools:test` green, then end-to-end reasoner gateway verification (generate, install test, compare with the official manifest), `publishToMavenLocal` 0.1.1, and bump the scooper version.
2. Batch 2 (scooper): #8 `AiErrorTranslator` (table-driven unit tests), #2 `AiConnectionTester` plus Settings UI, #3b bridge checkpoint plus Retry UI (manually reproduce failure offline then Retry from generate), #6 edit mode, #9 commit hint.
3. Batch 3 (scoop-ai 0.1.2 or folded into 0.1.1): #4a refine method plus guard plus mock integration test; #5a `SafeAskUser` responseProvider plus `ScoopAiConfig.askUser`; publish.
4. Batch 4 (scooper): #7b activity line (throttling plus copy mapping), #4b Composer routing plus refine (manually verify "remove xx bin" and "change to portable zip" instructions), #5b question card plus suspension bridge (manually verify trigger, timeout, cancellation).

Run the full verification flow at the end of each batch (generate, Test Install, Save, Discover indexing). No automatic git commit.

## Main trade-offs recorded

- #1 rewriter vs upgrading Koog or switching provider: the rewriter is minimal and its conditions are strict, so it has no side effects. `InterceptingHttpClient.responseRewriter` was not changed to a List; the public signature stays intact and the factory composes a single function.
- #2 direct HTTP vs reusing the Koog executor: direct calls classify status codes precisely; a little duplicated code is acceptable (baseUrl normalization is already shared).
- #3 `onPhaseOutput` callback vs return value vs Flow: a return value loses completed phases when an exception occurs mid-run; Flow needs a new API surface and backpressure handling; the callback already exists and needs no change.
- #4 separate refine agent vs changing the strategy graph's refine subgraph: the latter affects checkpoint nodePath and the existing verify loop; guard plus normalize plus validate protect against unexpected LLM edits.
- #5 global singleton `SafeAskUser` injection vs tool instantiation: cross-talk risk of a singleton is covered by scooper's single-task model.
