# Testing gaps — knowingly uncovered behaviour

**Scope:** `HTTP-Server/` Java server.
**Status:** 170+ automated tests across unit and Spring Boot smoke tiers (exact count drifts as tests are added; run `mvn test` for the current total). This doc captures what is **deliberately not covered** and what would change that.

The gap worth knowing about is the **real Gemini interaction + Spring AI tool-call loop**. Everything else is either directly covered or has a cheap-to-add cover if it becomes load-bearing. This doc exists so that the next time chat appears to "just stop working" after a dependency bump, the starting point is obvious.

---

## What IS covered

| Concern | How | Where |
| --- | --- | --- |
| Tool method correctness (Java-level) | Unit tests mocking `YnabClient`; every invariant from the original Python suite ported | `src/test/java/com/johnanthony/ynab/tools/*Test.java` |
| AI-layer exception classification (429, API-key, generic) | Direct unit tests of the static translator | [AiExceptionTranslatorTest.java](../HTTP-Server/src/test/java/com/johnanthony/ynab/service/AiExceptionTranslatorTest.java) |
| `ProblemDetail` mapping per exception type | Direct unit tests of the advice | [ChatExceptionHandlerTest.java](../HTTP-Server/src/test/java/com/johnanthony/ynab/controller/ChatExceptionHandlerTest.java) |
| `BadInputException` → `"BadInput"` classification (tool-layer input validation) | Direct unit tests of `ToolUtils.errorFrom` + `parseDate` throw type | [ToolUtilsErrorsTest.java](../HTTP-Server/src/test/java/com/johnanthony/ynab/tools/ToolUtilsErrorsTest.java) |
| Prompt parameter derivation from `ChatRequest.context` | `ChatPromptParams.from(...)` covered end-to-end | [ChatPromptParamsTest.java](../HTTP-Server/src/test/java/com/johnanthony/ynab/service/ChatPromptParamsTest.java) |
| Spring bean wiring, all 5 tool beans discovered via `YnabToolBean` marker | `@SpringBootTest` boot + bean injection | [YnabAiServerApplicationTests.java](../HTTP-Server/src/test/java/com/johnanthony/ynab/YnabAiServerApplicationTests.java) |
| Exactly 11 `@Tool` callbacks registered AND names match the documented surface | Size + name-list assertions on `ToolCallbackProvider.getToolCallbacks()` | Same file, `toolCallbackProviderRegistersExpectedCount` + `toolCallbackProviderExposesDocumentedNames` |
| Cleared/approved filter semantics + `cleared_status` output field | Dedicated filter tests + output-shape assertions | [ForensicsToolsTest](../HTTP-Server/src/test/java/com/johnanthony/ynab/tools/ForensicsToolsTest.java), [ExportToolsTest](../HTTP-Server/src/test/java/com/johnanthony/ynab/tools/ExportToolsTest.java), [ToolUtilsTransactionFormatTest](../HTTP-Server/src/test/java/com/johnanthony/ynab/tools/ToolUtilsTransactionFormatTest.java) |
| YnabClient HTTP + cache + retry semantics | `MockRestServiceServer`-backed tests feeding real Jackson through the client | [YnabClientTest.java](../HTTP-Server/src/test/java/com/johnanthony/ynab/client/YnabClientTest.java) |

---

## What is NOT covered — and the risk profile

### 1. Spring AI → Gemini wire contract

The ChatService path — `chatClient.prompt().system(...).user(...).call().content()` — is never exercised against any endpoint resembling Google GenAI. `YnabAiServerApplicationTests` supplies `spring.ai.google.genai.api-key=test-key` but no request ever leaves the JVM.

**What could silently break:**

