# Academic Search v1.1 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a demo-ready abstract-level academic paper search assistant for main chat, using the existing Spring AI Alibaba Skills integration and arXiv provider.

**Architecture:** Keep the existing `ReactAgent -> SkillsAgentHook -> academic-search skill -> searchAcademicPapers -> AcademicSearchService -> arXiv Atom API` chain. Improve the skill instructions, tool metadata, DTO fields, arXiv parsing, 5-year filtering, de-duplication, lightweight relevance sorting, and tests without introducing sub-agents or new data sources.

**Tech Stack:** Java 21, Spring Boot 3.2, Spring AI Alibaba Agent Framework, JUnit 5, Mockito, arXiv Atom XML via JDK DOM parser.

---

## File Structure

- Modify: `src/main/resources/skills/academic-search/SKILL.md`
  - Owns Agent-facing behavior rules, result count, time window, output format, and abstract-level boundary.
- Modify: `src/main/java/org/example/dto/AcademicSearchResultDto.java`
  - Adds fields needed for demo output: authors, categories, and arXiv id.
- Modify: `src/main/java/org/example/service/AcademicSearchService.java`
  - Owns arXiv query construction, XML parsing, 5-year filtering, de-duplication, sorting, and limiting.
- Modify: `src/main/java/org/example/agent/tool/AcademicSearchTools.java`
  - Improves tool description and default result count from 5 to 8.
- Modify: `src/test/java/org/example/service/AcademicSearchServiceTest.java`
  - Adds focused unit tests for parsing, filtering, sorting, de-duplication, and limits.
- Modify: `src/test/java/org/example/agent/tool/AcademicSearchToolsTest.java`
  - Verifies the tool delegates with v1.1 defaults.
- Modify: `src/test/java/org/example/service/AcademicSearchSkillWiringTest.java`
  - Verifies classpath skill text contains v1.1 behavior constraints.
- Modify: `docs/superpowers/specs/2026-06-16-academic-search-v1-1-design.md`
  - Already created; keep staged and update only if implementation discoveries require spec clarification.

## Task 1: Skill Contract

**Files:**
- Modify: `src/main/resources/skills/academic-search/SKILL.md`
- Modify: `src/test/java/org/example/service/AcademicSearchSkillWiringTest.java`

- [ ] **Step 1: Add failing skill text test**

Append this test method to `AcademicSearchSkillWiringTest`:

```java
@Test
void academicSkillDescribesV11DemoBehavior() throws Exception {
    String text = new String(
            getClass().getClassLoader()
                    .getResourceAsStream("skills/academic-search/SKILL.md")
                    .readAllBytes(),
            java.nio.charset.StandardCharsets.UTF_8);

    assertTrue(text.contains("5-8"));
    assertTrue(text.contains("last 5 years"));
    assertTrue(text.contains("authors"));
    assertTrue(text.contains("arXiv categories"));
    assertTrue(text.contains("ask at most one clarifying question"));
    assertTrue(text.contains("Do not claim to have read the full PDF"));
}
```

- [ ] **Step 2: Run test to verify it fails**

Run:

```bash
mvn -Dtest=AcademicSearchSkillWiringTest test
```

Expected: FAIL because the current skill does not mention all v1.1 constraints.

- [ ] **Step 3: Update skill instructions**

Replace `src/main/resources/skills/academic-search/SKILL.md` with:

```markdown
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
```

- [ ] **Step 4: Run test to verify it passes**

Run:

```bash
mvn -Dtest=AcademicSearchSkillWiringTest test
```

Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add src/main/resources/skills/academic-search/SKILL.md src/test/java/org/example/service/AcademicSearchSkillWiringTest.java
git commit -m "docs: define academic search v1.1 skill contract"
```

## Task 2: DTO And arXiv XML Parsing

**Files:**
- Modify: `src/main/java/org/example/dto/AcademicSearchResultDto.java`
- Modify: `src/main/java/org/example/service/AcademicSearchService.java`
- Modify: `src/test/java/org/example/service/AcademicSearchServiceTest.java`

- [ ] **Step 1: Add failing parser test for authors, categories, and arXiv id**

Append this test method to `AcademicSearchServiceTest`:

```java
@Test
void parseArxivAtomIncludesAuthorsCategoriesAndArxivId() {
    AcademicSearchService service = new AcademicSearchService(null, null, null);

    String xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom"
                  xmlns:arxiv="http://arxiv.org/schemas/atom">
              <entry>
                <id>http://arxiv.org/abs/2601.00001v1</id>
                <title>Smart poultry monitoring</title>
                <summary>New method for farm monitoring.</summary>
                <published>2026-06-10T00:00:00Z</published>
                <updated>2026-06-11T00:00:00Z</updated>
                <author><name>Alice Zhang</name></author>
                <author><name>Bob Li</name></author>
                <category term="cs.CV" scheme="http://arxiv.org/schemas/atom"/>
                <category term="cs.AI" scheme="http://arxiv.org/schemas/atom"/>
              </entry>
            </feed>
            """;

    List<AcademicSearchResultDto> results = service.parseArxivAtom(xml);

    assertEquals(1, results.size());
    AcademicSearchResultDto result = results.get(0);
    assertEquals("2601.00001v1", result.getArxivId());
    assertEquals(List.of("Alice Zhang", "Bob Li"), result.getAuthors());
    assertEquals(List.of("cs.CV", "cs.AI"), result.getCategories());
    assertEquals("2026-06-10T00:00:00Z", result.getPublishedAt());
    assertEquals("2026-06-11T00:00:00Z", result.getUpdatedAt());
}
```

- [ ] **Step 2: Run test to verify it fails**

Run:

```bash
mvn -Dtest=AcademicSearchServiceTest#parseArxivAtomIncludesAuthorsCategoriesAndArxivId test
```

Expected: compilation FAIL because `AcademicSearchResultDto` does not have `arxivId`, `authors`, `categories`, or `updatedAt`.

- [ ] **Step 3: Add DTO fields**

Update `AcademicSearchResultDto` to:

```java
package org.yun.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
@JsonInclude(JsonInclude.Include.NON_NULL)
public class AcademicSearchResultDto {

    private String source;
    private String title;
    private String url;
    private String pdfUrl;
    private String summary;
    private String publishedAt;
    private String updatedAt;
    private String arxivId;
    private List<String> authors;
    private List<String> categories;
}
```

- [ ] **Step 4: Update parser implementation**

In `AcademicSearchService`, add imports:

```java
import java.util.LinkedHashSet;
import java.util.Set;
```

In `parseArxivAtom`, after setting `publishedAt`, set new fields:

```java
dto.setUpdatedAt(textChild(entry, "updated"));
dto.setArxivId(extractArxivId(absUrl));
dto.setAuthors(textChildren(entry, "author", "name"));
dto.setCategories(categoryTerms(entry));
```

Add these helper methods near `textChild`:

```java
private static List<String> textChildren(Element entry, String parentLocalName, String childLocalName) {
    NodeList parents = entry.getElementsByTagNameNS(ATOM_NS, parentLocalName);
    List<String> values = new ArrayList<>();
    for (int i = 0; i < parents.getLength(); i++) {
        Node parent = parents.item(i);
        if (!(parent instanceof Element parentElement)) {
            continue;
        }
        NodeList children = parentElement.getElementsByTagNameNS(ATOM_NS, childLocalName);
        if (children.getLength() == 0 || children.item(0) == null) {
            continue;
        }
        String value = collapseWs(children.item(0).getTextContent());
        if (!value.isBlank()) {
            values.add(value);
        }
    }
    return values;
}

private static List<String> categoryTerms(Element entry) {
    NodeList nodes = entry.getElementsByTagNameNS(ATOM_NS, "category");
    Set<String> values = new LinkedHashSet<>();
    for (int i = 0; i < nodes.getLength(); i++) {
        Node node = nodes.item(i);
        if (!(node instanceof Element category)) {
            continue;
        }
        String term = category.getAttribute("term");
        if (term != null && !term.isBlank()) {
            values.add(term.trim());
        }
    }
    return new ArrayList<>(values);
}

private static String extractArxivId(String absUrl) {
    if (absUrl == null || absUrl.isBlank()) {
        return "";
    }
    int index = absUrl.lastIndexOf('/');
    return index >= 0 ? absUrl.substring(index + 1) : absUrl;
}
```

- [ ] **Step 5: Run parser tests**

Run:

```bash
mvn -Dtest=AcademicSearchServiceTest test
```

Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add src/main/java/org/example/dto/AcademicSearchResultDto.java src/main/java/org/example/service/AcademicSearchService.java src/test/java/org/example/service/AcademicSearchServiceTest.java
git commit -m "feat: parse academic search metadata"
```

## Task 3: Filtering, De-duplication, Sorting, And Limit

**Files:**
- Modify: `src/main/java/org/example/service/AcademicSearchService.java`
- Modify: `src/test/java/org/example/service/AcademicSearchServiceTest.java`

- [ ] **Step 1: Add failing tests for v1.1 result shaping**

Append these tests to `AcademicSearchServiceTest`:

```java
@Test
void parseArxivAtomFiltersOldPapersAndDeduplicatesByArxivId() {
    AcademicSearchService service = new AcademicSearchService(null, null, null);

    String xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <id>http://arxiv.org/abs/2601.00001v1</id>
                <title>Smart livestock behavior recognition</title>
                <summary>Computer vision for livestock behavior.</summary>
                <published>2026-01-01T00:00:00Z</published>
              </entry>
              <entry>
                <id>http://arxiv.org/abs/2601.00001v1</id>
                <title>Smart livestock behavior recognition duplicate</title>
                <summary>Duplicate entry.</summary>
                <published>2026-01-02T00:00:00Z</published>
              </entry>
              <entry>
                <id>http://arxiv.org/abs/1901.00001v1</id>
                <title>Old livestock monitoring</title>
                <summary>Old method.</summary>
                <published>2019-01-01T00:00:00Z</published>
              </entry>
            </feed>
            """;

    List<AcademicSearchResultDto> results = service.parseArxivAtom(xml);

    assertEquals(1, results.size());
    assertEquals("2601.00001v1", results.get(0).getArxivId());
}

