# Academic Search v1.3 Reading Loop Design

## Goal

Extend the delivered `academic-search` capability from abstract-level multi-source search into a user-selected full-paper reading loop.

The v1.3 target is:

```text
academic-search results -> user selects paper -> arXiv PDF -> MinerU -> Markdown -> current conversation RAG -> structured reading card
```

This design keeps the Spring AI Alibaba Skills path as the entry point and reuses the existing MinerU PDF parsing stack already present in `KnowOpsAgent`.

## Confirmed Decisions

- Use option B: dual entry points with one backend path.
- Support both chat commands such as `精读第 2 篇` and frontend paper-card `精读` buttons.
- Save only the most recent academic-search result list per conversation.
- Show stable result numbers in the search answer and UI.
- Trigger full reading only after the user explicitly selects a paper.
- Use arXiv PDF as the v1 full-text source.
- Keep OpenAlex as metadata enrichment in this version.
- Reuse existing `KnowOpsAgent` MinerU integration instead of adding PDFBox.
- Keep parsed reading context available only inside the current conversation.
- Do not implement automatic cleanup in v1.3.
- Stream stage updates during long-running parsing.
- If MinerU fails, show the failure, allow retry, and clearly downgrade to abstract-level assistance.
- Treat the existing model HTTPS `bad_record_mac / Tag mismatch` issue as an external smoke-test blocker, not as a reason to block tool, MinerU, or indexing work.

## Out of Scope

- Semantic Scholar, Crossref, PubMed, or other new providers.
- OpenAlex open-access PDF download.
- Publisher landing-page scraping.
- Long-term paper library or cross-conversation reuse.
- Automatic lifecycle cleanup for PDFs, Markdown, MinIO objects, or vectors.
- Replacing MinerU with PDFBox.
- AI Ops agent mounting.
- Claiming full-text reading unless MinerU parsing has succeeded.

## Reference Repository Borrowing

The three referenced repositories are design inspirations only. No code is copied or migrated.

- `Imbad0202/academic-research-skills`: borrow the research-assistant trust boundary and clarification discipline. In this project that means the agent searches before answering, asks for selection before full reading, and never claims full-text reading unless the selected paper has been parsed.
- `ustc-ai4science/academic-search`: borrow the multi-source search and post-search selection shape. In this project that means arXiv plus OpenAlex aggregation, numbered results, provider-aware metadata, result selection, de-duplication, ranking, and layered smoke-test validation.
- `chtc66/academic-skills`: borrow the skill workflow and digest-style paper output. In this project that means a Spring AI Alibaba skill that produces Chinese-friendly reading cards, reading priority advice, and a short digest after full-text parsing.

## Architecture

The architecture uses two user entry points and one backend orchestration path.

1. The user searches for papers through the main chat `academic-search` skill.
2. `searchAcademicPapers` returns numbered paper candidates and saves the latest result list for the current conversation.
3. The user selects a paper either by saying `精读第 N 篇` or by clicking a frontend `精读` button.
4. Both entry points resolve to the same backend selection service using `conversationId + resultIndex`.
5. If the selected result has an arXiv PDF URL, the reading service sends it through the existing MinerU parsing pipeline.
6. The resulting Markdown is indexed only for the current conversation.
7. RAG retrieves supporting chunks from the selected paper and produces a structured reading card plus a short summary.

The current upload PDF flow already uses MinerU. v1.3 should reuse that capability rather than introduce a second PDF parser.

## Components

### `AcademicSearchSessionStore`

Stores the latest academic-search result list for each conversation.

Responsibilities:

- `save(conversationId, results)`
- `get(conversationId)`
- `select(conversationId, index)`
- Return clear errors for missing conversation state or out-of-range indexes.

The first version can be in-memory, matching the current conversation-oriented behavior. It should be narrow enough to replace later if persistence is needed.

### `AcademicPaperReadingService`

Orchestrates full-paper reading for a selected search result.

Inputs:

- `conversationId`
- one-based result index, or a normalized paper identifier from the UI

Responsibilities:

- Resolve the selected paper from `AcademicSearchSessionStore`.
- Validate that the selected paper supports v1.3 full reading.
- Stream or expose stage states.
- Reuse MinerU PDF parsing.
- Store parsed Markdown in the current conversation context.
- Trigger or reuse conversation-scoped indexing.
- Build the final reading-card input for the agent/RAG path.
- Record failure reason and retry eligibility.

### `AcademicPaperReadingTools`

Adds an agent tool for chat-driven selection.

Example tool shape:

```text
readAcademicPaperFromLastSearch(index)
```

The tool description must make the boundary explicit:

- It reads only from the latest academic-search results in the current conversation.
- It supports arXiv PDFs in v1.3.
- It must not claim full-text reading if parsing fails or if no PDF URL is available.

### Frontend Paper Cards

The frontend should show stable numbers on search results and a `精读` action for each paper.

The button path should call a backend API with:

- `conversationId`
- one-based result index

The API path and the tool path should both call `AcademicPaperReadingService`, so the behavior remains identical across UI and chat.

### Existing MinerU and RAG Components

Prefer reuse of:

- `PdfParseService`
- `MineruCloudApiClient`
- `DocumentProcessServiceImpl`
- `VectorIndexService`
- `DocumentChunkService`
- current conversation document context and RAG retrieval paths

If existing upload-oriented services require a stored `KnowledgeDocument`, the reading service should create a conversation-scoped document record for the selected arXiv PDF rather than bypassing document status tracking.

