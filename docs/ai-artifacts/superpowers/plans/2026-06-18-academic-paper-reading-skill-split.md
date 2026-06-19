# Academic Paper Reading Skill Split Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Split the current `academic-search` skill into search-only and paper-reading skills while keeping the stable numbered-result reading path and requiring user confirmation for title/reference-based reading.

**Architecture:** Keep the existing Java tool surface for the first iteration: `AcademicSearchTools` still owns both `searchAcademicPapers` and `readAcademicPaperFromLastSearch`. Move orchestration policy into skills and `ChatService` routing: `academic-search` handles discovery and numbered result display; `academic-paper-reading` handles reading intent, uses the latest numbered results only after explicit user selection, and requires candidate confirmation for non-numbered paper references.

**Tech Stack:** Java 21, Spring Boot 3.2, Spring AI Alibaba Skills, JUnit 5, Mockito, Maven.

---

## Repository Instruction Note

`KnowOpsAgent/AGENTS.md` says not to run full `mvn test`. This plan uses focused tests only, matching the current academic-search work pattern.

Focused verification command:

```bash
mvn "-Dtest=AcademicSearchSkillWiringTest,AcademicPaperReadingSkillWiringTest,ChatServiceTest,AcademicSearchToolsTest" test
```

Expected: `BUILD SUCCESS`.

Compile verification:

```bash
mvn -DskipTests test-compile
```

Expected: `BUILD SUCCESS`.

Do not run full `mvn test` unless repository instructions change or the user explicitly asks for it.

---

## Confirmed Product Decisions

- The model should decide the reading strategy from the user's natural language.
- Java should not add a title/DOI/arXiv fuzzy matcher in this iteration.
- `readAcademicPaperFromLastSearch(N)` remains the only full-reading tool entry point.
- If the user explicitly says "第 N 篇", "paper N", or equivalent numbered selection, the agent may directly call `readAcademicPaperFromLastSearch(N)`.
- If the user asks to read a paper by title, DOI, arXiv ID, URL, PDF URL, keyword, or natural-language description, the agent must not automatically call `readAcademicPaperFromLastSearch`.
- For non-numbered references, the agent must first show numbered candidate papers and ask the user to confirm the one-based index.
- Only when `readAcademicPaperFromLastSearch` returns `fullTextRead=true` may the agent claim full-text reading.
- `ABSTRACT_ONLY` means answer only from metadata and abstract-level evidence.
- `FAILED` with `retryable=true` means tell the user MinerU parsing failed and the reading can be retried.

---

## File Structure

- Modify: `src/main/resources/skills/academic-search/SKILL.md`
  - Make the skill search-only.
  - Keep multi-source search, ranking, numbering, and metadata-only boundaries.
  - Remove the full-reading section and direct `readAcademicPaperFromLastSearch` instructions.
- Create: `src/main/resources/skills/academic-paper-reading/SKILL.md`
  - Defines reading triggers, numbered-selection behavior, candidate-confirmation behavior, and full-text boundary rules.
- Modify: `skills/skills/academic-search/SKILL.md`
  - Keep the mirrored search skill in sync if this runtime skill path is still used.
- Create: `skills/skills/academic-paper-reading/SKILL.md`
  - Keep the mirrored reading skill in sync if this runtime skill path is still used.
- Modify: `src/main/java/org/yun/service/ChatService.java`
  - Route paper search to `academic-search`.
  - Route paper reading/deep-reading to `academic-paper-reading`.
  - Register the existing `AcademicSearchTools` callbacks under both skill groups.
- Modify: `src/test/java/org/yun/service/AcademicSearchSkillWiringTest.java`
  - Assert `academic-search` exists and is search-only.
- Create: `src/test/java/org/yun/service/AcademicPaperReadingSkillWiringTest.java`
  - Assert `academic-paper-reading` exists and encodes confirmation and full-text boundaries.
- Modify: `src/test/java/org/yun/service/ChatServiceTest.java`
  - Assert the hook exposes both skills.
  - Assert the academic prompt routes reading to `academic-paper-reading`.
