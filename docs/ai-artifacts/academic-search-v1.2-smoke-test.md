# Academic Search v1.2 Smoke Test

## Goal

Verify the main chat academic-search path after adding arXiv + OpenAlex abstract-level multi-source search.

## Reference Repository Borrowing

- `Imbad0202/academic-research-skills`: research workflow, clarification discipline, and grounded trust boundary.
- `ustc-ai4science/academic-search`: multi-source search, filtering, de-duplication, ranking, and aggregation validation.
- `chtc66/academic-skills`: skill workflow, digest-style paper output, Chinese reading guidance, and reading-priority summary.

## Local Configuration

- OpenAlex key was configured locally in `src/main/resources/application.yml`.
- The real key is not recorded in this document and must not be committed.
- `DASHSCOPE_API_KEY` and `OPENALEX_API_KEY` were not present as environment variables during this run.

## Test Prompt

```text
帮我找最近 5 年关于智能养殖行为识别、动物行为识别、计算机视觉监测的论文，给出 5 篇并说明优先读哪几篇。
```

## Verification

- Compile: `mvn -DskipTests test-compile`
- Compile result: `BUILD SUCCESS`
- Full tests: not run because `AGENTS.md` says not to run `mvn test`.
- App start: `mvn spring-boot:run`
- App start result: passed. `Started Main` appeared in `academic-search-smoke-server.log`, and `http://localhost:9900` returned HTTP 200.
- API smoke result: blocked after academic-search tool execution. `/api/chat` timed out client-side after 240 seconds.
- Stream smoke result: blocked after academic-search tool execution. `/api/chat_stream` ended prematurely.
- OpenAlex provider observation: called with results. Server logs show the Agent read the `academic-search` skill, called `searchAcademicPapers`, and received multiple `OpenAlex` results including DOI, venue, year, citation count, concepts, and source IDs.
- Browser page load result: passed. Playwright CLI with local Chrome captured `output/playwright/academic-search-v1.2-page.png`.
- Browser submit result: blocked. Playwright test-package module resolution failed in the temporary npx environment, and the backend submit path was already blocked by the same model-channel issue seen in API smoke.

## Root Cause Notes

The academic-search skill and tool path executed successfully. The observed failure happened after tool results were returned, when the Agent attempted to continue model generation.

The server log repeatedly reported:

```text
javax.net.ssl.SSLException: (bad_record_mac) Tag mismatch
javax.crypto.AEADBadTagException: Tag mismatch
```

This error came from the model HTTP/WebClient path after `searchAcademicPapers` returned OpenAlex/arXiv metadata. It is not evidence of an OpenAlex provider failure.

## Acceptance Notes

- Main chat remained the entry point.
- The academic skill stayed abstract-level.
- The logged tool results included OpenAlex metadata.
- OpenAlex visibility in the final answer was not required as long as the provider was called.
- Final answer rendering could not be fully verified because the model connection failed after tool execution.
- The answer did not claim PDF full-text reading because no final answer was successfully generated.

## Artifacts

- Server log: `academic-search-smoke-server.log`
- API response file: `academic-search-smoke-api-response.json`, not created because `/api/chat` timed out.
- Browser page screenshot: `output/playwright/academic-search-v1.2-page.png`
- Temporary browser spec: `output/playwright/academic-search-v1.2-smoke.spec.js`
