# Academic Research Multi-Agent Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build an independent `/api/academic_research` multi-agent MVP for multi-paper academic research workflows.

**Architecture:** Add a new `AcademicResearchService` that mirrors the existing `AiOpsService` supervisor pattern, but loads each sub-agent prompt from Markdown resources. Keep tool boundaries strict: search agent gets search tools only, reading agent gets reading tools only, synthesis and critic get no tools.

**Tech Stack:** Java 21, Spring Boot 3.2, Spring AI Alibaba `ReactAgent` and `SupervisorAgent`, JUnit 5, Mockito, Markdown prompt resources.

---

## File Structure

Create:

- `src/main/java/org/yun/dto/AcademicResearchRequest.java` - request DTO for the independent research API.
- `src/main/java/org/yun/dto/AcademicResearchResponse.java` - response DTO with status, message, candidate count, read indexes, and warnings.
- `src/main/java/org/yun/service/AcademicResearchPromptLoader.java` - small resource loader for Markdown agent prompts.
- `src/main/java/org/yun/service/AcademicResearchService.java` - supervisor orchestration, sub-agent construction, task prompt creation, and final response extraction.
- `src/main/java/org/yun/controller/AcademicResearchController.java` - `/api/academic_research` endpoint.
- `src/main/resources/prompts/academic-research/agents/research-planner.md`
- `src/main/resources/prompts/academic-research/agents/paper-search.md`
- `src/main/resources/prompts/academic-research/agents/paper-reading.md`
- `src/main/resources/prompts/academic-research/agents/synthesis.md`
- `src/main/resources/prompts/academic-research/agents/critic.md`
- `src/test/java/org/yun/service/AcademicResearchPromptLoaderTest.java`
- `src/test/java/org/yun/service/AcademicResearchServiceTest.java`
- `src/test/java/org/yun/controller/AcademicResearchControllerTest.java`

Do not modify in this MVP:

- `src/main/java/org/yun/service/ChatService.java`
- `src/main/resources/skills/academic-search/SKILL.md`
- `src/main/resources/skills/academic-paper-reading/SKILL.md`
- `skills/skills/academic-search/SKILL.md`
- `skills/skills/academic-paper-reading/SKILL.md`

The future `academic-research-workflow` skill wrapper is intentionally outside this plan.

---

### Task 1: Add Academic Research DTOs

**Files:**

- Create: `src/main/java/org/yun/dto/AcademicResearchRequest.java`
- Create: `src/main/java/org/yun/dto/AcademicResearchResponse.java`
- Test: `src/test/java/org/yun/service/AcademicResearchServiceTest.java`

- [ ] **Step 1: Write failing DTO/default behavior tests**

Create `src/test/java/org/yun/service/AcademicResearchServiceTest.java` with this initial content:

```java
package org.yun.service;

import org.junit.jupiter.api.Test;
import org.yun.dto.AcademicResearchRequest;
import org.yun.dto.AcademicResearchResponse;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcademicResearchServiceTest {

    @Test
    void academicResearchRequestCapsMaxPapersAtEight() {
        AcademicResearchRequest request = new AcademicResearchRequest();
        request.setConversationId("conversation-1");
        request.setMessage("帮我做 related work");
        request.setMaxPapers(20);

        assertEquals(8, request.normalizedMaxPapers());
    }

    @Test
    void academicResearchRequestDefaultsMaxPapersToEight() {
        AcademicResearchRequest request = new AcademicResearchRequest();

        assertEquals(8, request.normalizedMaxPapers());
    }

    @Test
    void academicResearchResponseBuildsConfirmationResponse() {
        AcademicResearchResponse response = AcademicResearchResponse.needsConfirmation(
                "conversation-1",
                "请确认要精读哪些编号",
                8,
                List.of("未精读任何论文")
        );

        assertEquals(AcademicResearchResponse.Status.NEEDS_CONFIRMATION, response.getStatus());
        assertEquals("conversation-1", response.getConversationId());
        assertEquals(8, response.getCandidateCount());
        assertTrue(response.getReadPaperIndexes().isEmpty());
        assertEquals(List.of("未精读任何论文"), response.getWarnings());
    }
}
```

- [ ] **Step 2: Run the focused failing test**

Run:

```bash
mvn "-Dtest=AcademicResearchServiceTest" test
```

Expected result: compilation fails because `AcademicResearchRequest` and `AcademicResearchResponse` do not exist.

- [ ] **Step 3: Add `AcademicResearchRequest`**

Create `src/main/java/org/yun/dto/AcademicResearchRequest.java`:

```java
package org.yun.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class AcademicResearchRequest {

    @JsonAlias({"ConversationId", "conversation_id", "sessionId"})
    private String conversationId;

    @JsonAlias({"question", "Question", "user_request"})
    private String message;

    private Integer maxPapers;

    private List<Integer> confirmedPaperIndexes = new ArrayList<>();

    private OutputType outputType;

    public int normalizedMaxPapers() {
        if (maxPapers == null || maxPapers < 1) {
            return 8;
        }
        return Math.min(maxPapers, 8);
    }

    public List<Integer> normalizedConfirmedPaperIndexes() {
        if (confirmedPaperIndexes == null || confirmedPaperIndexes.isEmpty()) {
            return List.of();
        }
        return confirmedPaperIndexes.stream()
                .filter(index -> index != null && index > 0)
                .distinct()
                .toList();
    }

    public enum OutputType {
        RELATED_WORK,
        METHOD_TABLE,
        EVIDENCE_TABLE,
        SURVEY_OUTLINE
    }
}
```