- Optional modify: `src/test/java/org/yun/agent/tool/AcademicSearchToolsTest.java`
  - Only change if implementation updates the tool description. Current tool behavior can remain unchanged.

---

## Task 1: Lock Search Skill As Search-Only

**Files:**
- Modify: `src/test/java/org/yun/service/AcademicSearchSkillWiringTest.java`
- Modify: `src/main/resources/skills/academic-search/SKILL.md`
- Modify: `skills/skills/academic-search/SKILL.md`

- [ ] **Step 1: Update the failing search-skill test**

Replace `academicSkillDescribesV12MultiSourceBehavior` in `src/test/java/org/yun/service/AcademicSearchSkillWiringTest.java` with:

```java
@Test
void academicSearchSkillDescribesSearchOnlyMultiSourceBehavior() throws Exception {
    try (InputStream inputStream = getClass().getClassLoader()
            .getResourceAsStream("skills/academic-search/SKILL.md")) {
        assertNotNull(inputStream);
        String text = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);

        assertTrue(text.contains("searchAcademicPapers"));
        assertTrue(text.contains("5-8"));
        assertTrue(text.contains("last 5 years"));
        assertTrue(text.contains("relevance first, then recency, then source priority"));
        assertTrue(text.contains("Authors if available"));
        assertTrue(text.toLowerCase(Locale.ROOT).contains("categories or concepts"));
        assertTrue(text.contains("configured academic metadata sources"));
        assertTrue(text.contains("arXiv"));
        assertTrue(text.contains("OpenAlex"));
        assertTrue(text.toLowerCase(Locale.ROOT).contains("ask at most one clarifying question"));
        assertTrue(text.contains("Do not claim to have read the full PDF"));
        assertTrue(text.contains("numbered"));

        assertFalse(text.contains("readAcademicPaperFromLastSearch"));
        assertFalse(text.contains("Full-reading"));
        assertFalse(text.contains("MinerU"));
        assertFalse(text.contains("fullTextRead=true"));
    }
}
```

Add this static import if missing:

```java
import static org.junit.jupiter.api.Assertions.assertFalse;
```

- [ ] **Step 2: Run the focused test and verify it fails**

Run:

```bash
mvn "-Dtest=AcademicSearchSkillWiringTest" test
```

Expected: FAIL because `academic-search/SKILL.md` still mentions `readAcademicPaperFromLastSearch`, `Full-reading`, `MinerU`, or `fullTextRead=true`.

- [ ] **Step 3: Replace the classpath search skill**

Replace `src/main/resources/skills/academic-search/SKILL.md` with:

```markdown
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

## Search Behavior

- Search first when the user gives a usable research topic.
- Ask at most one clarifying question only when the topic is too broad or no usable academic query can be extracted.
- For Chinese or conversational questions, rewrite the topic into one concise English academic query before calling the tool.
- If the user already provides an English paper title, arXiv term, DOI, or precise English keywords, use them directly.
- Prefer papers from the last 5 years.
- Prefer 5-8 useful papers over a long undifferentiated list.
- Rank results by relevance first, then recency, then source priority.
- Results may come from configured academic metadata sources such as arXiv and optional OpenAlex.
- The returned list is numbered and saved as the latest academic-search results for the current conversation.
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
```

- [ ] **Step 4: Replace the mirrored search skill**

Replace `skills/skills/academic-search/SKILL.md` with the exact same content from Step 3.

- [ ] **Step 5: Run the search-skill test**

Run:

```bash
mvn "-Dtest=AcademicSearchSkillWiringTest" test
```

Expected: PASS.

---

## Task 2: Add Paper-Reading Skill With Confirmation Policy

**Files:**
- Create: `src/test/java/org/yun/service/AcademicPaperReadingSkillWiringTest.java`
- Create: `src/main/resources/skills/academic-paper-reading/SKILL.md`
- Create: `skills/skills/academic-paper-reading/SKILL.md`

- [ ] **Step 1: Write the failing reading-skill wiring test**

Create `src/test/java/org/yun/service/AcademicPaperReadingSkillWiringTest.java`:

