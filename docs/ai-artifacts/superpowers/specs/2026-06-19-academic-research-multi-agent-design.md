# Academic Research Multi-Agent MVP Design

Date: 2026-06-19

## Goal

Add a true multi-agent academic research workflow for multi-paper tasks without destabilizing the existing single-chat academic search and paper-reading path.

The MVP targets requests such as:

- "帮我做 LLM agents for AIOps 的 related work"
- "找 8 篇论文并按方法分类"
- "比较近五年这个方向的方法演进"
- "生成方法、数据集、指标对比表"

The workflow must preserve the Phase 1 academic-search and academic-paper-reading boundaries:

- Single-paper search and reading continue to work through the existing `/api/chat` route.
- Non-numbered paper reading requests still require numbered candidate confirmation first.
- A paper can only be described as full-text-read when `fullTextRead=true`.
- Abstract-only evidence must not be presented as full-text evidence.
- MinerU retryable failures can be reported as retryable, but the system must not automatically retry in the same turn.

## Non-Goals

The MVP will not build a full autonomous research pipeline.

It will not:

- Draft a complete survey paper.
- Persist a long-lived research project database.
- Run background batch jobs.
- Parallelize paper PDF parsing.
- Replace the existing `academic-search` or `academic-paper-reading` skills.
- Automatically route all academic chat traffic into multi-agent orchestration.

## Recommended Shape

Use an independent API first, then add a skill wrapper later.

Phase 2.1:

```text
/api/academic_research
  -> AcademicResearchController
  -> AcademicResearchService
  -> SupervisorAgent
      -> research_planner_agent
      -> paper_search_agent
      -> paper_reading_agent
      -> synthesis_agent
      -> critic_agent
```

Phase 2.2:

```text
ordinary /api/chat ReactAgent
  -> SkillsAgentHook
      -> academic-research-workflow skill
          -> AcademicResearchTools
              -> AcademicResearchService
```

This keeps the first implementation testable and isolated, while leaving a clean path for conversation-triggered usage later.

## Why Markdown Agent Prompts

Agent behavior should live in Markdown files, not as large hard-coded Java strings.

Java should instantiate runtime objects, inject tools, bind conversation state, and extract final reports. Markdown should define each agent's role, constraints, output contract, and evidence rules.

Prompt files:

```text
src/main/resources/prompts/academic-research/agents/research-planner.md
src/main/resources/prompts/academic-research/agents/paper-search.md
src/main/resources/prompts/academic-research/agents/paper-reading.md
src/main/resources/prompts/academic-research/agents/synthesis.md
src/main/resources/prompts/academic-research/agents/critic.md
```

`AcademicResearchService` loads these files and passes them into `ReactAgent.builder().systemPrompt(...)`.

This mirrors the maintainability benefits of Markdown-based agent repositories while staying compatible with the current Spring AI Alibaba runtime.

## Agent Responsibilities

### research_planner_agent

The planner decides the next workflow step.

Responsibilities:

- Interpret the user's research request.
- Decide whether the workflow is in search, confirmation, reading, synthesis, critique, or finish stage.
- Ask for user confirmation before full reading multiple papers.
- Avoid calling reading tools for non-numbered references.
- Produce control JSON that the supervisor can use.

Allowed behavior:

- It may ask `paper_search_agent` to search.
- It may ask `paper_reading_agent` to read only explicitly confirmed indexes.
- It may ask `synthesis_agent` to synthesize after enough evidence exists.
- It may finish with a confirmation request when papers have not yet been confirmed.

### paper_search_agent

The search agent searches and organizes candidate papers.

Responsibilities:

- Call `searchAcademicPapers`.
- Use concise English academic queries, even when the user asks in Chinese.
- Return numbered candidates.
- Group papers by theme, method, year range, or relevance when helpful.
- Save latest results through the existing conversation-scoped search tool.

Restrictions:

- It cannot call paper-reading tools.
- It cannot claim full-text reading.
- It cannot invent metadata missing from search results.

### paper_reading_agent

The reading agent reads only user-confirmed numbered papers.

Responsibilities:

- Parse confirmed indexes from the user request or planner state.
- Call `readAcademicPaperFromLastSearch(index)`.
- Preserve the returned `fullTextRead`, `retryable`, `status`, `downgradeNote`, and evidence fields.
- Report unsupported PDF or MinerU failure as an evidence limitation.

Restrictions:

- It cannot choose papers from title, DOI, arXiv ID, URL, PDF URL, keywords, or natural-language descriptions without a numbered confirmation.
- It cannot retry MinerU automatically after a retryable failure in the same turn.
- It cannot present abstract-only content as full-text reading.

### synthesis_agent

The synthesis agent produces user-facing research artifacts.

Responsibilities:

- Build related-work notes.
- Build method comparison tables.
- Build evidence tables.
- Distinguish full-text evidence from abstract-only evidence.
- Surface evidence gaps.

Restrictions:

- It does not call tools.
- It only uses search and reading outputs already collected by previous agents.
- It must keep claims traceable to available evidence.

### critic_agent

The critic agent checks the draft before the final answer.

Responsibilities:

- Identify unsupported claims.
- Check whether full-text claims require `fullTextRead=true`.
- Check whether selected papers were explicitly confirmed by number.
- Check whether abstract-only evidence is clearly labeled.
- Recommend a final answer revision when the draft overclaims.

Restrictions:

- It does not call tools.
- It does not add new facts.
- It reviews evidence boundaries, not writing style alone.

## User Flow

### First Turn: Search And Candidate Confirmation

Input:

```json
{
  "conversationId": "c-123",
  "message": "帮我做 LLM agents for AIOps 的 related work，找 8 篇并分类"
}
```

Expected behavior:

```text
1. Supervisor asks planner for the next step.
2. Planner delegates search to paper_search_agent.
3. Search agent calls searchAcademicPapers.
4. Planner/synthesis response groups numbered candidates.
5. Final response asks the user to confirm which indexes to read.
```

Output should include:

- Numbered candidate list.
- Grouping or short rationale.
- Clear prompt such as "请确认要精读哪些编号，例如：精读 1, 3, 5。"
- No full-text claims.

### Second Turn: Confirmed Reading And Synthesis

Input:

```json
{
  "conversationId": "c-123",
  "message": "精读 1, 3, 5，生成方法对比表和 related work 草稿"
}
```

Expected behavior:

```text
1. Planner recognizes explicit numbered confirmation.
2. Reading agent calls readAcademicPaperFromLastSearch for indexes 1, 3, and 5.
3. Synthesis agent drafts the requested artifacts.
4. Critic agent checks evidence boundaries.
5. Final answer includes labels for full-text and abstract-only evidence.
```

Output should include:

- Reading status per paper.
- Evidence table.
- Method comparison table when requested.
- Related-work draft when requested.
- Limitations for unsupported PDFs or failed parsing.

## API Contract

Add `AcademicResearchRequest`:

```json
{
  "conversationId": "string",
  "message": "string",
  "maxPapers": 8,
  "confirmedPaperIndexes": [1, 3, 5],
  "outputType": "RELATED_WORK"
}
```

Required fields:

- `conversationId`
- `message`

Optional fields:

- `maxPapers`: default 8, capped at 8 for MVP.
- `confirmedPaperIndexes`: explicit structured confirmation from future UI controls.
- `outputType`: optional hint such as `RELATED_WORK`, `METHOD_TABLE`, `EVIDENCE_TABLE`, or `SURVEY_OUTLINE`.

Add `AcademicResearchResponse`:

```json
{
  "status": "NEEDS_CONFIRMATION | COMPLETED | FAILED",
  "conversationId": "string",
  "message": "markdown final response",
  "candidateCount": 8,
  "readPaperIndexes": [1, 3, 5],
  "warnings": ["string"]
}
```

For MVP, the frontend can display `message` directly. Structured fields support later UI improvements.

## State And Data Flow

Use existing state wherever possible.

```text
conversationId
  -> AcademicSearchTools.scopedToConversation(conversationId)
  -> AcademicSearchSessionStore latest results
  -> AcademicPaperReadingTools.scopedToConversation(conversationId)
  -> readAcademicPaperFromLastSearch(index)
```