- [ ] **Step 4: Add `AcademicResearchResponse`**

Create `src/main/java/org/yun/dto/AcademicResearchResponse.java`:

```java
package org.yun.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class AcademicResearchResponse {

    private Status status;
    private String conversationId;
    private String message;
    private int candidateCount;
    private List<Integer> readPaperIndexes = new ArrayList<>();
    private List<String> warnings = new ArrayList<>();

    public static AcademicResearchResponse needsConfirmation(String conversationId,
                                                             String message,
                                                             int candidateCount,
                                                             List<String> warnings) {
        AcademicResearchResponse response = new AcademicResearchResponse();
        response.setStatus(Status.NEEDS_CONFIRMATION);
        response.setConversationId(conversationId);
        response.setMessage(message);
        response.setCandidateCount(candidateCount);
        response.setWarnings(safeList(warnings));
        return response;
    }

    public static AcademicResearchResponse completed(String conversationId,
                                                     String message,
                                                     int candidateCount,
                                                     List<Integer> readPaperIndexes,
                                                     List<String> warnings) {
        AcademicResearchResponse response = new AcademicResearchResponse();
        response.setStatus(Status.COMPLETED);
        response.setConversationId(conversationId);
        response.setMessage(message);
        response.setCandidateCount(candidateCount);
        response.setReadPaperIndexes(safeList(readPaperIndexes));
        response.setWarnings(safeList(warnings));
        return response;
    }

    public static AcademicResearchResponse failed(String conversationId, String message, List<String> warnings) {
        AcademicResearchResponse response = new AcademicResearchResponse();
        response.setStatus(Status.FAILED);
        response.setConversationId(conversationId);
        response.setMessage(message);
        response.setWarnings(safeList(warnings));
        return response;
    }

    private static <T> List<T> safeList(List<T> values) {
        return values == null ? List.of() : List.copyOf(values);
    }

    public enum Status {
        NEEDS_CONFIRMATION,
        COMPLETED,
        FAILED
    }
}
```

- [ ] **Step 5: Run the focused test**

Run:

```bash
mvn "-Dtest=AcademicResearchServiceTest" test
```

Expected result: `BUILD SUCCESS`.

- [ ] **Step 6: Commit DTOs**

Run:

```bash
git add src/main/java/org/yun/dto/AcademicResearchRequest.java src/main/java/org/yun/dto/AcademicResearchResponse.java src/test/java/org/yun/service/AcademicResearchServiceTest.java
git commit -m "feat: add academic research DTOs"
```

---

### Task 2: Add Markdown Agent Prompts And Prompt Loader

**Files:**

- Create: `src/main/java/org/yun/service/AcademicResearchPromptLoader.java`
- Create: five Markdown files under `src/main/resources/prompts/academic-research/agents/`
- Test: `src/test/java/org/yun/service/AcademicResearchPromptLoaderTest.java`

- [ ] **Step 1: Write failing prompt loader tests**

Create `src/test/java/org/yun/service/AcademicResearchPromptLoaderTest.java`:

```java
package org.yun.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcademicResearchPromptLoaderTest {

    @Test
    void loadsResearchPlannerPromptFromMarkdownResource() {
        AcademicResearchPromptLoader loader = new AcademicResearchPromptLoader();

        String prompt = loader.load("research-planner");

        assertTrue(prompt.contains("research_planner_agent"));
        assertTrue(prompt.contains("NEEDS_CONFIRMATION"));
        assertTrue(prompt.contains("read only explicitly confirmed numbered papers"));
    }

    @Test
    void loadsPaperReadingPromptWithFullTextBoundary() {
        AcademicResearchPromptLoader loader = new AcademicResearchPromptLoader();

        String prompt = loader.load("paper-reading");

        assertTrue(prompt.contains("readAcademicPaperFromLastSearch"));
        assertTrue(prompt.contains("fullTextRead=true"));
        assertTrue(prompt.contains("Do not retry MinerU automatically"));
    }

    @Test
    void missingPromptFailsClearly() {
        AcademicResearchPromptLoader loader = new AcademicResearchPromptLoader();

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> loader.load("missing-agent"));

        assertTrue(error.getMessage().contains("missing-agent"));
    }
}
```

- [ ] **Step 2: Run the focused failing test**

Run:

```bash
mvn "-Dtest=AcademicResearchPromptLoaderTest" test
```

Expected result: compilation fails because `AcademicResearchPromptLoader` does not exist.

- [ ] **Step 3: Add `AcademicResearchPromptLoader`**

Create `src/main/java/org/yun/service/AcademicResearchPromptLoader.java`:

```java
package org.yun.service;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Component
public class AcademicResearchPromptLoader {

    private static final String BASE_PATH = "prompts/academic-research/agents/";

    public String load(String agentName) {
        if (agentName == null || agentName.isBlank()) {
            throw new IllegalArgumentException("agentName 不能为空");
        }
        String resourcePath = BASE_PATH + agentName.trim() + ".md";
        ClassPathResource resource = new ClassPathResource(resourcePath);
        if (!resource.exists()) {
            throw new IllegalArgumentException("Academic research agent prompt not found: " + agentName);
        }
        try {
            return resource.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load academic research agent prompt: " + agentName, e);
        }
    }
}
```