```java
package org.yun.service;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcademicPaperReadingSkillWiringTest {

    @Test
    void academicPaperReadingSkillMarkdownExistsOnClasspath() {
        assertNotNull(getClass().getClassLoader()
                .getResource("skills/academic-paper-reading/SKILL.md"));
    }

    @Test
    void academicPaperReadingSkillDescribesNumberedSelectionAndConfirmationBoundaries() throws Exception {
        try (InputStream inputStream = getClass().getClassLoader()
                .getResourceAsStream("skills/academic-paper-reading/SKILL.md")) {
            assertNotNull(inputStream);
            String text = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);

            assertTrue(text.contains("readAcademicPaperFromLastSearch"));
            assertTrue(text.contains("one-based"));
            assertTrue(text.contains("latest academic-search results"));
            assertTrue(text.contains("searchAcademicPapers"));
            assertTrue(text.contains("Always show numbered candidates"));
            assertTrue(text.contains("Do not automatically call `readAcademicPaperFromLastSearch`"));
            assertTrue(text.contains("Only call `readAcademicPaperFromLastSearch` when the user explicitly selects"));
            assertTrue(text.contains("fullTextRead=true"));
            assertTrue(text.contains("ABSTRACT_ONLY"));
            assertTrue(text.contains("FAILED"));
            assertTrue(text.contains("retryable=true"));
            assertTrue(text.contains("MinerU"));
            assertTrue(text.contains("OpenAlex"));
            assertTrue(text.contains("open-access PDF"));
        }
    }
}
```

- [ ] **Step 2: Run the new test and verify it fails**

Run:

```bash
mvn "-Dtest=AcademicPaperReadingSkillWiringTest" test
```

Expected: FAIL because `skills/academic-paper-reading/SKILL.md` does not exist yet.

- [ ] **Step 3: Create the classpath reading skill**

Create `src/main/resources/skills/academic-paper-reading/SKILL.md`:

```markdown
---
name: academic-paper-reading
description: Read or deep-read a user-confirmed paper from the latest academic-search results.
---

# Academic Paper Reading

Use this skill when the user asks to read, deep-read, 精读, analyze, summarize in depth, or explain a specific academic paper.

This skill may use both `searchAcademicPapers` and `readAcademicPaperFromLastSearch`, but the tools have different roles:

- `searchAcademicPapers` finds and saves numbered candidate papers.
- `readAcademicPaperFromLastSearch` reads one user-confirmed paper from the latest academic-search results.

## Numbered Selection

- If the user explicitly selects a numbered paper from the latest academic-search results, call `readAcademicPaperFromLastSearch`.
- `readAcademicPaperFromLastSearch` uses one-based numbering: 1 means the first paper shown to the user.
- The index must refer to the latest academic-search results in the current conversation.

## Title, DOI, arXiv ID, URL, or Natural-Language Reference

- If the user asks to read a paper by title, DOI, arXiv ID, URL, PDF URL, keyword, or natural-language description, do not assume which paper they mean.
- If the latest academic-search results already contain plausible candidates, show the relevant numbered candidates and ask the user to confirm the one-based index.
- If there are no latest results, or the latest results do not contain plausible candidates, call `searchAcademicPapers` with the user's reference.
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

## Answer Behavior

- Respond in the user's language.
- When asking for confirmation, present concise numbered candidates with title, source, year or date, and link if available.
- When full text is ready, produce a structured reading card based on the tool result and available evidence.
- When only abstract-level evidence is available, label the answer as abstract-level and avoid paper-internal claims that require full text.
```

- [ ] **Step 4: Create the mirrored reading skill**

Create `skills/skills/academic-paper-reading/SKILL.md` with the exact same content from Step 3.

- [ ] **Step 5: Run the reading-skill test**

Run:

```bash
mvn "-Dtest=AcademicPaperReadingSkillWiringTest" test
```

Expected: PASS.

---

## Task 3: Route Search And Reading Skills In ChatService

**Files:**
- Modify: `src/test/java/org/yun/service/ChatServiceTest.java`
- Modify: `src/main/java/org/yun/service/ChatService.java`

- [ ] **Step 1: Update the skills-hook test to require both skills**

