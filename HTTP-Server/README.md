# HTTP-Server — Developer Quickstart

Java Spring Boot 3.5 / Java 25 / Spring AI 1.1.x. This README is for someone modifying or debugging the server. For installation, environment variables, CLI/extension setup, and the tool catalog, see the monorepo [README.md](../README.md).

## Commands

Run from `HTTP-Server/`:

```bash
mvn test                    # full suite; ~8s
mvn test -Dtest=XxxTest     # single test class
mvn package                 # fat-jar → target/ynab-ai-server-1.0.0-SNAPSHOT.jar
```

For a full rebuild-and-restart of the running Windows Service, run from the monorepo root:

```bat
rebuild_and_restart.bat
```

> **Gotcha.** The running Windows Service holds an open file handle on `target/ynab-ai-server-*.jar`. `mvn test` does not touch the jar and is safe while the service is running; `mvn package` (and thus `mvn install`, `mvn clean`) will fail with "file in use" unless the service is stopped first. `rebuild_and_restart.bat` handles this; if it fails mid-rebuild, run it as Administrator to force-kill a stale `java.exe`.

## Spring profiles

| Profile | Source | When it's used |
| --- | --- | --- |
| *(none)* | `application.properties` | Default configuration — YNAB token, export dir, Gemini model, MCP server name/version. Always active. |
| `http` | `application-http.properties` | Runs as a web server on port 8765 with MCP-over-SSE at `/mcp/sse` and REST at `/api/chat` (POST, agentic chat) + `/api/models` (GET, Gemini model allow-list for the extension's dropdown). **This is what WinSW starts.** |
| `stdio` | `application-stdio.properties` | Runs as an MCP stdio subprocess (web server disabled, console logging silenced). Useful if a CLI wants to launch the server directly instead of connecting to the always-on Windows Service. |

Activate a profile with `-Dspring.profiles.active=http` (or `stdio`). The Spring Boot smoke test ([YnabAiServerApplicationTests](src/test/java/com/johnanthony/ynab/YnabAiServerApplicationTests.java)) runs with **no profile active** (bean wiring only, no web port bound via `WebEnvironment.RANDOM_PORT`).

## Package layout

```text
src/main/java/com/johnanthony/ynab/
  YnabAiServerApplication.java   Spring Boot entry point
  config/                        @Configuration beans (RestClient, CORS, MCP tool provider)
  controller/                    @RestController + @RestControllerAdvice (chat endpoint + error mapping)
  model/                         REST DTOs (ChatRequest, ChatResponse)
  service/                       ChatService, AiExceptionTranslator, typed exceptions, prompt params
  tools/                         @Tool-annotated classes — the actual 11 tools
                                 All implement YnabToolBean (marker for Spring collection injection)
  client/                        YnabClient (RestClient-backed) + YnabModels (typed records) + YnabError

src/main/resources/
  application.properties         base config
  application-http.properties    HTTP profile overrides
  application-stdio.properties   stdio profile overrides
  logback-stdio.xml              silent logging for stdio profile

src/test/java/com/johnanthony/ynab/
  ... mirrors main tree; ~185 tests (run `mvn test` for current total), ~8s runtime
```

## Adding a new tool

1. Add an `@Tool(description = "...")`-annotated method to an appropriate existing `*Tools` class (or create a new one if it's a distinct concern).
2. If creating a new class: `@Component`, implement `YnabToolBean`, inject `ToolUtils` in the constructor. No further wiring needed — Spring collection injection picks it up via the marker interface; `McpConfig` and `ChatService` discover it automatically.
3. Update the expected count + name list in [YnabAiServerApplicationTests](src/test/java/com/johnanthony/ynab/YnabAiServerApplicationTests.java). These assertions are intentionally tight — they catch a tool that was renamed or failed to register without being mentioned in the README.
4. Update the **11 Financial Tools** table in the monorepo [README.md](../README.md) (name + description match what Spring AI registers).
5. Add unit tests mocking `YnabClient`. Follow the patterns in e.g. [ForensicsToolsTest](src/test/java/com/johnanthony/ynab/tools/ForensicsToolsTest.java).

## Logs

When running under WinSW:

```text
HTTP-Server/logs/ynab-ai-server.out.log    stdout (application logs)
HTTP-Server/logs/ynab-ai-server.err.log    stderr (errors, stack traces)
```

When running via `mvn spring-boot:run` or `java -jar`, logs go to the terminal.

## Known testing gaps

The automated suite does not exercise the real Gemini API, Spring AI's tool-call loop, or wire-format compatibility. Manual exploratory testing via the Chrome extension is the current detection path. Full rationale and remediation plan: [docs/testing-gaps.md](../docs/testing-gaps.md).

## Further pointers

- **Tool-method descriptions** — `@Tool(description = "...")` strings are what Gemini and other LLMs see when choosing which tool to call. Keep them specific and unambiguous.
- **Error handling** — two layers. (a) Tool input validation: throw [BadInputException](src/main/java/com/johnanthony/ynab/tools/BadInputException.java) from anywhere in the tools layer; `ToolUtils.errorFrom` classifies it as `"BadInput"` with field + candidates preserved. (b) Chat-layer failures: throw a typed exception from [service/exception/](src/main/java/com/johnanthony/ynab/service/exception/) to get a distinct HTTP status + RFC 7807 `ProblemDetail` in the chat response. String-matching on Spring AI's opaque exception messages lives in `AiExceptionTranslator` only.
- **Caching** — [YnabClient](src/main/java/com/johnanthony/ynab/client/YnabClient.java) has a non-obvious superset-cache-reuse invariant; read its class-level JavaDoc before touching the cache logic.
- **Records** — all YNAB API shapes live in [YnabModels](src/main/java/com/johnanthony/ynab/client/YnabModels.java). Adding usage of a new API field requires declaring it in a record there first.
- **Model selection** — [ModelRegistry](src/main/java/com/johnanthony/ynab/service/ModelRegistry.java) owns the allow-list + default. The default comes from `spring.ai.google.genai.chat.options.model`; the allow-list comes from `ynab.allowed-models` (comma-separated). Per-request overrides on `POST /api/chat` are validated there; unknown → `BadInputException` → 400 `ProblemDetail`. Only attach per-call options when overriding the default so normal traffic is unchanged. Adding a model is: property edit + rebuild + restart; the extension picks up the new list on its next `GET /api/models`.
