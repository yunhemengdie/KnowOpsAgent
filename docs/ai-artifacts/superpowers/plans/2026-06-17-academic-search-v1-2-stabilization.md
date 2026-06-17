# Academic Search v1.2 Stabilization Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Stabilize the already implemented arXiv + OpenAlex abstract-level academic search assistant with compile verification, API smoke testing, browser smoke testing, secret checks, documentation, and clean commits.

**Architecture:** Keep the Spring AI Alibaba Skills path unchanged: `ReactAgent -> SkillsAgentHook -> academic-search skill -> searchAcademicPapers -> AcademicSearchService -> arXiv/OpenAlex providers`. This plan only verifies and packages the v1.2 implementation; it does not add providers, PDF reading, RAG import, or AI Ops mounting.

**Tech Stack:** Java 21, Spring Boot 3.2, Spring AI Alibaba, Maven, PowerShell, browser UI at `http://localhost:9900`, arXiv, OpenAlex.

---

## Reference Repository Borrowing

- `Imbad0202/academic-research-skills`: borrow the workflow boundary of a research assistant: clarify only when necessary, ground claims in retrieved metadata, and avoid false claims about reading full papers. This is verified through the skill contract and smoke test answer review.
- `ustc-ai4science/academic-search`: borrow the multi-source search shape: provider aggregation, structured paper fields, filtering, de-duplication, and ranking. This is verified by checking arXiv plus OpenAlex provider behavior.
- `chtc66/academic-skills`: borrow the skill-based academic reading output pattern: digest-style paper entries, Chinese-friendly explanation, reading guidance, and top-paper recommendations. This is verified in the browser/API smoke output.

## Repository Instruction Note

`AGENTS.md` says not to run `mvn test`. Use this verification command:

```powershell
mvn -DskipTests test-compile
```

Expected:

```text
BUILD SUCCESS
```

Do not run `mvn test` unless repository instructions are changed or the user explicitly overrides `AGENTS.md`.

## File Structure

- Inspect only: `src/main/resources/application.yml`
  - May contain a local real OpenAlex key for smoke testing. Do not stage it if it contains a real key.
- Modify/Create: `docs/ai-artifacts/academic-search-v1.2-smoke-test.md`
  - Records compile, API, browser, OpenAlex, and secret-check results.
- Candidate feature commit files:
  - `src/main/java/org/yun/dto/AcademicSearchResultDto.java`
  - `src/main/java/org/yun/service/AcademicSearchService.java`
  - `src/main/java/org/yun/service/academic/AcademicSearchProvider.java`
  - `src/main/java/org/yun/service/academic/ArxivAcademicSearchProvider.java`
  - `src/main/java/org/yun/service/academic/OpenAlexAcademicSearchProvider.java`
  - `src/main/java/org/yun/agent/tool/AcademicSearchTools.java`, only if changed for v1.2
  - `src/main/resources/application.example.yml`
  - `src/main/resources/skills/academic-search/SKILL.md`
  - `src/test/java/org/yun/service/AcademicSearchServiceTest.java`
  - `src/test/java/org/yun/service/AcademicSearchSkillWiringTest.java`
  - `src/test/java/org/yun/service/academic/*`
- Candidate docs commit files:
  - `docs/ai-artifacts/academic-search-v1.2-smoke-test.md`
  - `docs/ai-artifacts/superpowers/specs/*academic-search*`
  - `docs/ai-artifacts/superpowers/plans/*academic-search*`

## Task 1: Worktree Audit

**Files:**
- Inspect: all changed files from `git status --short`

- [ ] **Step 1: List current changes**

Run:

```powershell
git status --short
```

Expected: output may include academic-search changes, moved AI artifacts, and unrelated changes. Do not revert unrelated files.

- [ ] **Step 2: Identify academic-search files**

Run:

```powershell
git diff --name-only | rg "AcademicSearch|academic-search|application.example.yml|skills/academic-search|service/academic"
```

Expected: output includes only files that are plausible for the v1.2 feature commit.

- [ ] **Step 3: Identify sensitive local config changes**

Run:

```powershell
git diff -- src/main/resources/application.yml
```

Expected: if a real OpenAlex key is present, mark `application.yml` as local-only and do not stage it.

## Task 2: Local OpenAlex Key Setup

**Files:**
- Inspect/Local-only: `src/main/resources/application.yml`

- [ ] **Step 1: Confirm OpenAlex config location**

Open `src/main/resources/application.yml` and confirm it can provide:

```yaml
academic-search:
  openalex:
    enabled: true
    api-key: configure the real local OpenAlex key for smoke testing, then keep this file unstaged
```

Expected: the key is available to the local app at runtime.

- [ ] **Step 2: Keep the key out of git**

Run:

```powershell
git diff -- src/main/resources/application.yml
```

Expected: if the diff contains a real key, this file must be excluded from all `git add` commands.