In `src/test/java/org/yun/service/ChatServiceTest.java`, update `buildsAcademicSearchSkillsHookForMainChat`:

```java
@Test
void buildsAcademicSearchAndReadingSkillsHookForMainChat() {
    ChatService service = new ChatService();
    ReflectionTestUtils.setField(service, "academicSearchTools",
            new AcademicSearchTools(new AcademicSearchService()));
    ReflectionTestUtils.setField(service, "skillsClasspathPath", "skills");

    var hook = service.buildSkillsHook();

    assertNotNull(hook);
    assertTrue(hook.hasSkill("academic-search"));
    assertTrue(hook.hasSkill("academic-paper-reading"));
    assertTrue(hook.getTools().stream()
            .anyMatch(tool -> "read_skill".equals(tool.getToolDefinition().name())));
}
```

- [ ] **Step 2: Update the academic prompt test**

Replace `academicSearchPromptMentionsSkillAndAbstractBoundary` with:

```java
@Test
void academicPromptRoutesSearchAndReadingToSeparateSkills() {
    ChatService service = new ChatService();
    IntentRecognitionResult result = new IntentRecognitionResult();
    result.setReasoning("用户请求论文检索或论文精读。");
    result.setRelated(false);
    result.setIntent(IntentType.ACADEMIC_SEARCH.name());
    result.setSecondaryIntents(List.of());
    result.setConfidence(0.96);
    result.normalize();

    String prompt = service.buildSystemPrompt(List.of(), result);

    assertTrue(prompt.contains("academic-search skill"));
    assertTrue(prompt.contains("academic-paper-reading skill"));
    assertTrue(prompt.contains("searchAcademicPapers"));
    assertTrue(prompt.contains("readAcademicPaperFromLastSearch"));
    assertTrue(prompt.contains("精读第 N 篇"));
    assertTrue(prompt.contains("必须先展示候选编号让用户确认"));
    assertTrue(prompt.contains("不要自动调用 readAcademicPaperFromLastSearch"));
    assertTrue(prompt.contains("OpenAlex 明确提供的开放 PDF"));
    assertTrue(prompt.contains("不要编造论文信息"));
    assertTrue(prompt.contains("只有工具返回 fullTextRead=true"));
}
```

- [ ] **Step 3: Run the ChatService test and verify it fails**

Run:

```bash
mvn "-Dtest=ChatServiceTest" test
```

Expected: FAIL because `buildSkillsHook` only exposes `academic-search`, and the prompt still routes reading through `academic-search`.

- [ ] **Step 4: Register existing academic tools under both skill groups**

In `src/main/java/org/yun/service/ChatService.java`, change the grouped tools block in `buildSkillsHook(String conversationId)` from:

```java
Map<String, List<org.springframework.ai.tool.ToolCallback>> groupedTools = new LinkedHashMap<>();
groupedTools.put("academic-search", Arrays.asList(academicToolCallbacks));
```

to:

```java
Map<String, List<org.springframework.ai.tool.ToolCallback>> groupedTools = new LinkedHashMap<>();
List<org.springframework.ai.tool.ToolCallback> academicCallbacks = Arrays.asList(academicToolCallbacks);
groupedTools.put("academic-search", academicCallbacks);
groupedTools.put("academic-paper-reading", academicCallbacks);
```

- [ ] **Step 5: Update the academic intent routing prompt**

In `src/main/java/org/yun/service/ChatService.java`, replace the `case ACADEMIC_SEARCH` text with:

```java
case ACADEMIC_SEARCH -> systemPromptBuilder.append("""
        当前问题识别为学术论文相关请求。
        如果用户是在查找、推荐、比较、survey 或检索论文，请通过 SkillsAgentHook/read_skill 读取 academic-search skill，按 skill 说明调用 searchAcademicPapers。
        如果用户是在阅读、精读、deep-read、分析某一篇论文，或要求“精读第 N 篇”，请读取 academic-paper-reading skill，并按该 skill 决定是否先搜索、展示候选或调用 readAcademicPaperFromLastSearch。
        默认检索 5-8 篇、最多 8 篇、优先近 5 年的相关论文；如果用户指定数量、年份或方向，以用户要求为准。
        对搜索结果的回答只能基于 searchAcademicPapers 返回的标题、作者、年份、链接和摘要级信息给出摘要级指导；不要编造论文信息，不要声称已阅读 PDF 全文。
        如果用户明确选择“第 N 篇”，可以通过 academic-paper-reading skill 调用 readAcademicPaperFromLastSearch；arXiv PDF 和 OpenAlex 明确提供的开放 PDF 可进入 MinerU 全文精读，只有工具返回 fullTextRead=true 时才可声称基于全文精读。
        如果用户通过标题、DOI、arXiv ID、URL、PDF URL、关键词或自然语言描述要求精读某篇论文，必须先展示候选编号让用户确认；不要自动调用 readAcademicPaperFromLastSearch。
        """);
```

- [ ] **Step 6: Run ChatService tests**

Run:

```bash
mvn "-Dtest=ChatServiceTest" test
```

Expected: PASS.

---

## Task 4: Run Focused Regression

**Files:**
- No code changes.

- [ ] **Step 1: Run focused skill and prompt tests**

Run:

```bash
mvn "-Dtest=AcademicSearchSkillWiringTest,AcademicPaperReadingSkillWiringTest,ChatServiceTest,AcademicSearchToolsTest" test
```

Expected: `BUILD SUCCESS`.

- [ ] **Step 2: Run compile verification**

Run:

```bash
mvn -DskipTests test-compile
```

Expected: `BUILD SUCCESS`.

- [ ] **Step 3: Record verification**

In the implementation final response, report:

```text
mvn "-Dtest=AcademicSearchSkillWiringTest,AcademicPaperReadingSkillWiringTest,ChatServiceTest,AcademicSearchToolsTest" test
BUILD SUCCESS

mvn -DskipTests test-compile
BUILD SUCCESS
```

If either command fails, include the failing test name, the exact error summary, and do not claim completion.

---

## Task 5: Manual Behavior Checks

**Files:**
- No code changes unless a check exposes a bug.

- [ ] **Step 1: Numbered result reading scenario**

Use this scenario for manual review of prompts and skill wording:

```text
User: 搜索智能养殖行为识别最近论文
Agent: calls searchAcademicPapers and shows numbered candidates
User: 精读第 2 篇
Agent: reads academic-paper-reading skill and calls readAcademicPaperFromLastSearch(2)
```

Expected: The final answer only claims full-text reading if the tool result contains `fullTextRead=true`.

- [ ] **Step 2: Title/reference reading scenario**

Use this scenario for manual review of prompts and skill wording:

```text
User: 精读 Attention Is All You Need
Agent: reads academic-paper-reading skill
Agent: calls searchAcademicPapers("Attention Is All You Need")
Agent: shows numbered candidates and asks the user to choose
Agent: does not call readAcademicPaperFromLastSearch until the user replies with a number
```

Expected: No automatic deep reading occurs after the title search.

- [ ] **Step 3: Ambiguous natural-language reading scenario**

Use this scenario for manual review of prompts and skill wording:

```text
User: 精读刚才那篇关于 livestock behavior recognition 的论文
Agent: checks latest academic-search candidates through conversation context
Agent: shows plausible numbered candidates and asks the user to confirm
Agent: does not call readAcademicPaperFromLastSearch until the user replies with a number
```

Expected: Candidate confirmation is required because the user did not provide a numbered selection.

---

## Self-Review

- Spec coverage: The plan covers search skill cleanup, new reading skill, confirmation-first policy, `ChatService` routing, tool grouping, focused tests, and manual behavior checks.
- Placeholder scan: No `TBD`, `TODO`, or unspecified implementation steps remain.
- Scope check: Java tool splitting, new intent type, title similarity matching, and `readAcademicPaperByReference` are intentionally out of scope for this iteration.
- Type consistency: Existing classes and methods are used: `ChatService`, `AcademicSearchTools`, `searchAcademicPapers`, `readAcademicPaperFromLastSearch`, `AcademicSearchSkillWiringTest`, `ChatServiceTest`.
