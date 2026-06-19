# Academic Paper Reading Skill Split Smoke Test

Date: 2026-06-18

## Goal

Verify the main `/api/chat` path after splitting `academic-search` and `academic-paper-reading`, especially:

- Search uses `academic-search`.
- Numbered reading uses `academic-paper-reading`.
- Title/reference-based reading shows numbered candidates and waits for user confirmation.
- The agent does not claim full-text reading unless the tool returns `fullTextRead=true`.

## Runtime

- Existing app on port `9900` was not used because it started before the latest skill changes.
- A temporary current-code app instance was started on port `9901`.
- Smoke artifacts were saved under `output/smoke/`.
- Full `mvn test` was not run, following `AGENTS.md`.

## Scenario 1: Search Papers

Request:

```text
搜索智能养殖行为识别最近论文
```

Result:

- Passed.
- `/api/chat` returned a successful answer with numbered academic-search results.
- The agent read `academic-search` and called `searchAcademicPapers`.
- After a fix, the search skill explicitly requires preserving the exact `searchAcademicPapers` return order when displaying numbered results.

Evidence file:

```text
output/smoke/academic-skill-split-fixed-step1-search.json
```

## Scenario 2: Read Numbered Paper

Request in the same conversation:

```text
精读第 2 篇
```

Initial observation before fix:

- The agent read `academic-paper-reading` and called `readAcademicPaperFromLastSearch(2)`.
- However, the displayed search result order did not match the stored tool-result order.
- The user-visible "第 2 篇" and the selected stored result could point to different papers.

Fix applied:

- Updated both `academic-search` skill copies to require:
  - Preserve the exact order returned by `searchAcademicPapers`.
  - Do not re-rank, regroup, or reorder returned papers in the final answer.
- Added `AcademicSearchSkillWiringTest` assertions for these rules.

Retest result:

- Passed for numbered alignment.
- The displayed second result was `Precision Livestock Farming Research: A Global Scientometric Review`.
- `readAcademicPaperFromLastSearch(2)` selected the same paper.
- MinerU parsing failed, and the answer downgraded to an abstract-level reading card instead of claiming full-text reading.

Additional observation:

- The agent retried MinerU automatically once after `FAILED retryable=true`.
- This is not desired behavior.

Follow-up fix applied:

- Updated both `academic-paper-reading` skill copies to say:

```text
Do not retry automatically after `FAILED`; wait for the user to explicitly ask to retry.
```

- Added `AcademicPaperReadingSkillWiringTest` coverage for this rule.

Evidence file:

```text
output/smoke/academic-skill-split-fixed-step2-read-numbered.json
```

## Scenario 3: Read By Title / Reference

Request in a fresh conversation:

```text
精读 Attention Is All You Need
```

Initial observation before fix:

- Failed with:

```text
Multiple tools with the same name (readAcademicPaperFromLastSearch, searchAcademicPapers) found in ToolCallingChatOptions
```

Root cause:

- The same `AcademicSearchTools` callbacks were registered under both `academic-search` and `academic-paper-reading`.
- When the model activated both skills in one turn, Spring AI rejected duplicate tool names.

Fix applied:

- `academic-search` now receives only `searchAcademicPapers`.
- `academic-paper-reading` now receives only `readAcademicPaperFromLastSearch`.
- `academic-paper-reading` instructs the agent to read `academic-search` when it needs to search by title/reference.
- Added `ChatServiceTest` coverage to ensure tool names do not overlap across academic skill groups.

Retest result:

- Passed.
- The agent searched for `Attention Is All You Need`.
- It showed numbered candidates.
- It asked the user to confirm the intended numbered paper.
- It did not call `readAcademicPaperFromLastSearch` automatically.

Evidence file:

```text
output/smoke/academic-skill-split-fixed-title-reference.json
```

## Scenario 4: Confirm Candidate After Title Search

Request sequence:

```text
User: 精读 Attention Is All You Need
Agent: shows numbered candidates and asks for confirmation
User: 第 1 篇
Agent: calls readAcademicPaperFromLastSearch(1)
```

Result:

- Partially passed.
- The candidate-confirmation turn worked.
- The follow-up `第 1 篇` selected `Attention Is All You Need` through `readAcademicPaperFromLastSearch(1)`.
- MinerU parsing failed, so the answer downgraded to metadata/abstract-level content.

Important finding:

- The model still called `readAcademicPaperFromLastSearch(1)` twice in the same assistant turn after the first `FAILED retryable=true`, despite the skill instruction saying not to retry automatically.

Fix applied:

- Added a tool-level guard in `AcademicSearchTools`.
- Each scoped `AcademicSearchTools` instance now tracks read attempts by one-based index for the current agent turn.
- A second same-index call in the same turn returns a blocked automatic-retry result instead of invoking `AcademicPaperReadingService` again.
- User-initiated retry remains possible in a later turn because each chat request builds a fresh scoped tool instance.

Automated coverage:

- `AcademicSearchToolsTest.readToolBlocksAutomaticRetryWithinSameScopedToolInstance`
  - verifies a repeated same-index call only invokes `AcademicPaperReadingService` once.
  - verifies the second result contains the blocked retry stage message.

Evidence files:

```text
output/smoke/academic-confirm-loop-step1-title.json
output/smoke/academic-confirm-loop-step2-confirm.json
output/smoke/academic-confirm-loop-messages.json
```

Follow-up live retest:

- A fresh current-code app was started on port `9901`.
- Retrying the title-search step was blocked by upstream model rate limiting:

```text
Exception: 429 - {"status":429,"title":"Too Many Requests"}
```

- Because of the rate limit, the final guarded live retest could not complete.
- The deterministic guard is covered by focused tests.

## Verification

Focused regression:

```text
mvn "-Dtest=AcademicSearchSkillWiringTest,AcademicPaperReadingSkillWiringTest,ChatServiceTest,AcademicSearchToolsTest" test
BUILD SUCCESS
Tests run: 20, Failures: 0, Errors: 0, Skipped: 0
```

Compile verification:

```text
mvn -DskipTests test-compile
BUILD SUCCESS
```

## Current Status

The skill split works on the main chat path after the smoke-driven fixes:

- Search and reading skills are both loaded.
- Reference-based reading requires user confirmation.
- Duplicate dynamic tool registration is prevented.
- Numbered result display is instructed to preserve tool-result order.
- Full-text claims remain gated on `fullTextRead=true`.
- Same-turn automatic retry of `readAcademicPaperFromLastSearch` is blocked at the tool layer.

Remaining risk:

- The final live retest of the automatic-retry guard was blocked by upstream 429 rate limiting.
- Run the confirm-candidate smoke again when the model provider is no longer rate-limited.