The first implementation does not need a new persistent research-session table.

The supervisor state should carry:

```text
researchQuestion
candidateSummary
confirmedPaperIndexes
readingResults
synthesisDraft
criticFeedback
finalReport
```

If the supervisor framework does not make cross-agent structured state ergonomic enough, the service may instruct agents to emit compact JSON strings in their output keys, mirroring the existing `AiOpsService` planner/executor pattern.

## Tool Wiring

`paper_search_agent` receives only:

```text
AcademicSearchTools.scopedToConversation(conversationId)
```

`paper_reading_agent` receives only:

```text
AcademicPaperReadingTools.scopedToConversation(conversationId)
```

`synthesis_agent` and `critic_agent` receive no academic tools in the MVP.

This prevents agents from bypassing their responsibility boundaries.

## Report Extraction

`AcademicResearchService` should extract the final Markdown response from a control JSON field when possible:

```json
{
  "decision": "FINISH",
  "status": "COMPLETED",
  "finalReport": "# Related Work\n..."
}
```

If the model returns plain Markdown, the service may return it directly.

If the final output is missing or malformed, the service should return a clear failure response rather than exposing internal control JSON.

## Error Handling

Search failures:

- Return `FAILED` with the failed query and no fabricated candidates.

No candidates:

- Return `NEEDS_CONFIRMATION` or `FAILED` depending on whether the user can refine the query.

No confirmed indexes:

- Return `NEEDS_CONFIRMATION` with numbered candidates.

Invalid confirmed index:

- Report the invalid index and ask the user to choose from current numbered results.

MinerU parse failure:

- Preserve `retryable=true` and downgrade note.
- Do not automatically retry.
- Label the paper as abstract-level or unavailable full-text evidence.

Supervisor or model failure:

- Return `FAILED` with a concise user-facing explanation.

## Testing Strategy

Focused tests should cover:

- `AcademicResearchService` builds all five sub-agents.
- Agent prompts are loaded from Markdown files.
- Search agent receives search tools only.
- Reading agent receives reading tools only.
- Synthesis and critic agents receive no academic tools.
- First-turn broad research request returns a confirmation request instead of reading papers.
- Numbered confirmation allows reading tool calls.
- Title/DOI/URL-based reading request does not call reading tool before numbered confirmation.
- `fullTextRead=false` appears as abstract-level or limited evidence in final output.
- MinerU retryable failure does not trigger automatic retry in the same turn.
- `mvn -DskipTests test-compile` passes.

Do not run the full test suite by default; follow `AGENTS.md` and run focused tests plus test compilation.

## Future Skill Wrapper

After the independent API is stable, add:

```text
src/main/resources/skills/academic-research-workflow/SKILL.md
skills/skills/academic-research-workflow/SKILL.md
```

Add:

```text
AcademicResearchTools.startAcademicResearchWorkflow(...)
```

The skill should route only broad multi-paper research tasks to the workflow:

- related work
- survey
- multi-paper comparison
- method evolution
- evidence table
- dataset/metric comparison across papers

It should not route simple search or single-paper reading tasks away from the existing skills.

`ChatService.buildSkillsHook(conversationId)` can then add a third group:

```text
academic-research-workflow -> startAcademicResearchWorkflow
```

The existing academic prompt can mention this skill only for multi-paper research workflows.

## Acceptance Criteria

The MVP is complete when:

- `/api/academic_research` supports first-turn search and candidate confirmation.
- A second turn with explicit numbered indexes can read selected papers and synthesize a report.
- Agent prompts live in Markdown resources.
- The multi-agent service does not alter the existing `/api/chat` academic search/reading behavior.
- Tests prove tool boundaries and confirmation behavior.
- The final answer clearly distinguishes full-text and abstract-only evidence.

## Open Design Decisions Resolved

- Entry point: independent API first.
- Prompt storage: Markdown resources.
- Conversation integration: future skill wrapper, not first implementation.
- State: reuse `AcademicSearchSessionStore` and supervisor state; no new persistence in MVP.
- Agent count: five roles for conceptual clarity, but only search and reading agents get tools.
