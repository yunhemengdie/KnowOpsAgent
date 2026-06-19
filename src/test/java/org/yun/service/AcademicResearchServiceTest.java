package org.yun.service;

import com.alibaba.cloud.ai.graph.OverAllState;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.test.util.ReflectionTestUtils;
import org.yun.agent.tool.AcademicPaperReadingTools;
import org.yun.agent.tool.AcademicSearchTools;
import org.yun.dto.AcademicResearchRequest;
import org.yun.dto.AcademicResearchResponse;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
        assertTrue(prompt.contains("abstract-level/limited evidence"));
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

    @Test
    void extractResponseFromMalformedControlJsonReturnsFailedWithoutRawJson() {
        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());

        AcademicResearchResponse response = service.extractResponseFromText(
                "conversation-1",
                """
                {
                  "decision": "FINISH",
                  "status": "COMPLETED",
                  "finalReport": "# Related Work",
                """);

        assertEquals(AcademicResearchResponse.Status.FAILED, response.getStatus());
        assertFalse(response.getMessage().contains("\"decision\""));
        assertFalse(response.getMessage().contains("FINISH"));
        assertTrue(response.getMessage().contains("无法解析")
                || response.getMessage().contains("缺少 finalReport")
                || response.getMessage().contains("控制信息"));
    }

    @Test
    void extractAcademicResearchResponseFallsBackWhenCriticAssistantMessageIsBlank() {
        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());
        AcademicResearchRequest request = new AcademicResearchRequest();
        request.setConversationId("conversation-1");
        request.setMessage("帮我做 related work");
        OverAllState state = new OverAllState(Map.of(
                "critic", new AssistantMessage("   \n\t"),
                "synthesis", """
                        {
                          "status": "COMPLETED",
                          "candidateCount": 2,
                          "readPaperIndexes": [1],
                          "warnings": [],
                          "finalReport": "# Related Work\\n\\n来自 synthesis 的最终报告。"
                        }
                        """
        ));

        AcademicResearchResponse response = service.extractAcademicResearchResponse(request, state);

        assertEquals(AcademicResearchResponse.Status.COMPLETED, response.getStatus());
        assertEquals(2, response.getCandidateCount());
        assertEquals(List.of(1), response.getReadPaperIndexes());
        assertTrue(response.getMessage().contains("来自 synthesis 的最终报告"));
    }

    @Test
    void extractAcademicResearchResponsePrefersStructuredFinalReportOverPlainCriticFeedback() {
        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());
        AcademicResearchRequest request = new AcademicResearchRequest();
        request.setConversationId("conversation-1");
        request.setMessage("帮我做 related work");
        OverAllState state = new OverAllState(Map.of(
                "critic", "Critic feedback: revise overclaims",
                "synthesis", """
                        {
                          "status": "COMPLETED",
                          "candidateCount": 1,
                          "readPaperIndexes": [1],
                          "warnings": [],
                          "finalReport": "# Related Work\\n\\n来自 synthesis 的正式报告。"
                        }
                        """
        ));

        AcademicResearchResponse response = service.extractAcademicResearchResponse(request, state);

        assertEquals(AcademicResearchResponse.Status.COMPLETED, response.getStatus());
        assertEquals(1, response.getCandidateCount());
        assertEquals(List.of(1), response.getReadPaperIndexes());
        assertTrue(response.getMessage().contains("# Related Work"));
        assertTrue(response.getMessage().contains("来自 synthesis 的正式报告"));
        assertFalse(response.getMessage().contains("Critic feedback"));
    }
}
