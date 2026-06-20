---
name: academic-search
description: Search configured academic metadata sources for a research topic and save numbered abstract-level results.
---

# Academic Search

Use this skill when the user asks to find, search, recommend, compare, or survey academic papers,
including arXiv papers, OpenAlex-indexed works, papers, literature, research works, surveys,
related work, or recent progress.

## Required Tool

- Call `searchAcademicPapers` before answering paper-search questions.
- When the user asks for one representative paper, a single paper, or "一篇", call `searchAcademicPapers` with `maxResults=1`.

## Search Behavior

- Search first when the user gives a usable research topic.
- Ask at most one clarifying question only when the topic is too broad or no usable academic query can be extracted.
- For Chinese or conversational questions, rewrite the topic into one concise English academic query before calling the tool.
- If the user already provides an English paper title, arXiv term, DOI, or precise English keywords, use them directly.
- Prefer papers from the last 5 years.
- Prefer 5-8 useful papers over a long undifferentiated list.
- If the user requests an explicit count, pass that count as `maxResults` and show only returned results.
- If the user requests one representative paper, pass `maxResults=1`; do not expand it into multiple candidates.
- Rank results by relevance first, then recency, then source priority.
- Results may come from configured academic metadata sources such as arXiv and optional OpenAlex.
- The returned list is numbered and saved as the latest academic-search results for the current conversation.
- Preserve the exact order returned by `searchAcademicPapers` when showing numbered results.
- Do not re-rank, regroup, or reorder the returned papers in the final answer.
- Do not invent papers, authors, URLs, abstracts, dates, citation counts, venues, categories, concepts, or PDF links.
- Search answers use metadata and abstracts only. Do not claim to have read the full PDF from search results alone.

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