@Test
void shapeResultsRanksRelevantRecentPapersFirstAndCapsAtEight() {
    AcademicSearchService service = new AcademicSearchService(null, null, null);
    List<AcademicSearchResultDto> input = new java.util.ArrayList<>();
    for (int i = 0; i < 10; i++) {
        AcademicSearchResultDto dto = new AcademicSearchResultDto();
        dto.setSource("arXiv");
        dto.setArxivId("2601.0000" + i + "v1");
        dto.setTitle(i == 7 ? "Smart livestock behavior recognition" : "General monitoring paper " + i);
        dto.setSummary(i == 7 ? "Animal behavior recognition with computer vision." : "General method.");
        dto.setPublishedAt("2026-01-%02dT00:00:00Z".formatted(i + 1));
        input.add(dto);
    }

    List<AcademicSearchResultDto> results = service.shapeResults(input, "livestock behavior recognition", 8);

    assertEquals(8, results.size());
    assertEquals("2601.00007v1", results.get(0).getArxivId());
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run:

```bash
mvn -Dtest=AcademicSearchServiceTest test
```

Expected: compilation FAIL because `shapeResults` does not exist, or assertion FAIL because parser does not filter/dedupe.

- [ ] **Step 3: Add shaping constants and imports**

In `AcademicSearchService`, add imports:

```java
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashSet;
```

Add constants near existing constants:

```java
private static final int DEFAULT_DEMO_LIMIT = 8;
private static final int MAX_DEMO_LIMIT = 8;
private static final int DEFAULT_YEAR_WINDOW = 5;
```

- [ ] **Step 4: Use larger arXiv fetch window**

Change the default value:

```java
@Value("${academic-search.arxiv.max-results:20}")
private int arxivMaxResults = 20;
```

In `searchArxiv`, replace:

```java
int maxResults = Math.max(1, Math.min(limit > 0 ? limit : arxivMaxResults, arxivMaxResults));
```

with:

```java
int requestedLimit = normalizeLimit(limit);
int maxResults = Math.max(requestedLimit, Math.min(arxivMaxResults, 20));
```

Then replace:

```java
return parseArxivAtom(response.body());
```

with:

```java
return shapeResults(parseArxivAtom(response.body()), normalized, requestedLimit);
```

- [ ] **Step 5: Implement shaping helpers**

Add these methods to `AcademicSearchService`:

```java
public List<AcademicSearchResultDto> shapeResults(List<AcademicSearchResultDto> input, String query, int limit) {
    if (input == null || input.isEmpty()) {
        return List.of();
    }
    int normalizedLimit = normalizeLimit(limit);
    LocalDate cutoff = LocalDate.now(ZoneOffset.UTC).minus(DEFAULT_YEAR_WINDOW, ChronoUnit.YEARS);
    Set<String> seen = new HashSet<>();
    return input.stream()
            .filter(result -> isRecentEnough(result, cutoff))
            .filter(result -> seen.add(dedupeKey(result)))
            .sorted(Comparator
                    .comparingInt((AcademicSearchResultDto result) -> relevanceScore(result, query)).reversed()
                    .thenComparing(AcademicSearchService::publishedInstantOrMin, Comparator.reverseOrder()))
            .limit(normalizedLimit)
            .toList();
}

private static int normalizeLimit(int limit) {
    if (limit <= 0) {
        return DEFAULT_DEMO_LIMIT;
    }
    return Math.max(1, Math.min(limit, MAX_DEMO_LIMIT));
}

private static boolean isRecentEnough(AcademicSearchResultDto result, LocalDate cutoff) {
    Instant instant = publishedInstantOrMin(result);
    if (Instant.MIN.equals(instant)) {
        return true;
    }
    return !instant.atZone(ZoneOffset.UTC).toLocalDate().isBefore(cutoff);
}

private static Instant publishedInstantOrMin(AcademicSearchResultDto result) {
    if (result == null || result.getPublishedAt() == null || result.getPublishedAt().isBlank()) {
        return Instant.MIN;
    }
    try {
        return Instant.parse(result.getPublishedAt());
    } catch (Exception ignored) {
        return Instant.MIN;
    }
}

private static String dedupeKey(AcademicSearchResultDto result) {
    if (result == null) {
        return "";
    }
    if (result.getArxivId() != null && !result.getArxivId().isBlank()) {
        return "arxiv:" + result.getArxivId().trim().toLowerCase(Locale.ROOT);
    }
    if (result.getTitle() != null && !result.getTitle().isBlank()) {
        return "title:" + collapseWs(result.getTitle()).toLowerCase(Locale.ROOT);
    }
    return "url:" + String.valueOf(result.getUrl()).toLowerCase(Locale.ROOT);
}

private static int relevanceScore(AcademicSearchResultDto result, String query) {
    if (result == null || query == null || query.isBlank()) {
        return 0;
    }
    String haystack = String.join(" ",
            nullToEmpty(result.getTitle()),
            nullToEmpty(result.getSummary()),
            result.getCategories() == null ? "" : String.join(" ", result.getCategories()))
            .toLowerCase(Locale.ROOT);
    int score = 0;
    for (String token : query.toLowerCase(Locale.ROOT).split("[^\\p{IsAlphabetic}\\p{IsDigit}]+")) {
        if (token.length() < 3) {
            continue;
        }
        if (haystack.contains(token)) {
            score++;
        }
    }
    return score;
}

private static String nullToEmpty(String value) {
    return value == null ? "" : value;
}
```

- [ ] **Step 6: Shape parsed XML results**

At the end of `parseArxivAtom`, replace:

```java
return out;
```

with:

```java
return shapeResults(out, "", DEFAULT_DEMO_LIMIT);
```

- [ ] **Step 7: Run focused tests**

Run:

```bash
mvn -Dtest=AcademicSearchServiceTest test
```

Expected: PASS.

- [ ] **Step 8: Commit**

```bash
git add src/main/java/org/example/service/AcademicSearchService.java src/test/java/org/example/service/AcademicSearchServiceTest.java
git commit -m "feat: shape academic search results"
```

## Task 4: Tool Default And Description

**Files:**
- Modify: `src/main/java/org/example/agent/tool/AcademicSearchTools.java`
- Modify: `src/test/java/org/example/agent/tool/AcademicSearchToolsTest.java`

- [ ] **Step 1: Add failing delegation test with mock service**

Replace `AcademicSearchToolsTest` with:

```java
package org.yun.agent.tool;

import org.yun.service.AcademicSearchService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AcademicSearchToolsTest {

    @Test
    void delegatesToUnifiedSearchEntryPointWithDemoLimit() {
        AcademicSearchService service = mock(AcademicSearchService.class);
        when(service.search("smart livestock behavior recognition", 8)).thenReturn(List.of());
        AcademicSearchTools tools = new AcademicSearchTools(service);

        assertEquals(List.of(), tools.searchAcademicPapers("smart livestock behavior recognition"));

        verify(service).search("smart livestock behavior recognition", 8);
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run:

```bash
mvn -Dtest=AcademicSearchToolsTest test
```

Expected: FAIL because current tool delegates with limit 5.

- [ ] **Step 3: Update tool description and default**

Replace `AcademicSearchTools` with:

```java
package org.yun.agent.tool;

import org.yun.dto.AcademicSearchResultDto;
import org.yun.service.AcademicSearchService;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class AcademicSearchTools {

    private final AcademicSearchService academicSearchService;

    public AcademicSearchTools(AcademicSearchService academicSearchService) {
        this.academicSearchService = academicSearchService;
    }

    @Tool(description = """
            Search external academic papers for a research topic.
            Use this for arXiv or academic paper discovery.
            Prefer concise English academic keywords when the user asks in Chinese or conversational language.
            Returns abstract-level paper metadata for 5-8 recent, relevant papers.
            """)
    public List<AcademicSearchResultDto> searchAcademicPapers(
            @ToolParam(description = "Research topic, paper title, or concise English academic search query") String query) {
        return academicSearchService.search(query, 8);
    }
}
```

- [ ] **Step 4: Run tool tests**

Run:

```bash
mvn -Dtest=AcademicSearchToolsTest test
```

Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add src/main/java/org/example/agent/tool/AcademicSearchTools.java src/test/java/org/example/agent/tool/AcademicSearchToolsTest.java
git commit -m "feat: set academic search demo tool defaults"
```

## Task 5: Intent And Prompt Guardrails

**Files:**
- Modify: `src/test/java/org/example/intent/AcademicSearchIntentRecognitionTest.java`
- Modify: `src/test/java/org/example/service/ChatServiceTest.java`
- Modify: `src/main/java/org/example/service/ChatService.java`
- Modify: `src/main/resources/prompts/intent-recognition-prompt.txt`

- [ ] **Step 1: Add tests for survey and paper recommendation phrasing**

Append this method to `AcademicSearchIntentRecognitionTest`:

```java
@Test
void academicSurveyAndPaperRecommendationShouldRouteToAcademicSearch() throws Exception {
    IntentRecognitionService service = new IntentRecognitionService(new StubChatService(), new ObjectMapper());
    ReflectionTestUtils.setField(service, "intentPrompt", new ByteArrayResource("""
            最近对话历史：
            %s

            当前会话文档上下文：
            %s

            用户最新问题：
            %s
            """.getBytes(StandardCharsets.UTF_8)));

    IntentRecognitionResult surveyResult = service.recognize(
            "帮我找几篇行为识别方向的 survey 和 related work", List.of(), DocumentContext.empty());

    assertEquals(IntentType.ACADEMIC_SEARCH, surveyResult.getIntentType());
    assertFalse(surveyResult.isRelated());
}
```

This uses the existing stub model, so it should pass unless routing fixtures are broken.

- [ ] **Step 2: Add system prompt assertion**

Append this method to `ChatServiceTest`:

```java
@Test
void academicSearchPromptMentionsSkillAndAbstractBoundary() {
    ChatService service = new ChatService();
    IntentRecognitionResult result = new IntentRecognitionResult();
    result.setIntent("ACADEMIC_SEARCH");
    result.setRelated(false);
    result.setConfidence(0.96);
    result.normalize();

    String prompt = service.buildSystemPrompt(List.of(), result);

    assertTrue(prompt.contains("academic-search skill"));
    assertTrue(prompt.contains("searchAcademicPapers"));
    assertTrue(prompt.contains("不要编造论文信息"));
}
```

- [ ] **Step 3: Run tests**

Run:

```bash
mvn -Dtest=AcademicSearchIntentRecognitionTest,ChatServiceTest test
```

Expected: PASS. If `academicSearchPromptMentionsSkillAndAbstractBoundary` fails because the prompt does not mention `searchAcademicPapers`, continue to Step 4.

- [ ] **Step 4: Strengthen ChatService academic routing prompt**

In `ChatService.appendIntentRoutingContext`, replace the `ACADEMIC_SEARCH` branch with:

```java
case ACADEMIC_SEARCH -> systemPromptBuilder.append("当前问题识别为学术论文搜索。请通过 SkillsAgentHook 提供的 read_skill 工具读取 academic-search skill，并按该 skill 要求调用 searchAcademicPapers 论文搜索工具；默认返回 5-8 篇近 5 年内相关论文；只做摘要级阅读建议，不要编造论文信息，不要声称已阅读 PDF 全文。\n");
```

- [ ] **Step 5: Add intent prompt example if missing**

If `intent-recognition-prompt.txt` does not already contain examples with `paper`, `survey`, and `related work`, add this few-shot example after the existing academic example:

```text
Input: 帮我找几篇行为识别方向的 survey 和 related work
Output:
{"reasoning":"用户要求查找 survey 和 related work，属于外部学术论文搜索。","related":false,"intent":"ACADEMIC_SEARCH","secondaryIntents":[],"confidence":0.96,"entities":{"service":null,"alertName":null,"logTopic":null,"timeRange":null,"metricName":null,"namespace":null,"instance":null,"extra":{"query":"行为识别 survey related work"}}}
```

- [ ] **Step 6: Run tests**

Run:

```bash
mvn -Dtest=AcademicSearchIntentRecognitionTest,ChatServiceTest test
```

Expected: PASS.

- [ ] **Step 7: Commit**

```bash
git add src/test/java/org/example/intent/AcademicSearchIntentRecognitionTest.java src/test/java/org/example/service/ChatServiceTest.java src/main/java/org/example/service/ChatService.java src/main/resources/prompts/intent-recognition-prompt.txt
git commit -m "test: lock academic search routing guardrails"
```

## Task 6: Verification And Smoke Test

**Files:**
- No required code changes.
- Read: `README.md`
- Read: `src/main/resources/application.yml`

- [ ] **Step 1: Run focused academic tests**

Run:

```bash
mvn -Dtest=AcademicSearchServiceTest,AcademicSearchToolsTest,AcademicSearchSkillWiringTest,AcademicSearchIntentRecognitionTest,ChatServiceTest test
```

Expected: BUILD SUCCESS.

- [ ] **Step 2: Run full tests**

Run:

```bash
mvn test
```

Expected: BUILD SUCCESS.

- [ ] **Step 3: Start application for smoke test**

If dependencies are already available locally, run:

```bash
mvn spring-boot:run
```

Expected: application starts on `http://localhost:9900`.

If Maven needs network access and the sandbox blocks it, rerun with approved escalation for this exact command.

- [ ] **Step 4: Perform frontend smoke test**

Open:

```text
http://localhost:9900
```

In the main chat, ask:

```text
帮我找最近关于智能养殖行为识别的论文
```

Expected response:

- Uses main chat, not AIOps.
- Returns academic paper search results from arXiv.
- Uses Chinese.
- Includes 5-8 papers unless arXiv returns fewer.
- Each paper includes title, date, authors, categories, link, relevance reason, and abstract-level reading guidance.
- Ends with 2-3 papers worth reading first.
- Does not claim full PDF reading.

- [ ] **Step 5: Capture smoke test notes**

If smoke test passes, add a short note to the final implementation summary:

```text
Frontend smoke test: PASS
Prompt: 帮我找最近关于智能养殖行为识别的论文
Observed: Chinese answer with arXiv paper cards and top-reading recommendations.
```

If smoke test fails, record:

```text
Frontend smoke test: FAIL
Prompt: 帮我找最近关于智能养殖行为识别的论文
Failure: <exact failure, such as intent routed to GENERAL_CHAT, tool not called, arXiv empty, or app could not start>
```

- [ ] **Step 6: Commit verification-only docs if added**

If a verification note file is created, commit it:

```bash
git add <verification-note-file>
git commit -m "test: record academic search smoke test"
```

If no file is created, do not commit.

## Self-Review

- Spec coverage:
  - v1.1 skill behavior and output format: Task 1.
  - 5-8 results and near-5-year preference: Tasks 1, 3, and 4.
  - authors and arXiv categories: Task 2.
  - relevance, recency, de-duplication, and limiting: Task 3.
  - no sub-agent, no new source, no PDF reading: Task 1 and routing prompt in Task 5.
  - smoke test first plus backend regression: Task 6.
- Placeholder scan:
  - No `TBD`, `TODO`, or open-ended implementation placeholders remain.
- Type consistency:
  - New DTO getters/setters are Lombok-backed and referenced as `getArxivId`, `getAuthors`, `getCategories`, and `getUpdatedAt`.
  - `shapeResults(List<AcademicSearchResultDto>, String, int)` is introduced before test usage.
  - Tool limit is consistently `8`.
