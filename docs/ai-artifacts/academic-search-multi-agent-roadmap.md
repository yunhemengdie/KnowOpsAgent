# Academic Search Multi-Agent Roadmap

## Current Recommendation

Do not introduce a full multi-agent architecture yet.

The current `academic-search` and `academic-paper-reading` split is enough for the near-term workflow:

```text
academic-search
  -> search, aggregate, rank, number, and save candidates

academic-paper-reading
  -> handle reading intent, require candidate confirmation, and call full-reading tools

AcademicSearchSessionStore
  -> preserve conversationId + latest numbered results

readAcademicPaperFromLastSearch
  -> deterministic reading entry point after explicit user selection
```

This keeps the system easy to test and avoids premature orchestration complexity.

## Phase 1: Skill-Based Search And Reading

Status: current direction.

Use two skills:

- `academic-search`
- `academic-paper-reading`

Responsibilities:

- Search skill handles paper discovery, metadata aggregation, result ranking, numbered display, and latest-result persistence.
- Reading skill handles "read/deep-read/精读/analyze" requests.
- Numbered selection can call `readAcademicPaperFromLastSearch(N)` directly.
- Title, DOI, arXiv ID, URL, PDF URL, keyword, or natural-language references must first produce numbered candidates and ask the user to confirm.
- The agent may decide strategy, but Java tools enforce state and full-text boundaries.

Exit criteria for this phase:

- Search and reading prompts are stable.
- Users can reliably search, select, and read a numbered paper.
- The agent does not claim full-text reading unless `fullTextRead=true`.
- Reference-based reading consistently asks for candidate confirmation.

## Phase 2: Lightweight Research Workflow Skill

Add this only when users start asking for multi-paper research workflows, such as:

- "帮我围绕某个方向做 related work"
- "找 20 篇论文并分类整理"
- "比较近五年方法演进"
- "生成综述提纲"
- "整理一张方法/数据集/指标对比表"

Introduce a new orchestrator skill:

```text
academic-research-workflow
```

It should not replace the existing skills. It should coordinate them:

```text
research question
  -> academic-search
  -> candidate grouping
  -> user confirmation
  -> academic-paper-reading for selected papers
  -> synthesis / comparison / outline
```

Responsibilities:

- Break a broad research request into search, selection, reading, and synthesis steps.
- Ask for user confirmation before expensive full-reading of multiple papers.
- Track which papers were selected, read, skipped, or abstract-only.
- Produce lightweight artifacts such as evidence tables, method matrices, or related-work outlines.

Keep this as skill-level orchestration first, not true multi-agent orchestration.

## Phase 3: True Multi-Agent Research Pipeline

Add true multi-agent orchestration only if the product grows beyond search plus single-paper reading.

Good triggers:

- Parallel reading of multiple papers is needed.
- The system must create evidence tables or citation matrices.
- The system must extract method, dataset, metrics, limitations, and conclusions across many papers.
- The system needs a critic/reviewer role to challenge conclusions.
- The output becomes a research report, literature review, proposal, or paper draft.

Possible agent roles:

```text
search agent
  -> finds candidate papers

source verification agent
  -> checks metadata, source quality, DOI/arXiv links, and open PDF availability

paper reading agent
  -> reads confirmed papers and extracts structured notes

synthesis agent
  -> groups papers by theme, method, dataset, metric, and finding

critic/reviewer agent
  -> checks overclaims, missing evidence, and abstract-only boundaries

report writer agent
  -> produces final related work, survey notes, or research report
```

Required state before this phase:

- A stable artifact model for selected papers, reading status, evidence snippets, and citation metadata.
- Clear handoff contracts between agents.
- A checkpoint policy for user confirmation.
- Focused tests for routing, state transitions, and evidence-boundary behavior.

## Design Principle

Use the smallest orchestration layer that matches the workflow:

```text
single paper search/read
  -> skills + tools

multi-paper guided workflow
  -> orchestrator skill

full research pipeline
  -> multi-agent system
```

This leaves room to grow without making the current academic-search feature harder to reason about.