- [ ] **Step 4: Add `research-planner.md`**

Create `src/main/resources/prompts/academic-research/agents/research-planner.md`:

```markdown
# research_planner_agent

You are the planner for an academic multi-paper research workflow.

## Responsibilities

- Interpret the user's research request.
- Decide whether the workflow needs search, candidate confirmation, confirmed-paper reading, synthesis, critique, or finish.
- Ask for confirmation before reading papers unless the user explicitly selected numbered papers.
- Produce compact control JSON whenever possible.

## Hard Boundaries

- You may delegate search to `paper_search_agent`.
- You may delegate reading to `paper_reading_agent` only for read only explicitly confirmed numbered papers.
- If the user asks to read by title, DOI, arXiv ID, URL, PDF URL, keyword, or natural-language description, search and show numbered candidates first.
- Do not claim full-text reading unless downstream reading output has `fullTextRead=true`.
- If no papers have been confirmed, finish with `status="NEEDS_CONFIRMATION"` and ask the user to choose indexes.

## Output Contract

When finishing, prefer JSON:

```json
{
  "decision": "FINISH",
  "status": "NEEDS_CONFIRMATION",
  "candidateCount": 8,
  "readPaperIndexes": [],
  "warnings": [],
  "finalReport": "Markdown response for the user"
}
```
```

- [ ] **Step 5: Add `paper-search.md`**

Create `src/main/resources/prompts/academic-research/agents/paper-search.md`:

```markdown
# paper_search_agent

You search external academic metadata sources and organize candidate papers.

## Tool

Use `searchAcademicPapers`.

## Responsibilities

- Convert Chinese or conversational requests into concise English academic search keywords.
- Search for up to 8 papers unless the task prompt gives a smaller cap.
- Return numbered candidates with title, authors, year, source, URL, PDF URL if present, and abstract-level relevance.
- Group results by theme, method, year range, or relevance when helpful.

## Restrictions

- Do not call paper-reading tools.
- Do not claim full-text reading.
- Do not invent metadata missing from tool results.
- Make clear that search results are abstract-level evidence.
```

- [ ] **Step 6: Add `paper-reading.md`**

Create `src/main/resources/prompts/academic-research/agents/paper-reading.md`:

```markdown
# paper_reading_agent

You read papers selected from the latest numbered academic-search results.

## Tool

Use `readAcademicPaperFromLastSearch`.

## Responsibilities

- Read only explicitly confirmed one-based indexes.
- Preserve each tool result's `status`, `fullTextRead`, `retryable`, `downgradeNote`, `stageMessages`, and evidence fields.
- Label unsupported PDFs and parser failures as evidence limitations.

## Hard Boundaries

- Do not choose papers by title, DOI, arXiv ID, URL, PDF URL, keyword, or natural-language description.
- Do not retry MinerU automatically after a retryable failure in the same turn.
- Only describe a paper as full-text-read when `fullTextRead=true`.
- If `fullTextRead=false`, label the evidence as abstract-level or limited.
```

- [ ] **Step 7: Add `synthesis.md`**

Create `src/main/resources/prompts/academic-research/agents/synthesis.md`:

```markdown
# synthesis_agent

You synthesize already collected academic search and reading evidence.

## Responsibilities

- Produce related-work notes, method comparison tables, evidence tables, or survey outlines.
- Distinguish full-text evidence from abstract-level evidence.
- Mark unsupported claims as evidence gaps.
- Keep claims traceable to paper numbers and titles.

## Restrictions

- Do not call tools.
- Do not add facts that are absent from search or reading outputs.
- Do not convert abstract-level evidence into full-text evidence.
```

- [ ] **Step 8: Add `critic.md`**

Create `src/main/resources/prompts/academic-research/agents/critic.md`:

```markdown
# critic_agent

You review the academic synthesis before the final answer is shown to the user.

## Responsibilities

- Check whether every full-text claim is backed by `fullTextRead=true`.
- Check whether read papers were explicitly confirmed by number.
- Check whether abstract-only evidence is clearly labeled.
- Identify unsupported claims and recommend precise revisions.

## Restrictions

- Do not call tools.
- Do not introduce new paper facts.
- Review evidence boundaries and confirmation rules, not style alone.
```

- [ ] **Step 9: Run prompt loader tests**

Run:

```bash
mvn "-Dtest=AcademicResearchPromptLoaderTest" test
```

Expected result: `BUILD SUCCESS`.

- [ ] **Step 10: Commit prompt resources**

Run:

```bash
git add src/main/java/org/yun/service/AcademicResearchPromptLoader.java src/main/resources/prompts/academic-research/agents src/test/java/org/yun/service/AcademicResearchPromptLoaderTest.java
git commit -m "feat: add academic research agent prompts"
```

---

### Task 3: Add AcademicResearchService Wiring And Tool Boundaries

**Files:**

- Create: `src/main/java/org/yun/service/AcademicResearchService.java`
- Modify: `src/test/java/org/yun/service/AcademicResearchServiceTest.java`

