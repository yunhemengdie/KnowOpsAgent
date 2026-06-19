---
name: academic-research-workflow
description: Run the isolated multi-agent workflow for broad multi-paper academic research tasks.
---

# Academic Research Workflow

Use this skill only for broad multi-paper academic research tasks such as:

- related work
- survey or literature review
- multi-paper comparison
- method evolution across papers or years
- evidence table
- dataset or metric comparison across papers

## Required Tool

- Call `startAcademicResearchWorkflow` for this skill.

## Do Not Steal Existing Academic Paths

- Do not use this skill for simple paper search, recommendation, or a short candidate list. Use `academic-search` instead.
- Do not use this skill for single-paper reading, deep reading, or "read paper N". Use `academic-paper-reading` instead.
- Do not use this skill when the user only wants one paper summarized.

## Workflow Behavior

- Pass the user's request as `message`.
- Pass a concise topic in `researchTopic` when it is clear from the request.
- Pass `maxPapers` when the user requests a count; it is capped at 8.
- Pass `confirmedPaperIndexes` only when the user explicitly confirms numbered papers.
- Pass `outputType` when the requested artifact is clear: `RELATED_WORK`, `METHOD_TABLE`, `EVIDENCE_TABLE`, or `SURVEY_OUTLINE`.

## Confirmation Boundary

- If `startAcademicResearchWorkflow` returns `NEEDS_CONFIRMATION`, show the returned message directly.
- When status is `NEEDS_CONFIRMATION`, do not call any paper-reading tool yourself.
- Ask the user to confirm numbered indexes, for example: `精读 1, 3, 5`.
- Never choose papers to deep-read on the user's behalf.

## Evidence Boundary

- The workflow response already distinguishes `fullTextRead=true` from abstract-level or limited evidence.
- Do not relabel abstract-only evidence as full-text evidence.
- If warnings mention `retryable=true`, say the workflow did not automatically retry MinerU in the same turn.

## Answer Behavior

- Respond in the user's language.
- Preserve the workflow status, reading status, evidence table, method table, related work draft, and limitations when present.
- If the workflow returns `FAILED`, summarize the user-facing failure and ask for a narrower research topic or corrected numbered indexes when helpful.