- Spring AI version bump changes the function-call JSON format → Gemini rejects it.
- Gemini deprecates the current function-call schema.
- A `@Tool` annotation's `description` grows past a Gemini-imposed length limit.
- A `@ToolParam` type (e.g. `List<String> fields` on [ExportTools.exportTransactions](../HTTP-Server/src/main/java/com/johnanthony/ynab/tools/ExportTools.java#L128)) fails to serialize to a schema Gemini accepts.
- Our `LinkedHashMap` tool-return shape fails Spring AI's JSON round-trip.

**Symptom:** Chrome extension shows a generic error; Claude Code / MCP clients (which bypass ChatService entirely) are unaffected. The REST path degrades silently to "unknown server error".

### 2. Spring AI tool-call loop orchestration

When Gemini decides to call a tool, Spring AI:
1. Parses the `function_call` from Gemini's response.
2. Reflectively matches it to one of our `@Tool` methods.
3. Marshals JSON args into Java parameter types.
4. Invokes the method.
5. Sends the result back as a `function_response`.
6. Optionally loops for multi-tool sequences.

Our unit tests on `ForensicsToolsTest`, `BudgetToolsTest`, etc. invoke the Java methods **directly** — steps 1–5 are skipped entirely.

**What could silently break:**

- Adding a new tool with a parameter type Spring AI can't serialize.
- Renaming a tool method and forgetting the `@Tool(name=...)` override.
- A tool that throws an unexpected exception stops the loop instead of being reported to Gemini.
- Multi-turn sequences (Gemini calls `listBudgets`, then `listAccounts(budget_id=...)`) break silently.

**Symptom:** "Chat works, but the AI never calls tools" — or worse, calls one tool, gets a malformed result back, and gives up with a generic "I couldn't find that information."

### 3. Real-world classification accuracy of `AiExceptionTranslator`

[AiExceptionTranslator](../HTTP-Server/src/main/java/com/johnanthony/ynab/service/AiExceptionTranslator.java) pattern-matches on substrings like `"429"`, `"quota"`, `"rate limit"`, `"api key"`. These patterns were picked based on reasoned guesses about what Spring AI's Google GenAI module surfaces in `Throwable.getMessage()`. They have **never been validated against a real failure from the live API**.

Possible failure modes:
- The real 429 surfaces as `RESOURCE_EXHAUSTED` with no numeric status in the message → classified as generic `AiServiceException` (502) instead of `AiQuotaExceededException` (429). User sees a less useful error.
- The real invalid-key response uses `PERMISSION_DENIED` or similar → falls through to generic.

The misclassification is **recoverable** (user still sees an error, just a less specific one), but the typed exception types exist precisely to provide specificity. Their value is bounded by the accuracy of these patterns.

---

## Risk assessment

For the current user (John, personal project, Chrome extension is the primary consumer):

- **Frequency of the Chrome extension actually getting used:** high.
- **Time between a breaking Spring AI / Gemini change and John noticing via the extension:** typically < 24h.
- **Cost of John manually investigating when chat breaks:** moderate. Logs exist (`HTTP-Server/logs/ynab-ai-server.err.log`) and show the underlying Spring AI exception.

**Conclusion:** manual detection via everyday use is an acceptable substitute for automated coverage *for a personal project*. The gap would be unacceptable for a shared or revenue-bearing service.

---

## Options for closing the gap, sorted by cost/value

### A. WireMock the Google GenAI HTTP endpoint (recommended if the gap ever bites)

**Cost:** ~2–3 hours to set up the first test; each additional scenario ~15 minutes.
**Value:** closes the Spring AI wire-contract gap, the tool-call loop gap, and the classifier-accuracy gap *simultaneously*.

**Sketch:**
1. Add the `org.wiremock:wiremock-standalone` test dependency.
2. Capture real Gemini responses once (requires a live API call) and save them as JSON fixtures.
3. Stand up WireMock in a `@SpringBootTest`, configure the Spring AI base URL to point at it.
4. Write scenarios: happy text reply, happy single tool call, happy multi-turn tool sequence, 429, 401, malformed response.

**Trigger to do this:** the first time a Spring AI version bump causes chat to break for more than 30 minutes of manual debugging, or the first time a `@Tool` annotation change causes silent loop failure.

### B. Mock `ChatClient.Builder` with deep stubs in a `@SpringBootTest`

**Cost:** ~1 hour. Low maintenance long-term.
**Value:** marginal. Tests can assert that `ChatService` invoked the builder in the right shape, but the return path is still a mock — we never exercise Spring AI's internals. Does not catch a wire-format regression.

**Verdict:** **skip.** The ratio of test-infrastructure coupling to real coverage is bad.

### C. Live integration test against real Gemini

**Cost:** low to write, nontrivial operationally (needs an API key with real quota).
**Value:** highest possible signal, but slow, flaky by nature of external dependency, and exhausts billable quota on every run.

**Verdict:** **skip unless ported to a CI-managed API key with clear budget limits.**

### D. Accept the gap, lean on manual detection

**Cost:** zero.
**Value:** zero coverage, bounded by John's use of the extension.

**Verdict:** **current state.** Reassess if the extension usage pattern changes or if the server is shared with others.

---

## Pointers

- **When changing `@Tool` methods or annotations:** run the smoke test first — [YnabAiServerApplicationTests](../HTTP-Server/src/test/java/com/johnanthony/ynab/YnabAiServerApplicationTests.java) asserts exactly 11 callbacks are registered. A rename or signature incompatibility surfaces here.
- **When chat breaks in the Chrome extension:** check `HTTP-Server/logs/ynab-ai-server.err.log`. The underlying Spring AI exception's full message chain is the fastest path to diagnosis — [AiExceptionTranslator.deepestMessage](../HTTP-Server/src/main/java/com/johnanthony/ynab/service/AiExceptionTranslator.java) walks it.
- **When bumping Spring AI version:** test the Chrome extension end-to-end manually against a real budget. No test in this suite will catch a wire-format regression.
