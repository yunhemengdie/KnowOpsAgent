# Academic Search v1.2 OpenAlex Multi-Source Design

## Goal

Build the next small step after v1.1: keep the existing Spring AI Alibaba Skills-based academic search flow, add OpenAlex as an optional second metadata source, and return a single de-duplicated abstract-level paper list to the main chat.

The feature should make paper search feel broader than arXiv-only while staying demo-stable. It does not add PDF full-text reading, RAG import, dynamic sorting intent recognition, Semantic Scholar, or field-level merge of duplicate papers.

## Current Baseline

The current chain is:

```text
ReactAgent
 -> SkillsAgentHook
 -> academic-search skill
 -> searchAcademicPapers
 -> AcademicSearchService
 -> arXiv Atom API
```

Relevant existing classes:

- `org.yun.agent.tool.AcademicSearchTools`
- `org.yun.service.AcademicSearchService`
- `org.yun.service.academic.AcademicSearchProvider`
- `org.yun.dto.AcademicSearchResultDto`
- `src/main/resources/skills/academic-search/SKILL.md`

`AcademicSearchService` already has a provider extension point, but `search()` currently returns the first non-empty provider result. v1.2 changes this into multi-source aggregation.

## Scope

### In Scope

- Add OpenAlex as an optional `AcademicSearchProvider`.
- Configure OpenAlex using only an API key.
- Skip OpenAlex when the API key is missing.
- Fall back to arXiv when OpenAlex is disabled, missing a key, rate-limited, unauthorized, timed out, or otherwise failing.
- Aggregate arXiv and OpenAlex results.
- Do simple de-duplication by DOI, then arXiv ID, then normalized title.
- Keep final result limit at the current demo limit of up to 8.
- Keep default ranking simple: relevance first, then year/publication date, then source order.
- Extend DTO fields needed for OpenAlex metadata.
- Cover provider parsing, missing key fallback, failure fallback, aggregation, and de-duplication with tests.

### Out Of Scope

- No dynamic sorting intent detection.
- No Semantic Scholar, Crossref, or OpenAlex-only advanced filters.
- No duplicate field fusion. If two sources return the same paper, keep the first accepted record.
- No PDF download or full-text reading.
- No import into RAG or conversation documents.
- No citation-based answer claims unless the returned field is explicitly present and used carefully.

## Configuration

Add OpenAlex configuration:

```yaml
academic-search:
  openalex:
    enabled: true
    api-key: ${OPENALEX_API_KEY:}
    base-url: https://api.openalex.org
    max-results: 20
```

Behavior:

- `enabled=false`: do not create or use OpenAlex requests.
- `enabled=true` and `api-key` blank: skip OpenAlex and log one warning-level message or a low-noise provider warning.
- `enabled=true` and `api-key` present: call OpenAlex.
- OpenAlex `401`, `403`, `429`, `5xx`, timeout, malformed JSON, or network exceptions return an empty list and do not fail the whole academic search.

The application must still start and academic search must still work with arXiv when no OpenAlex key is configured.

## Data Model

Extend `AcademicSearchResultDto` with fields that OpenAlex can provide:

```java
private String doi;
private Integer year;
private String venue;
private String sourceId;
private Integer citationCount;
private List<String> concepts;
```

Field meaning:

- `doi`: normalized DOI string when available.
- `year`: publication year when available.
- `venue`: journal, conference, repository, or host venue display name.
- `sourceId`: source-specific ID, such as an OpenAlex work ID.
- `citationCount`: OpenAlex cited-by count, used only as metadata for future work, not as v1.2 ranking driver.
- `concepts`: OpenAlex concepts or topics, used for relevance scoring alongside categories.

Existing fields remain valid:

- `source`
- `title`
- `url`
- `pdfUrl`
- `summary`
- `publishedAt`
- `updatedAt`
- `arxivId`
- `authors`
- `categories`

## Provider Design

### arXiv Provider

Keep current arXiv behavior as the stable baseline. It should still parse Atom XML, extract arXiv IDs, authors, categories, summaries, dates, links, and apply XML hardening.

If arXiv stays inside `AcademicSearchService` for v1.2, it can be wrapped later. If the implementation is clean enough, introduce `ArxivAcademicSearchProvider` so both sources use the same provider interface.

### OpenAlex Provider

Add:

```text
org.yun.service.academic.OpenAlexAcademicSearchProvider
```

Responsibilities:

- Check `academic-search.openalex.enabled`.
- Check `academic-search.openalex.api-key`.
- Build an OpenAlex Works API request.
- Parse JSON response into `AcademicSearchResultDto`.
- Return `List.of()` on any provider-local failure.

Request shape:

```text
GET /works?search=<query>&per-page=<maxResults>&api_key=<apiKey>
```