## Task 3: Compile Verification

**Files:**
- No edits required

- [ ] **Step 1: Compile tests without running tests**

Run:

```powershell
mvn -DskipTests test-compile
```

Expected:

```text
BUILD SUCCESS
```

- [ ] **Step 2: Record result for smoke document**

Record:

```text
Compile verification: mvn -DskipTests test-compile -> BUILD SUCCESS
Full mvn test: not run because AGENTS.md says not to run mvn test.
```

## Task 4: Start Application

**Files:**
- No edits required

- [ ] **Step 1: Start the app**

Run:

```powershell
mvn spring-boot:run
```

Expected:

```text
Started KnowOpsAgent application
```

The app should listen on:

```text
http://localhost:9900
```

- [ ] **Step 2: Watch startup for academic-search failures**

Expected:

```text
No startup failure caused by academic-search or OpenAlex configuration.
```

If startup fails because of unrelated required configuration such as `DASHSCOPE_API_KEY`, record the blocker in the smoke test document and stop before claiming smoke success.

## Task 5: API Smoke Test

**Files:**
- No edits required

- [ ] **Step 1: Send the academic search prompt**

Use the main chat API or stream API with this prompt:

```text
帮我找最近 5 年关于智能养殖行为识别、动物行为识别、计算机视觉监测的论文，给出 5 篇并说明优先读哪几篇。
```

Expected:

```text
The response is an academic paper search answer in Chinese.
The response remains abstract-level.
The response does not claim PDF full-text reading.
```

- [ ] **Step 2: Confirm the skill path**

Check logs or response behavior for the academic search tool path:

```text
academic-search skill -> searchAcademicPapers -> AcademicSearchService
```

Expected:

```text
The main chat path triggers academic search rather than AI Ops.
```

## Task 6: OpenAlex Provider Observation

**Files:**
- No edits required unless a temporary local log is needed. Do not commit temporary debug output.

- [ ] **Step 1: Confirm provider invocation**

Use logs, debugger, temporary local-only debug output, or observable request behavior to confirm:

```text
OpenAlexAcademicSearchProvider.search(...)
```

Expected:

```text
OpenAlexAcademicSearchProvider is called with the smoke-test query.
```

- [ ] **Step 2: Record the outcome**

Record one of:

```text
OpenAlex provider called and returned results.
OpenAlex provider called and returned empty results.
OpenAlex provider called and failed; arXiv fallback remained available, with the exact failure reason recorded in the smoke test document.
```

Do not require the final LLM answer to visibly include an `OpenAlex` source.

## Task 7: Browser Smoke Test

**Files:**
- No edits required unless a frontend bug is found

- [ ] **Step 1: Open the app**

Open:

```text
http://localhost:9900
```

Expected: the chat UI loads.

- [ ] **Step 2: Submit the same academic prompt**

Prompt:

```text
帮我找最近 5 年关于智能养殖行为识别、动物行为识别、计算机视觉监测的论文，给出 5 篇并说明优先读哪几篇。
```

Expected:

```text
The UI accepts the prompt.
The UI displays an academic paper search response.
The response is readable and does not show raw exceptions.
```

- [ ] **Step 3: Record frontend result**

Record:

```text
Browser smoke: passed
```

or:

```text
Browser smoke: blocked
Blocker: record the exact error, page state, or console/log detail in the smoke test document.
```

## Task 8: Smoke Test Record

**Files:**
- Create: `docs/ai-artifacts/academic-search-v1.2-smoke-test.md`

- [ ] **Step 1: Create smoke test document**

Create `docs/ai-artifacts/academic-search-v1.2-smoke-test.md` with:

```markdown
# Academic Search v1.2 Smoke Test

## Goal

Verify the main chat academic-search path after adding arXiv + OpenAlex abstract-level multi-source search.

## Reference Repository Borrowing

- `Imbad0202/academic-research-skills`: research workflow, clarification discipline, and grounded trust boundary.
- `ustc-ai4science/academic-search`: multi-source search, filtering, de-duplication, ranking, and aggregation validation.
- `chtc66/academic-skills`: skill workflow, digest-style paper output, Chinese reading guidance, and reading-priority summary.

## Local Configuration

- OpenAlex key configured locally in `src/main/resources/application.yml`.
- The real key is not recorded in this document and must not be committed.

## Test Prompt

```text
帮我找最近 5 年关于智能养殖行为识别、动物行为识别、计算机视觉监测的论文，给出 5 篇并说明优先读哪几篇。
```

## Verification

- Compile: `mvn -DskipTests test-compile`
- Compile result: `BUILD SUCCESS`, or the exact blocker message observed during compile.
- Full tests: not run because `AGENTS.md` says not to run `mvn test`.
- App start: `mvn spring-boot:run`
- API smoke result: `passed`, or the exact API blocker.
- OpenAlex provider observation: one of `called with result`, `called empty`, or `called failed`, followed by the exact reason when relevant.
- Browser smoke result: `passed`, or the exact browser blocker.

## Acceptance Notes

- Main chat remained the entry point.
- The academic skill stayed abstract-level.
- The answer did not claim PDF full-text reading.
- OpenAlex visibility in the final answer was not required as long as the provider was called.
```

