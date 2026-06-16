---
name: academic-search
description: Search external academic papers for a research topic and provide abstract-level reading guidance.
---

# Academic Search

Use this skill when the user asks to find, search, recommend, compare, or survey academic papers,
including arXiv papers, papers, literature, research works, surveys, related work, or recent progress.

## Required Tool

Call `searchAcademicPapers` before answering paper-search questions.

## Search Behavior

- Search first when the user gives a usable research topic.
- Ask at most one clarifying question only when the topic is too broad or no usable academic query can be extracted.
- For Chinese or conversational questions, rewrite the topic into one concise English academic query before calling the tool.
- If the user already provides an English paper title, arXiv term, or precise English keywords, use them directly.
- Prefer papers from the last 5 years.
- Prefer 5-8 useful papers over a long undifferentiated list.
- Rank results by relevance first, then recency, then abstract readability.
- Do not invent papers, authors, URLs, abstracts, dates, citation counts, venues, categories, or PDF links.
- V1.1 uses metadata and abstracts only. Do not claim to have read the full PDF.

## Answer Format

Respond in the user's language. For each useful paper, include:

1. Title
2. Source and date if available
3. Authors if available
4. arXiv categories if available
5. Link
6. Why it is relevant
7. One-sentence abstract-level reading guidance
8. One follow-up question the user can ask about this paper or topic

End with a short note naming the top 2-3 papers worth reading first and why.
If results are sparse, say so and suggest how to broaden or refine the query.
