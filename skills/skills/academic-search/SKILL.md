---
name: academic-search
description: Search configured academic metadata sources for a research topic, save numbered results, and optionally read a user-selected arXiv PDF.
---

# Academic Search

Use this skill when the user asks to find, search, recommend, compare, or survey academic papers,
including arXiv papers, OpenAlex-indexed works, papers, literature, research works, surveys,
related work, or recent progress.

## Required Tool

- Call `searchAcademicPapers` before answering paper-search questions.
- Call `readAcademicPaperFromLastSearch` when the user selects a numbered paper from the latest academic-search results for full reading.

## Search Behavior

- Search first when the user gives a usable research topic.
- Ask at most one clarifying question only when the topic is too broad or no usable academic query can be extracted.
- For Chinese or conversational questions, rewrite the topic into one concise English academic query before calling the tool.
- If the user already provides an English paper title, arXiv term, DOI, or precise English keywords, use them directly.
- Prefer papers from the last 5 years.
- Prefer 5-8 useful papers over a long undifferentiated list.
- Rank results by relevance first, then recency, then source priority.
- Results may come from configured academic metadata sources such as arXiv and optional OpenAlex.
- Do not invent papers, authors, URLs, abstracts, dates, citation counts, venues, categories, concepts, or PDF links.
- Search answers use metadata and abstracts only. Do not claim to have read the full PDF from search results alone.

## Full-reading v1.3

- Call `searchAcademicPapers` before answering paper-search questions.
- The search result list is numbered and saved as the latest academic-search results for the current conversation.
- If the user asks to read, deep-read, 精读, or analyze the Nth paper from the latest results, call `readAcademicPaperFromLastSearch`.
- `readAcademicPaperFromLastSearch` uses one-based numbering: 1 means the first paper shown to the user.
- V1.3 supports full reading only for arXiv PDF results.
- OpenAlex remains a metadata-only source in v1.3.
- Do not claim full-text reading unless MinerU parsing succeeds and the tool result says `fullTextRead=true`.
- If the tool result says `ABSTRACT_ONLY` or `FAILED`, clearly say the answer is based only on metadata and abstracts, and mention retry when `retryable=true`.

## Answer Format

Respond in the user's language. For each useful paper, include:

1. Title
2. Source and date or year if available
3. Authors if available
4. Categories or concepts if available
5. Link
6. Why it is relevant
7. One-sentence abstract-level reading guidance
8. One follow-up question the user can ask about this paper or topic

End with a short note naming the top 2-3 papers worth reading first and why.
If results are sparse, say so and suggest how to broaden or refine the query.