- [ ] **Step 2: Replace fill-in markers with actual results**

Before commit, ensure the document contains no unresolved fill-in markers:

```powershell
rg -n "write `|write the exact|configure the real|TBD|TODO" docs/ai-artifacts/academic-search-v1.2-smoke-test.md
```

Expected: no output.

## Task 9: Secret Checks

**Files:**
- Inspect: all staged files

- [ ] **Step 1: Search for likely secrets**

Run:

```powershell
rg -n "OPENALEX_API_KEY|openalex.*api-key|api-key:|sk-|dashscope|DASHSCOPE_API_KEY" .
```

Expected: only safe example values or non-secret property names are present in staged files. Any real key must be removed before staging.

- [ ] **Step 2: Inspect staged diff**

Run:

```powershell
git diff --cached
```

Expected:

```text
No real OpenAlex key, DashScope key, or other secret appears in the staged diff.
```

## Task 10: Commit Feature Changes

**Files:**
- Stage only academic-search v1.2 feature files

- [ ] **Step 1: Stage feature files explicitly**

Run only for files that exist and belong to v1.2:

```powershell
git add src/main/java/org/yun/dto/AcademicSearchResultDto.java
git add src/main/java/org/yun/service/AcademicSearchService.java
git add src/main/java/org/yun/service/academic/AcademicSearchProvider.java
git add src/main/java/org/yun/service/academic/ArxivAcademicSearchProvider.java
git add src/main/java/org/yun/service/academic/OpenAlexAcademicSearchProvider.java
git add src/main/resources/application.example.yml
git add src/main/resources/skills/academic-search/SKILL.md
git add src/test/java/org/yun/service/AcademicSearchServiceTest.java
git add src/test/java/org/yun/service/AcademicSearchSkillWiringTest.java
git add src/test/java/org/yun/service/academic/
```

Do not stage `src/main/resources/application.yml` if it contains a real local key.

- [ ] **Step 2: Inspect staged feature diff**

Run:

```powershell
git diff --cached --name-only
git diff --cached
```

Expected: only academic-search feature files are staged, and no secrets are present.

- [ ] **Step 3: Commit feature changes**

Run:

```powershell
git commit -m "feat: add multi-source academic search"
```

Expected: commit succeeds.

## Task 11: Commit Documentation And Verification

**Files:**
- Stage: `docs/ai-artifacts/academic-search-v1.2-smoke-test.md`
- Stage: `docs/ai-artifacts/superpowers/specs/*academic-search*`
- Stage: `docs/ai-artifacts/superpowers/plans/*academic-search*`

- [ ] **Step 1: Stage docs**

Run:

```powershell
git add docs/ai-artifacts/academic-search-v1.2-smoke-test.md
git add docs/ai-artifacts/superpowers/specs/
git add docs/ai-artifacts/superpowers/plans/
```

- [ ] **Step 2: Inspect staged docs diff**

Run:

```powershell
git diff --cached --name-only
git diff --cached
```

Expected: staged docs contain no real keys and no unresolved fill-in markers.

- [ ] **Step 3: Commit docs**

Run:

```powershell
git commit -m "docs: record academic search v1.2 smoke test"
```

Expected: commit succeeds.

## Task 12: Final Status

**Files:**
- Inspect: worktree

- [ ] **Step 1: Check remaining changes**

Run:

```powershell
git status --short
```

Expected: unrelated worktree changes may remain. Academic-search v1.2 stabilization changes should be committed.

- [ ] **Step 2: Summarize outcome**

Report:

```text
Compile result: `BUILD SUCCESS`.
API smoke result: blocked after academic-search tool execution by model HTTPS `bad_record_mac`.
Browser smoke result: page load passed; full submit blocked by the same model-channel issue and temporary Playwright test package resolution.
OpenAlex provider observation: called with results.
Commits created: record commit hashes after commit.
Remaining unrelated changes: summarize remaining non-academic-search changes after commit.
```

Do not claim smoke test success unless the corresponding verification actually passed.

## Self-Review

- Spec coverage: the plan covers worktree classification, local key handling, compile verification, app start, API smoke, browser smoke, OpenAlex observation, smoke documentation, secret checks, and two commits.
- Reference repository borrowing: each of the three requested repositories is mapped to concrete verification/design behavior.
- Fill-in marker scan: Task 8 requires replacing all smoke-document fill-in instructions before commit.
- Type consistency: provider class names and file paths match the v1.2 implementation names.
- Scope check: no new provider, PDF reading, RAG import, or AI Ops mounting is introduced.
