# Academic Search v1.2 Stabilization Design

## Goal

Stabilize the implemented v1.2 academic paper search assistant so it can be verified, documented, and committed as a clean delivery baseline.

This stabilization round does not add new research sources or full-text reading. It verifies that the existing Spring AI Alibaba Skills path can support abstract-level multi-source paper search through the main chat UI.

## Confirmed Scope

In scope:

- Start `KnowOpsAgent` with `mvn spring-boot:run`.
- Temporarily configure a real OpenAlex key in local `src/main/resources/application.yml` for smoke testing.
- Verify the main chat path through `/api/chat` or `/api/chat_stream`.
- Verify the browser UI at `http://localhost:9900`.
- Confirm `OpenAlexAcademicSearchProvider` is called when a real key is configured.
- Record the smoke test under `docs/ai-artifacts/academic-search-v1.2-smoke-test.md`.
- Run `mvn -DskipTests test-compile`.
- Do not run `mvn test` because `AGENTS.md` prohibits it.
- Check staged changes for accidental secret leakage before commit.
- Split final commits into one feature commit and one documentation/verification commit.

Out of scope:

- Semantic Scholar, Crossref, PubMed, or other new sources.
- PDF download, open-access detection, or full-text reading.
- Importing search results into session RAG.
- Dynamic user-intent sorting.
- Field-level fusion of duplicate papers.
- Mounting the academic skill on the AI Ops agent.

## Reference Repository Borrowing

The three referenced GitHub repositories are used as design inspiration only. No code is copied or migrated.

- `Imbad0202/academic-research-skills`: borrow the research-assistant workflow mindset: ask at most one useful clarification when the topic is too broad, keep claims grounded in returned metadata, and make the trust boundary explicit. In this project that becomes the `academic-search` skill rule to search before answering, avoid invented papers, and never claim PDF full-text reading.
- `ustc-ai4science/academic-search`: borrow the multi-source academic search direction: structured metadata retrieval, filtering, de-duplication, ranking, and provider aggregation. In this project that becomes arXiv plus optional OpenAlex, simple DOI/arXiv ID/title de-duplication, and a fixed relevance-recency-source ranking.
- `chtc66/academic-skills`: borrow the skill-oriented reading workflow and digest-style answer shape. In this project that becomes a Spring AI Alibaba skill with Chinese-friendly paper summaries, reading guidance, source/date/authors/categories/concepts, and a top-paper reading recommendation.

## Stabilization Workflow

The stabilization workflow is:

1. Audit the worktree and classify current changes.
2. Identify files that belong to academic-search v1.2.
3. Keep unrelated changes unstaged unless the smoke test proves they are required.
4. Temporarily configure the real OpenAlex key in local `application.yml`.
5. Run compile verification.
6. Start the app with `mvn spring-boot:run`.
7. Exercise the main chat API.
8. Exercise the browser UI.
9. Confirm the OpenAlex provider call.
10. Write the smoke test record.
11. Run secret checks.
12. Stage and commit in two topic commits.

## Test Prompt

Use this smoke test prompt:

```text
帮我找最近 5 年关于智能养殖行为识别、动物行为识别、计算机视觉监测的论文，给出 5 篇并说明优先读哪几篇。
```

Expected behavior:

- The main chat answers in Chinese.
- The answer is a paper search response, not an AI Ops response.
- The answer stays abstract-level.
- The answer lists papers with source, date or year, authors when available, categories or concepts when available, links, relevance, and reading guidance.
- The answer does not claim to have read PDF full text.

## OpenAlex Acceptance Boundary

With a real key configured locally, smoke testing should confirm `OpenAlexAcademicSearchProvider` is called. The final LLM answer does not have to visibly include an `OpenAlex` paper because de-duplication, ranking, and answer summarization may hide OpenAlex results.

Passing OpenAlex verification means:

- The provider is invoked.
- The provider does not break the main chat flow.
- If OpenAlex returns empty or fails, the reason is recorded.
- arXiv fallback still works.

## Secret Handling

The real OpenAlex key may be placed in local `src/main/resources/application.yml` for smoke testing, but it must not be committed.

Before any commit, run:

```powershell
git diff -- src/main/resources/application.yml
rg -n "OPENALEX_API_KEY|openalex.*api-key|api-key:|sk-|dashscope|DASHSCOPE_API_KEY" .
git diff --cached
```

The staged diff must not contain a real OpenAlex key, DashScope key, or any other secret.

## Commit Strategy

Use two commits:

```text
feat: add multi-source academic search
docs: record academic search v1.2 smoke test
```

The feature commit should include academic-search code, tests, skill wording, and safe example configuration. The documentation commit should include the smoke test record and planning artifacts.

## File Classification

Academic-search v1.2 candidate files:

- `src/main/java/org/yun/dto/AcademicSearchResultDto.java`
- `src/main/java/org/yun/service/AcademicSearchService.java`
- `src/main/java/org/yun/service/academic/AcademicSearchProvider.java`
- `src/main/java/org/yun/service/academic/ArxivAcademicSearchProvider.java`
- `src/main/java/org/yun/service/academic/OpenAlexAcademicSearchProvider.java`
- `src/main/java/org/yun/agent/tool/AcademicSearchTools.java`, only if changed for this feature
- `src/main/resources/application.example.yml`
- `src/main/resources/skills/academic-search/SKILL.md`
- `src/test/java/org/yun/service/AcademicSearchServiceTest.java`
- `src/test/java/org/yun/service/AcademicSearchSkillWiringTest.java`
- `src/test/java/org/yun/service/academic/*`
- `docs/ai-artifacts/superpowers/specs/*academic-search*`
- `docs/ai-artifacts/superpowers/plans/*academic-search*`
- `docs/ai-artifacts/academic-search-v1.2-smoke-test.md`

Handle separately unless proven required for academic-search smoke testing:

- `src/main/resources/application.yml`
- `README.md`
- `src/main/resources/static/*`
- `ResearchFeed*` deletions
- `DashScopeRerankService.java`
- `src/main/resources/prompts/rag-rerank-instruct.txt`
- `DocumentProcessService*`
- Any unrelated RAG, UI, or research feed changes

## Acceptance Criteria

- `mvn -DskipTests test-compile` returns `BUILD SUCCESS`.
- The app starts with `mvn spring-boot:run`.
- The main chat API completes the academic-search flow.
- The browser UI can submit the test prompt and display the result.
- `OpenAlexAcademicSearchProvider` is observed during the smoke test.
- The answer remains metadata/abstract-level.
- The smoke test record is written.
- Staged changes contain no real keys.
- Academic-search changes are separated from unrelated worktree changes.