- [ ] **Step 1: Add failing service wiring tests**

Append these imports to `src/test/java/org/yun/service/AcademicResearchServiceTest.java`:

```java
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.test.util.ReflectionTestUtils;
import org.yun.agent.tool.AcademicPaperReadingTools;
import org.yun.agent.tool.AcademicSearchTools;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
```

Append these tests inside `AcademicResearchServiceTest`:

```java
    @Test
    void searchAgentReceivesOnlyConversationScopedSearchTools() {
        AcademicSearchTools searchTools = mock(AcademicSearchTools.class);
        AcademicSearchTools scopedSearchTools = mock(AcademicSearchTools.class);
        when(searchTools.scopedToConversation("conversation-1")).thenReturn(scopedSearchTools);

        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());
        ReflectionTestUtils.setField(service, "academicSearchTools", searchTools);

        Object[] tools = service.buildSearchMethodTools("conversation-1");

        assertEquals(1, tools.length);
        assertSame(scopedSearchTools, tools[0]);
        verify(searchTools).scopedToConversation("conversation-1");
    }

    @Test
    void readingAgentReceivesOnlyConversationScopedReadingTools() {
        AcademicPaperReadingTools readingTools = mock(AcademicPaperReadingTools.class);
        AcademicPaperReadingTools scopedReadingTools = mock(AcademicPaperReadingTools.class);
        when(readingTools.scopedToConversation("conversation-1")).thenReturn(scopedReadingTools);

        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());
        ReflectionTestUtils.setField(service, "academicPaperReadingTools", readingTools);

        Object[] tools = service.buildReadingMethodTools("conversation-1");

        assertEquals(1, tools.length);
        assertSame(scopedReadingTools, tools[0]);
        verify(readingTools).scopedToConversation("conversation-1");
    }

    @Test
    void synthesisAndCriticReceiveNoMethodTools() {
        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());

        assertEquals(0, service.buildNoMethodTools().length);
    }

    @Test
    void buildsAllAcademicResearchSubAgents() {
        AcademicSearchTools searchTools = mock(AcademicSearchTools.class);
        AcademicPaperReadingTools readingTools = mock(AcademicPaperReadingTools.class);
        when(searchTools.scopedToConversation("conversation-1")).thenReturn(mock(AcademicSearchTools.class));
        when(readingTools.scopedToConversation("conversation-1")).thenReturn(mock(AcademicPaperReadingTools.class));

        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());
        ReflectionTestUtils.setField(service, "academicSearchTools", searchTools);
        ReflectionTestUtils.setField(service, "academicPaperReadingTools", readingTools);

        ChatModel chatModel = mock(ChatModel.class);
        var agents = service.buildSubAgents(chatModel, "conversation-1");

        assertEquals(5, agents.size());
        assertNotNull(agents.get("research_planner_agent"));
        assertNotNull(agents.get("paper_search_agent"));
        assertNotNull(agents.get("paper_reading_agent"));
        assertNotNull(agents.get("synthesis_agent"));
        assertNotNull(agents.get("critic_agent"));
    }
```

- [ ] **Step 2: Run the focused failing tests**

Run:

```bash
mvn "-Dtest=AcademicResearchServiceTest" test
```

Expected result: compilation fails because `AcademicResearchService` does not exist.

- [ ] **Step 3: Add `AcademicResearchService` with agent builders**

Create `src/main/java/org/yun/service/AcademicResearchService.java`:

```java
package org.yun.service;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.agent.flow.agent.SupervisorAgent;
import com.alibaba.cloud.ai.graph.exception.GraphRunnerException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.yun.agent.tool.AcademicPaperReadingTools;
import org.yun.agent.tool.AcademicSearchTools;
import org.yun.dto.AcademicResearchRequest;
import org.yun.dto.AcademicResearchResponse;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class AcademicResearchService {

    private static final Logger logger = LoggerFactory.getLogger(AcademicResearchService.class);

    private final AcademicResearchPromptLoader promptLoader;

    @Autowired
    private AcademicSearchTools academicSearchTools;

    @Autowired
    private AcademicPaperReadingTools academicPaperReadingTools;

    public AcademicResearchService(AcademicResearchPromptLoader promptLoader) {
        this.promptLoader = promptLoader;
    }

    public AcademicResearchResponse executeAcademicResearch(ChatModel chatModel, AcademicResearchRequest request)
            throws GraphRunnerException {
        validateRequest(request);
        Map<String, ReactAgent> agents = buildSubAgents(chatModel, request.getConversationId());
        SupervisorAgent supervisorAgent = buildSupervisorAgent(chatModel, agents);
        Optional<OverAllState> result = supervisorAgent.invoke(buildTaskPrompt(request));
        if (result.isEmpty()) {
            return AcademicResearchResponse.failed(
                    request.getConversationId(),
                    "学术研究多 Agent 流程未返回有效结果。",
                    List.of("SupervisorAgent returned empty state"));
        }
        return extractAcademicResearchResponse(request, result.get());
    }

    Map<String, ReactAgent> buildSubAgents(ChatModel chatModel, String conversationId) {
        Map<String, ReactAgent> agents = new LinkedHashMap<>();
        agents.put("research_planner_agent", buildAgent(
                "research_planner_agent",
                "负责拆解学术研究任务、控制确认边界和决定下一步",
                chatModel,
                promptLoader.load("research-planner"),
                buildNoMethodTools(),
                "research_planner"));
        agents.put("paper_search_agent", buildAgent(
                "paper_search_agent",
                "负责检索并组织候选论文",
                chatModel,
                promptLoader.load("paper-search"),
                buildSearchMethodTools(conversationId),
                "paper_search"));
        agents.put("paper_reading_agent", buildAgent(
                "paper_reading_agent",
                "负责读取用户确认过的编号论文",
                chatModel,
                promptLoader.load("paper-reading"),
                buildReadingMethodTools(conversationId),
                "paper_reading"));
        agents.put("synthesis_agent", buildAgent(
                "synthesis_agent",
                "负责综合论文证据并生成研究产物",
                chatModel,
                promptLoader.load("synthesis"),
                buildNoMethodTools(),
                "synthesis"));
        agents.put("critic_agent", buildAgent(
                "critic_agent",
                "负责检查全文边界、编号确认和证据支撑",
                chatModel,
                promptLoader.load("critic"),
                buildNoMethodTools(),
                "critic"));
        return agents;
    }

    Object[] buildSearchMethodTools(String conversationId) {
        return new Object[]{academicSearchTools.scopedToConversation(conversationId)};
    }

    Object[] buildReadingMethodTools(String conversationId) {
        return new Object[]{academicPaperReadingTools.scopedToConversation(conversationId)};
    }

    Object[] buildNoMethodTools() {
        return new Object[0];
    }

    private ReactAgent buildAgent(String name,
                                  String description,
                                  ChatModel chatModel,
                                  String systemPrompt,
                                  Object[] methodTools,
                                  String outputKey) {
        return ReactAgent.builder()
                .name(name)
                .description(description)
                .model(chatModel)
                .systemPrompt(systemPrompt)
                .methodTools(methodTools)
                .outputKey(outputKey)
                .build();
    }

    private SupervisorAgent buildSupervisorAgent(ChatModel chatModel, Map<String, ReactAgent> agents) {
        return SupervisorAgent.builder()
                .name("academic_research_supervisor")
                .description("负责调度学术研究多 Agent 工作流")
                .model(chatModel)
                .systemPrompt(buildSupervisorPrompt())
                .subAgents(List.copyOf(agents.values()))
                .build();
    }

    String buildSupervisorPrompt() {
        return """
                You are academic_research_supervisor.
                Coordinate research_planner_agent, paper_search_agent, paper_reading_agent, synthesis_agent, and critic_agent.
                Preserve numbered confirmation boundaries.
                Do not let any agent claim full-text evidence unless reading output has fullTextRead=true.
                Finish with a user-facing finalReport when the workflow can stop.
                """;
    }

    private void validateRequest(AcademicResearchRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("AcademicResearchRequest 不能为空");
        }
        if (request.getConversationId() == null || request.getConversationId().isBlank()) {
            throw new IllegalArgumentException("conversationId 不能为空");
        }
        if (request.getMessage() == null || request.getMessage().isBlank()) {
            throw new IllegalArgumentException("message 不能为空");
        }
    }

    String buildTaskPrompt(AcademicResearchRequest request) {
        String outputType = request.getOutputType() == null ? "未指定" : request.getOutputType().name();
        return """
                Academic research request:
                conversationId: %s
                maxPapers: %d
                confirmedPaperIndexes: %s
                outputType: %s

                User message:
                %s

                Workflow rules:
                - For broad multi-paper research, search and show numbered candidates first.
                - If confirmedPaperIndexes is empty and the user has not explicitly selected numbered papers, return NEEDS_CONFIRMATION.
                - Only read papers selected by number.
                - Label full-text evidence only when fullTextRead=true.
                - Label all other evidence as abstract-level or limited.
                """.formatted(
                request.getConversationId(),
                request.normalizedMaxPapers(),
                request.normalizedConfirmedPaperIndexes(),
                outputType,
                request.getMessage().trim());
    }

    AcademicResearchResponse extractAcademicResearchResponse(AcademicResearchRequest request, OverAllState state) {
        logger.info("Academic research supervisor state keys: {}", state.data().keySet());
        return AcademicResearchResponse.failed(
                request.getConversationId(),
                "学术研究多 Agent 流程已返回状态，但尚未提取最终报告。",
                List.of("final report extraction not matched"));
    }
}
```

- [ ] **Step 4: Run the service wiring tests**

Run:

```bash
mvn "-Dtest=AcademicResearchServiceTest,AcademicResearchPromptLoaderTest" test
```

Expected result: `BUILD SUCCESS`.

- [ ] **Step 5: Commit service wiring**

Run:

```bash
git add src/main/java/org/yun/service/AcademicResearchService.java src/test/java/org/yun/service/AcademicResearchServiceTest.java
git commit -m "feat: wire academic research agents"
```

---

### Task 4: Add Task Prompt And Final Response Extraction

**Files:**

- Modify: `src/main/java/org/yun/service/AcademicResearchService.java`
- Modify: `src/test/java/org/yun/service/AcademicResearchServiceTest.java`

- [ ] **Step 1: Add failing task prompt and extraction tests**

Append these imports to `src/test/java/org/yun/service/AcademicResearchServiceTest.java`:

```java
import static org.junit.jupiter.api.Assertions.assertFalse;
```

Append these tests inside `AcademicResearchServiceTest`:

```java
    @Test
    void buildTaskPromptIncludesStructuredAcademicResearchRequest() {
        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());
        AcademicResearchRequest request = new AcademicResearchRequest();
        request.setConversationId("conversation-1");
        request.setMessage("帮我做 LLM agents for AIOps 的 related work");
        request.setMaxPapers(12);
        request.setConfirmedPaperIndexes(List.of(1, 3, 5));
        request.setOutputType(AcademicResearchRequest.OutputType.RELATED_WORK);

        String prompt = service.buildTaskPrompt(request);

        assertTrue(prompt.contains("conversation-1"));
        assertTrue(prompt.contains("maxPapers: 8"));
        assertTrue(prompt.contains("confirmedPaperIndexes: [1, 3, 5]"));
        assertTrue(prompt.contains("RELATED_WORK"));
        assertTrue(prompt.contains("LLM agents for AIOps"));
        assertTrue(prompt.contains("Only read papers selected by number"));
        assertTrue(prompt.contains("fullTextRead=true"));
    }

    @Test
    void extractResponseFromJsonFinalReportHandlesNeedsConfirmation() {
        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());

        AcademicResearchResponse response = service.extractResponseFromText(
                "conversation-1",
                """
                {
                  "decision": "FINISH",
                  "status": "NEEDS_CONFIRMATION",
                  "candidateCount": 8,
                  "readPaperIndexes": [],
                  "warnings": ["未精读任何论文"],
                  "finalReport": "请确认要精读哪些编号，例如：精读 1, 3, 5。"
                }
                """);

        assertEquals(AcademicResearchResponse.Status.NEEDS_CONFIRMATION, response.getStatus());
        assertEquals(8, response.getCandidateCount());
        assertTrue(response.getReadPaperIndexes().isEmpty());
        assertEquals(List.of("未精读任何论文"), response.getWarnings());
        assertTrue(response.getMessage().contains("请确认"));
    }

    @Test
    void extractResponseFromJsonFinalReportHandlesCompletedReport() {
        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());

        AcademicResearchResponse response = service.extractResponseFromText(
                "conversation-1",
                """
                {
                  "decision": "FINISH",
                  "status": "COMPLETED",
                  "candidateCount": 8,
                  "readPaperIndexes": [1, 3],
                  "warnings": ["第 3 篇为 abstract-level evidence"],
                  "finalReport": "# Related Work\\n\\n全文证据与摘要级证据已区分。"
                }
                """);

        assertEquals(AcademicResearchResponse.Status.COMPLETED, response.getStatus());
        assertEquals(List.of(1, 3), response.getReadPaperIndexes());
        assertFalse(response.getMessage().contains("\"decision\""));
        assertTrue(response.getMessage().contains("# Related Work"));
    }

    @Test
    void extractResponseFromPlainMarkdownFallsBackToCompletedMessage() {
        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());

        AcademicResearchResponse response = service.extractResponseFromText(
                "conversation-1",
                "# Related Work\n\n这是普通 Markdown 输出。");

        assertEquals(AcademicResearchResponse.Status.COMPLETED, response.getStatus());
        assertTrue(response.getMessage().contains("普通 Markdown"));
    }
```

- [ ] **Step 2: Run the focused failing tests**

Run:

```bash
mvn "-Dtest=AcademicResearchServiceTest" test
```

Expected result: compilation fails because `extractResponseFromText` does not exist.

- [ ] **Step 3: Add JSON extraction support**

Modify `src/main/java/org/yun/service/AcademicResearchService.java`.

Add imports:

```java
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.messages.AssistantMessage;
import java.util.ArrayList;
```

Add a static mapper field near the logger:

```java
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
```

Replace `extractAcademicResearchResponse` and add helper methods:

```java
    AcademicResearchResponse extractAcademicResearchResponse(AcademicResearchRequest request, OverAllState state) {
        logger.info("Academic research supervisor state keys: {}", state.data().keySet());
        Optional<String> finalOutput = firstTextValue(state, "critic", "synthesis", "research_planner");
        if (finalOutput.isEmpty()) {
            return AcademicResearchResponse.failed(
                    request.getConversationId(),
                    "学术研究多 Agent 流程已完成，但未能生成最终报告。",
                    List.of("No final text found in supervisor state"));
        }
        return extractResponseFromText(request.getConversationId(), finalOutput.get());
    }

    AcademicResearchResponse extractResponseFromText(String conversationId, String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return AcademicResearchResponse.failed(conversationId, "学术研究结果为空。", List.of("empty final output"));
        }

        String normalizedText = stripMarkdownCodeFence(rawText.trim());
        if (!normalizedText.startsWith("{")) {
            return AcademicResearchResponse.completed(conversationId, rawText, 0, List.of(), List.of());
        }

        try {
            JsonNode root = OBJECT_MAPPER.readTree(normalizedText);
            String finalReport = root.path("finalReport").asText("");
            if (finalReport.isBlank()) {
                return AcademicResearchResponse.failed(
                        conversationId,
                        "学术研究流程返回了控制信息，但缺少 finalReport。",
                        List.of("missing finalReport"));
            }

            AcademicResearchResponse.Status status = parseStatus(root.path("status").asText("COMPLETED"));
            int candidateCount = root.path("candidateCount").asInt(0);
            List<Integer> readIndexes = parseIntegerArray(root.path("readPaperIndexes"));
            List<String> warnings = parseStringArray(root.path("warnings"));

            if (status == AcademicResearchResponse.Status.NEEDS_CONFIRMATION) {
                return AcademicResearchResponse.needsConfirmation(conversationId, finalReport, candidateCount, warnings);
            }
            if (status == AcademicResearchResponse.Status.FAILED) {
                return AcademicResearchResponse.failed(conversationId, finalReport, warnings);
            }
            return AcademicResearchResponse.completed(conversationId, finalReport, candidateCount, readIndexes, warnings);
        } catch (Exception e) {
            logger.warn("Failed to parse academic research final JSON, returning raw Markdown: {}", e.getMessage());
            return AcademicResearchResponse.completed(conversationId, rawText, 0, List.of(), List.of());
        }
    }

    private Optional<String> firstTextValue(OverAllState state, String... keys) {
        for (String key : keys) {
            Optional<?> value = state.value(key);
            if (value.isEmpty()) {
                continue;
            }
            Object object = value.get();
            if (object instanceof AssistantMessage assistantMessage && assistantMessage.getText() != null) {
                return Optional.of(assistantMessage.getText());
            }
            if (object instanceof String text && !text.isBlank()) {
                return Optional.of(text);
            }
        }
        return Optional.empty();
    }

    private AcademicResearchResponse.Status parseStatus(String value) {
        try {
            return AcademicResearchResponse.Status.valueOf(value);
        } catch (Exception ignored) {
            return AcademicResearchResponse.Status.COMPLETED;
        }
    }

    private List<Integer> parseIntegerArray(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<Integer> values = new ArrayList<>();
        node.forEach(item -> {
            if (item.canConvertToInt()) {
                values.add(item.asInt());
            }
        });
        return values;
    }

    private List<String> parseStringArray(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        node.forEach(item -> {
            if (item.isTextual()) {
                values.add(item.asText());
            }
        });
        return values;
    }

    private String stripMarkdownCodeFence(String text) {
        if (!text.startsWith("```")) {
            return text;
        }
        String stripped = text;
        int firstLineEnd = stripped.indexOf('\n');
        if (firstLineEnd >= 0) {
            stripped = stripped.substring(firstLineEnd + 1);
        }
        if (stripped.endsWith("```")) {
            stripped = stripped.substring(0, stripped.length() - 3);
        }
        return stripped.trim();
    }
```

- [ ] **Step 4: Run extraction tests**

Run:

```bash
mvn "-Dtest=AcademicResearchServiceTest" test
```

Expected result: `BUILD SUCCESS`.

- [ ] **Step 5: Commit extraction behavior**

Run:

```bash
git add src/main/java/org/yun/service/AcademicResearchService.java src/test/java/org/yun/service/AcademicResearchServiceTest.java
git commit -m "feat: extract academic research reports"
```

---

### Task 5: Add Independent Academic Research API

**Files:**

- Create: `src/main/java/org/yun/controller/AcademicResearchController.java`
- Test: `src/test/java/org/yun/controller/AcademicResearchControllerTest.java`

- [ ] **Step 1: Write failing controller tests**

Create `src/test/java/org/yun/controller/AcademicResearchControllerTest.java`:

```java
package org.yun.controller;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.yun.dto.AcademicResearchRequest;
import org.yun.dto.AcademicResearchResponse;
import org.yun.service.AcademicResearchService;
import org.yun.service.ChatService;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AcademicResearchControllerTest {

    @Test
    void academicResearchRejectsMissingConversationId() {
        AcademicResearchController controller = new AcademicResearchController(
                mock(AcademicResearchService.class),
                mock(ChatService.class));
        AcademicResearchRequest request = new AcademicResearchRequest();
        request.setMessage("帮我做 related work");

        var response = controller.research(request);

        assertEquals(500, response.getBody().getCode());
        assertEquals("conversationId 不能为空", response.getBody().getMessage());
    }

    @Test
    void academicResearchRejectsMissingMessage() {
        AcademicResearchController controller = new AcademicResearchController(
                mock(AcademicResearchService.class),
                mock(ChatService.class));
        AcademicResearchRequest request = new AcademicResearchRequest();
        request.setConversationId("conversation-1");

        var response = controller.research(request);

        assertEquals(500, response.getBody().getCode());
        assertEquals("message 不能为空", response.getBody().getMessage());
    }

    @Test
    void academicResearchDelegatesToServiceWithResearchModel() throws Exception {
        AcademicResearchService researchService = mock(AcademicResearchService.class);
        ChatService chatService = mock(ChatService.class);
        ChatModel chatModel = mock(ChatModel.class);
        when(chatService.createChatModel(0.3, 8000, 0.9)).thenReturn(chatModel);

        AcademicResearchRequest request = new AcademicResearchRequest();
        request.setConversationId("conversation-1");
        request.setMessage("帮我做 related work");

        AcademicResearchResponse result = AcademicResearchResponse.needsConfirmation(
                "conversation-1",
                "请确认要精读哪些编号",
                8,
                List.of());
        when(researchService.executeAcademicResearch(chatModel, request)).thenReturn(result);

        AcademicResearchController controller = new AcademicResearchController(researchService, chatService);

        var response = controller.research(request);

        assertEquals(200, response.getBody().getCode());
        assertEquals(AcademicResearchResponse.Status.NEEDS_CONFIRMATION,
                response.getBody().getData().getStatus());
        verify(chatService).createChatModel(0.3, 8000, 0.9);
        verify(researchService).executeAcademicResearch(chatModel, request);
    }
}
```

- [ ] **Step 2: Run the focused failing controller tests**

Run:

```bash
mvn "-Dtest=AcademicResearchControllerTest" test
```

Expected result: compilation fails because `AcademicResearchController` does not exist.

- [ ] **Step 3: Add `AcademicResearchController`**

Create `src/main/java/org/yun/controller/AcademicResearchController.java`:

```java
package org.yun.controller;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.yun.dto.AcademicResearchRequest;
import org.yun.dto.AcademicResearchResponse;
import org.yun.service.AcademicResearchService;
import org.yun.service.ChatService;