## Data Flow

### Search Flow

1. User asks for papers.
2. `academic-search` skill calls `searchAcademicPapers`.
3. `AcademicSearchService` aggregates arXiv and OpenAlex.
4. Results are shaped, filtered, de-duplicated, ranked, and numbered.
5. `AcademicSearchSessionStore` saves the result list under the current `conversationId`.
6. The agent response displays the numbered papers and tells the user they can say `精读第 N 篇` or use the UI button.

### Reading Flow

1. User selects a paper by chat or UI.
2. `AcademicPaperReadingService` resolves the selected result from the latest saved list.
3. The service verifies that the paper has an arXiv PDF URL.
4. The service emits stage updates:

```text
已选择论文
正在提交 arXiv PDF 到 MinerU
MinerU 解析中
正在将 Markdown 加入当前会话索引
正在生成结构化阅读卡片
```

5. MinerU returns Markdown.
6. Markdown chunks are indexed for the current conversation only.
7. RAG retrieves relevant chunks from the selected paper.
8. The final answer contains a structured reading card, a short Chinese digest, and section-name anchors.

## Output Contract

The final full-reading response should include:

- paper title
- year
- authors when available
- source and URL
- core research problem
- method overview
- data or experiment notes when present
- key findings
- limitations and cautions
- why to read or skip first
- section or subsection anchors, such as `Abstract`, `Method`, `Experiments`, `Conclusion`
- a short Chinese summary in 3 to 5 sentences

The response must distinguish between:

- full-text reading based on parsed Markdown
- abstract-level reading based only on metadata and abstracts

## Error Handling

### Missing Latest Search

If the user asks `精读第 2 篇` without a recent search result list:

```text
请先搜索论文，我会保存最近一次搜索结果，然后你可以选择第 N 篇精读。
```

### Invalid Index

If the selected index is out of range:

```text
最近一次搜索只有 5 篇，可选择 1-5。
```

### No Supported PDF

If the selected paper has no arXiv PDF URL:

- do not attempt publisher scraping
- return abstract-level assistance
- state that v1.3 only supports arXiv PDF full reading

### MinerU Failure

If MinerU submit, polling, download, or Markdown extraction fails:

- show the failure stage and sanitized reason
- allow retry
- keep abstract-level metadata available
- do not claim the PDF was fully read

### Model HTTPS Failure

If the final model call still fails with `bad_record_mac / Tag mismatch`:

- record it as a model-channel blocker
- still verify and document whether selection, MinerU, Markdown, and indexing succeeded

## Frontend Design

Use the confirmed B layout:

- Search answers show numbered paper cards.
- Each card exposes a `精读` button.
- The same paper can be selected by chat text or by button.
- The UI displays stage updates in the chat stream:

```text
已选择第 2 篇
正在提交 PDF 到 MinerU
MinerU 解析中
正在加入当前会话
正在生成阅读卡片
```

- Completed reading cards render in the chat transcript.
- A failed reading attempt shows the retry action and a clear downgrade note.

## Testing Strategy

Follow `AGENTS.md`: do not run `mvn test`. Use compile verification and focused source-level tests.

### Compile

Run:

```powershell
mvn -DskipTests test-compile
```

Expected: `BUILD SUCCESS`.

### Test Source Coverage

Add or update tests for:

- saving latest academic-search results per conversation
- selecting one-based result indexes
- missing latest search state
- out-of-range indexes
- no arXiv PDF downgrade behavior
- MinerU failure state and retry eligibility
- tool wiring for `readAcademicPaperFromLastSearch`
- frontend API request shape for `conversationId + index`
- no accidental claim of full-text reading when parsing fails

### Smoke Tests

Layered smoke verification should record:

- search was executed
- latest results were saved
- selected index resolved to the expected paper
- arXiv PDF URL was found
- MinerU was called
- Markdown was produced or failure was recorded
- Markdown entered the current conversation indexing path
- reading card generation succeeded or was blocked by the model HTTPS issue

## Acceptance Criteria

- `mvn -DskipTests test-compile` passes.
- `searchAcademicPapers` saves the latest numbered result list for the conversation.
- Chat command `精读第 N 篇` resolves against the latest search results.
- Frontend `精读` button calls the same backend reading path.
- arXiv PDF results can be submitted to the existing MinerU parser.
- Parsed Markdown is indexed only for the current conversation.
- The final answer includes a structured reading card, a short Chinese digest, and section-name anchors when model generation succeeds.
- Failures are visible, retryable, and do not falsely claim full-text reading.
- OpenAlex remains metadata-only in v1.3.
- Staged changes contain no real OpenAlex, DashScope, MinerU, MinIO, or other secrets.

## Commit Strategy

Use separate commits:

```text
feat: add academic paper reading loop
docs: record academic reading loop design and smoke test
```

The feature commit should contain implementation, tests, skill wording, and frontend/API changes. The docs commit should contain design, plan, and smoke-test records.

## Risks

- MinerU parsing latency may make the chat experience feel slow, so stage updates are required.
- Current model HTTPS instability may still block final answer generation.
- Reusing upload-oriented document services may require a clean conversation-scoped document record.
- Current worktree has unrelated changes; implementation must stage only reading-loop files.
- `docs/ai-artifacts/OPTIMIZATION.md` has a known historical key-fragment risk and should be cleaned cautiously before future commits that touch docs artifacts.