Optional filter:

```text
filter=from_publication_date:<current-year-minus-5>-01-01
```

This filter is acceptable if it does not make results too sparse. The local 5-year shaping step remains the final enforcement point.

Mapping:

- `source`: `OpenAlex`
- `sourceId`: OpenAlex work ID
- `title`: `display_name`
- `url`: `primary_location.landing_page_url`, else `doi`, else OpenAlex ID
- `doi`: `doi`
- `summary`: reconstructed abstract from `abstract_inverted_index` when available
- `publishedAt`: publication date
- `year`: publication year
- `authors`: `authorships[].author.display_name`
- `venue`: `primary_location.source.display_name`
- `concepts`: top concepts/topics from OpenAlex metadata
- `citationCount`: `cited_by_count`

## Aggregation And De-Duplication

Change `AcademicSearchService.search(query, limit)` from first-non-empty provider behavior to aggregation:

```text
results = []
for provider in providers:
  try:
    results += provider.search(query, fetchLimit)
  catch:
    warn and continue
if providers are absent:
  results += searchArxiv(query, fetchLimit)
return shapeResults(results, query, requestedLimit)
```

Provider order:

```text
arXiv first, OpenAlex second
```

Simple de-duplication keys:

1. DOI
2. arXiv ID
3. normalized title

Duplicate behavior:

- Keep the first accepted result.
- Do not merge fields in v1.2.
- Because arXiv is first, arXiv wins when the same paper appears in both arXiv and OpenAlex.

Normalize titles by lowercasing, collapsing whitespace, removing repeated punctuation noise, and trimming.

Normalize DOI by lowercasing and removing URL prefixes:

```text
https://doi.org/10.xxxx/foo -> 10.xxxx/foo
doi:10.xxxx/foo -> 10.xxxx/foo
```

## Ranking

Do not add user sorting intent recognition in v1.2.

Use one default ranking:

```text
relevance score > publication date/year > source order
```

Relevance score should consider:

- title
- summary
- categories
- concepts
- venue

Publication date fallback:

- Prefer `publishedAt`.
- If missing, use `year` as `YYYY-01-01`.
- If both are missing, treat as oldest.

Source order:

- arXiv before OpenAlex when relevance and date are equal.

## Skill Behavior

Update `academic-search/SKILL.md` from arXiv-specific wording to multi-source wording:

- Say v1.2 searches configured academic metadata sources.
- Mention arXiv and optional OpenAlex.
- Keep the no-fabrication and no-PDF-full-read boundaries.
- Output `source`, authors, date/year, link, and categories/concepts when available.

The skill should not expose provider internals unless useful to the user. The answer can say a paper came from arXiv or OpenAlex because `source` is part of the result.

## Error Handling

Provider failures must not fail the whole skill call:

- arXiv failure returns empty arXiv results.
- OpenAlex disabled/missing key/failure returns empty OpenAlex results.
- Aggregation continues with remaining providers.

If all providers return empty:

- Tool returns an empty list.
- The agent answers that results are sparse or unavailable and suggests a refined query.

Do not return raw exception messages as normal paper-search content.

## Testing Plan

Add or update focused tests:

- OpenAlex provider skips when enabled but API key is blank.
- OpenAlex provider returns empty list on `401`, `403`, `429`, `5xx`, timeout, and malformed JSON.
- OpenAlex JSON parser maps title, DOI, year, venue, authors, concepts, citation count, URL, and abstract.
- Aggregation includes both arXiv and OpenAlex results.
- De-duplication removes duplicate DOI, arXiv ID, and normalized title.
- arXiv-only fallback still works when OpenAlex is skipped.
- Result limit remains capped at 8.
- Skill text describes multi-source abstract-level behavior.

Run only the project-appropriate verification command for this repository. If repository instructions prohibit a test command, follow those instructions and use targeted compile or static checks instead.

## Rollout

1. Add DTO fields and tests.
2. Add OpenAlex provider and parser tests.
3. Change `AcademicSearchService.search()` to aggregate providers.
4. Extend de-duplication keys to DOI, arXiv ID, and normalized title.
5. Update configuration examples.
6. Update skill wording.
7. Verify arXiv-only behavior without `OPENALEX_API_KEY`.
8. Verify multi-source behavior with `OPENALEX_API_KEY` when available.

## Acceptance Criteria

- With no `OPENALEX_API_KEY`, academic search still returns arXiv results.
- With a valid `OPENALEX_API_KEY`, academic search queries both arXiv and OpenAlex.
- OpenAlex failures do not break arXiv answers.
- Duplicate papers are removed by DOI, arXiv ID, or normalized title.
- Returned answers remain abstract-level and do not claim full PDF reading.
- The main chat skill path remains unchanged from the user's point of view.