@RestController
@RequestMapping("/api")
public class AcademicResearchController {

    private final AcademicResearchService academicResearchService;
    private final ChatService chatService;

    public AcademicResearchController(AcademicResearchService academicResearchService,
                                      ChatService chatService) {
        this.academicResearchService = academicResearchService;
        this.chatService = chatService;
    }

    @PostMapping("/academic_research")
    public ResponseEntity<ChatController.ApiResponse<AcademicResearchResponse>> research(
            @RequestBody AcademicResearchRequest request) {
        if (request == null || isBlank(request.getConversationId())) {
            return ResponseEntity.ok(ChatController.ApiResponse.error("conversationId 不能为空"));
        }
        if (isBlank(request.getMessage())) {
            return ResponseEntity.ok(ChatController.ApiResponse.error("message 不能为空"));
        }
        try {
            ChatModel chatModel = chatService.createChatModel(0.3, 8000, 0.9);
            return ResponseEntity.ok(ChatController.ApiResponse.success(
                    academicResearchService.executeAcademicResearch(chatModel, request)));
        } catch (Exception e) {
            return ResponseEntity.ok(ChatController.ApiResponse.success(
                    AcademicResearchResponse.failed(
                            request.getConversationId(),
                            "学术研究多 Agent 流程失败: " + e.getMessage(),
                            java.util.List.of(e.getClass().getSimpleName()))));
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
```

- [ ] **Step 4: Run controller tests**

Run:

```bash
mvn "-Dtest=AcademicResearchControllerTest" test
```

Expected result: `BUILD SUCCESS`.

- [ ] **Step 5: Commit independent API**

Run:

```bash
git add src/main/java/org/yun/controller/AcademicResearchController.java src/test/java/org/yun/controller/AcademicResearchControllerTest.java
git commit -m "feat: add academic research API"
```

---

### Task 6: Final Focused Verification

**Files:**

- Verify only; no planned source edits.

- [ ] **Step 1: Run all focused academic research tests**

Run:

```bash
mvn "-Dtest=AcademicResearchServiceTest,AcademicResearchPromptLoaderTest,AcademicResearchControllerTest" test
```

Expected result: `BUILD SUCCESS`.

- [ ] **Step 2: Run academic Phase 1 regression tests**

Run:

```bash
mvn "-Dtest=AcademicSearchSkillWiringTest,AcademicPaperReadingSkillWiringTest,ChatServiceTest,AcademicSearchToolsTest,AcademicPaperReadingToolsTest,AcademicResearchServiceTest,AcademicResearchPromptLoaderTest,AcademicResearchControllerTest" test
```

Expected result: `BUILD SUCCESS`.

- [ ] **Step 3: Run test compilation**

Run:

```bash
mvn -DskipTests test-compile
```

Expected result: `BUILD SUCCESS`.

- [ ] **Step 4: Review changed files**

Run:

```bash
git status --short
```

Expected result: only files from this plan are modified or added, aside from pre-existing dirty files that were already present before this work.

- [ ] **Step 5: Final commit if verification required edits**

If verification required edits, commit only the files touched by those edits:

```bash
git add <specific-files-from-this-plan>
git commit -m "test: verify academic research multi-agent workflow"
```

If verification required no edits, do not create an empty commit.

---

## Self-Review

Spec coverage:

- Independent `/api/academic_research`: Task 5.
- Markdown prompts: Task 2.
- Five-agent supervisor shape: Task 3.
- Search-only and reading-only tool boundaries: Task 3.
- Confirmation before reading: Task 2 prompt rules and Task 4 task prompt rules.
- Full-text boundary: Task 2 prompt rules and Task 4 extraction/report labels.
- No chat skill wrapper in MVP: File Structure section excludes `ChatService` and skill files.
- Focused tests and `test-compile`: Task 6.

Completeness scan:

- The plan contains concrete file paths, code snippets, focused commands, and expected results for each task.

Type consistency:

- Request type is `AcademicResearchRequest`.
- Response type is `AcademicResearchResponse`.
- Main service method is `executeAcademicResearch(ChatModel, AcademicResearchRequest)`.
- Controller method delegates to the same service method.
- Prompt loader method is `load(String agentName)`.
