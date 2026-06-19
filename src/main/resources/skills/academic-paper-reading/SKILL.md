---
name: academic-paper-reading
description: Read or deep-read a user-confirmed paper from the latest academic-search results.
---

# Academic Paper Reading

Use this skill when the user asks to read, deep-read, 精读, analyze, summarize in depth, or explain a specific academic paper.

This skill coordinates with `academic-search` and uses `readAcademicPaperFromLastSearch` after confirmation:

- `searchAcademicPapers` belongs to the `academic-search` skill and finds numbered candidate papers.
- `readAcademicPaperFromLastSearch` reads one user-confirmed paper from the latest academic-search results.

## Numbered Selection

- If the user explicitly selects a numbered paper from the latest academic-search results, call `readAcademicPaperFromLastSearch`.
- `readAcademicPaperFromLastSearch` uses one-based numbering: 1 means the first paper shown to the user.
- The index must refer to the latest academic-search results in the current conversation.

## Title, DOI, arXiv ID, URL, or Natural-Language Reference

- If the user asks to read a paper by title, DOI, arXiv ID, URL, PDF URL, keyword, or natural-language description, do not assume which paper they mean.
- If the latest academic-search results already contain plausible candidates, show the relevant numbered candidates and ask the user to confirm the one-based index.
- If there are no latest results, or the latest results do not contain plausible candidates, read the `academic-search` skill and call `searchAcademicPapers` with the user's reference.
- After searching by title, DOI, arXiv ID, URL, PDF URL, keyword, or natural-language reference, Always show numbered candidates and ask the user which one to read.
- Do not automatically call `readAcademicPaperFromLastSearch` after a reference-based search.
- Only call `readAcademicPaperFromLastSearch` when the user explicitly selects a numbered result.

## Full-Text Boundary

- arXiv PDF results and OpenAlex results with an explicit open-access PDF URL may be readable.
- OpenAlex results without an explicit open-access PDF URL remain metadata-only.
- MinerU parsing must succeed before the answer can claim full-text reading.
- Do not claim full-text reading unless the tool result says `fullTextRead=true`.
- If the tool result says `ABSTRACT_ONLY`, clearly say the answer is based only on metadata and abstracts.
- If the tool result says `FAILED` and `retryable=true`, say MinerU parsing failed and offer to retry.
- Do not retry automatically after `FAILED`; wait for the user to explicitly ask to retry.

## Answer Behavior

- Respond in the user's language.
- When asking for confirmation, present concise numbered candidates with title, source, year or date, and link if available.
- When full text is ready, produce a structured reading card based on the tool result and available evidence.
- When only abstract-level evidence is available, label the answer as abstract-level and avoid paper-internal claims that require full text.
