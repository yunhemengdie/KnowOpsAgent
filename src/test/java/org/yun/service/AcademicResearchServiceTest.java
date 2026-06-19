package org.yun.service;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.agent.flow.agent.SupervisorAgent;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.test.util.ReflectionTestUtils;
import org.yun.agent.tool.AcademicPaperReadingTools;
import org.yun.agent.tool.AcademicSearchTools;
import org.yun.dto.AcademicPaperReadingResultDto;
import org.yun.dto.AcademicSearchResultDto;
import org.yun.dto.AcademicResearchRequest;
import org.yun.dto.AcademicResearchResponse;
import org.yun.service.academic.AcademicSearchSessionStore;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
        when(searchTools.scopedToConversation("conversation-1", 2)).thenReturn(scopedSearchTools);

        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());
        ReflectionTestUtils.setField(service, "academicSearchTools", searchTools);

        Object[] tools = service.buildSearchMethodTools("conversation-1", 2);

        assertEquals(1, tools.length);
        assertSame(scopedSearchTools, tools[0]);
        verify(searchTools).scopedToConversation("conversation-1", 2);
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
        when(searchTools.scopedToConversation("conversation-1", 3)).thenReturn(mock(AcademicSearchTools.class));
        when(readingTools.scopedToConversation("conversation-1")).thenReturn(mock(AcademicPaperReadingTools.class));

        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());
        ReflectionTestUtils.setField(service, "academicSearchTools", searchTools);
        ReflectionTestUtils.setField(service, "academicPaperReadingTools", readingTools);

        ChatModel chatModel = mock(ChatModel.class);
        var agents = service.buildSubAgents(chatModel, "conversation-1", 3);

        assertEquals(5, agents.size());
        assertNotNull(agents.get("research_planner_agent"));
        assertNotNull(agents.get("paper_search_agent"));
        assertNotNull(agents.get("paper_reading_agent"));
        assertNotNull(agents.get("synthesis_agent"));
        assertNotNull(agents.get("critic_agent"));
    }

    @Test
    void supervisorUsesResearchPlannerAsMainAgent() {
        AcademicSearchTools searchTools = mock(AcademicSearchTools.class);
        AcademicPaperReadingTools readingTools = mock(AcademicPaperReadingTools.class);
        when(searchTools.scopedToConversation("conversation-1", 8)).thenReturn(mock(AcademicSearchTools.class));
        when(readingTools.scopedToConversation("conversation-1")).thenReturn(mock(AcademicPaperReadingTools.class));

        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());
        ReflectionTestUtils.setField(service, "academicSearchTools", searchTools);
        ReflectionTestUtils.setField(service, "academicPaperReadingTools", readingTools);

        ChatModel chatModel = mock(ChatModel.class);
        var agents = service.buildSubAgents(chatModel, "conversation-1", 8);

        SupervisorAgent supervisorAgent = ReflectionTestUtils.invokeMethod(
                service,
                "buildSupervisorAgent",
                chatModel,
                agents);

        assertNotNull(supervisorAgent);
        assertSame(agents.get("research_planner_agent"), supervisorAgent.getMainAgent());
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
    void firstTurnWithoutConfirmedIndexesSearchesAndReturnsCandidateConfirmation() throws Exception {
        AcademicSearchTools searchTools = mock(AcademicSearchTools.class);
        AcademicSearchTools scopedSearchTools = mock(AcademicSearchTools.class);
        AcademicPaperReadingTools readingTools = mock(AcademicPaperReadingTools.class);
        when(searchTools.scopedToConversation("conversation-1", 2)).thenReturn(scopedSearchTools);

        AcademicSearchResultDto first = searchResult("Paper A", 2024, "arXiv");
        AcademicSearchResultDto second = searchResult("Paper B", 2023, "OpenAlex");
        when(scopedSearchTools.searchAcademicPapers("LLM agents for AIOps related work"))
                .thenReturn(List.of(first, second));

        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());
        ReflectionTestUtils.setField(service, "academicSearchTools", searchTools);
        ReflectionTestUtils.setField(service, "academicPaperReadingTools", readingTools);

        AcademicResearchRequest request = new AcademicResearchRequest();
        request.setConversationId("conversation-1");
        request.setMessage("帮我做 LLM agents for AIOps 的 related work，找 2 篇并分类");
        request.setMaxPapers(2);

        AcademicResearchResponse response = service.executeAcademicResearch(mock(ChatModel.class), request);

        assertEquals(AcademicResearchResponse.Status.NEEDS_CONFIRMATION, response.getStatus());
        assertEquals(2, response.getCandidateCount());
        assertTrue(response.getReadPaperIndexes().isEmpty());
        assertTrue(response.getMessage().contains("Paper A"));
        assertTrue(response.getMessage().contains("Paper B"));
        assertTrue(response.getMessage().contains("精读 1, 2"));
        verify(searchTools).scopedToConversation("conversation-1", 2);
        verify(scopedSearchTools).searchAcademicPapers("LLM agents for AIOps related work");
    }

    @Test
    void englishFirstTurnPaperSearchStillReturnsCandidateConfirmation() throws Exception {
        AcademicSearchTools searchTools = mock(AcademicSearchTools.class);
        AcademicSearchTools scopedSearchTools = mock(AcademicSearchTools.class);
        AcademicPaperReadingTools readingTools = mock(AcademicPaperReadingTools.class);
        when(searchTools.scopedToConversation("conversation-1", 2)).thenReturn(scopedSearchTools);

        AcademicSearchResultDto first = searchResult("Paper A", 2024, "arXiv");
        when(scopedSearchTools.searchAcademicPapers("find papers about LLM agents for AIOps"))
                .thenReturn(List.of(first));

        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());
        ReflectionTestUtils.setField(service, "academicSearchTools", searchTools);
        ReflectionTestUtils.setField(service, "academicPaperReadingTools", readingTools);

        AcademicResearchRequest request = new AcademicResearchRequest();
        request.setConversationId("conversation-1");
        request.setMessage("find 2 papers about LLM agents for AIOps");
        request.setMaxPapers(2);

        AcademicResearchResponse response = service.executeAcademicResearch(mock(ChatModel.class), request);

        assertEquals(AcademicResearchResponse.Status.NEEDS_CONFIRMATION, response.getStatus());
        assertEquals(1, response.getCandidateCount());
        assertTrue(response.getMessage().contains("Paper A"));
        verify(scopedSearchTools).searchAcademicPapers("find papers about LLM agents for AIOps");
    }

    @Test
    void structuredConfirmedIndexesReadSelectedPapersAndReturnEvidenceBoundedReport() throws Exception {
        AcademicSearchTools searchTools = mock(AcademicSearchTools.class);
        AcademicPaperReadingTools readingTools = mock(AcademicPaperReadingTools.class);
        AcademicPaperReadingTools scopedReadingTools = mock(AcademicPaperReadingTools.class);
        when(readingTools.scopedToConversation("conversation-1")).thenReturn(scopedReadingTools);

        AcademicPaperReadingResultDto fullText = readingResult("Paper A", "SUCCESS", true, "全文证据 A");
        AcademicPaperReadingResultDto abstractOnly = readingResult("Paper B", "ABSTRACT_ONLY", false, "摘要证据 B");
        abstractOnly.setDowngradeNote("缺少可解析 PDF，降级为摘要级证据。");
        when(scopedReadingTools.readAcademicPaperFromLastSearch(1)).thenReturn(fullText);
        when(scopedReadingTools.readAcademicPaperFromLastSearch(2)).thenReturn(abstractOnly);

        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());
        ReflectionTestUtils.setField(service, "academicSearchTools", searchTools);
        ReflectionTestUtils.setField(service, "academicPaperReadingTools", readingTools);

        AcademicResearchRequest request = new AcademicResearchRequest();
        request.setConversationId("conversation-1");
        request.setMessage("精读 1, 2，生成方法对比表和 related work 草稿");
        request.setConfirmedPaperIndexes(List.of(1, 2));

        AcademicResearchResponse response = service.executeAcademicResearch(mock(ChatModel.class), request);

        assertEquals(AcademicResearchResponse.Status.COMPLETED, response.getStatus());
        assertEquals(List.of(1, 2), response.getReadPaperIndexes());
        assertTrue(response.getMessage().contains("Paper A"));
        assertTrue(response.getMessage().contains("Paper B"));
        assertTrue(response.getMessage().contains("fullTextRead=true"));
        assertTrue(response.getMessage().contains("abstract-level/limited evidence"));
        assertTrue(response.getMessage().contains("全文证据 A"));
        assertTrue(response.getMessage().contains("摘要证据 B"));
        verify(readingTools).scopedToConversation("conversation-1");
        verify(scopedReadingTools).readAcademicPaperFromLastSearch(1);
        verify(scopedReadingTools).readAcademicPaperFromLastSearch(2);
    }

    @Test
    void readingSynthesisExtractsEvidenceCardFieldsAndFlagsWeakTopicRelevance() throws Exception {
        AcademicSearchTools searchTools = mock(AcademicSearchTools.class);
        AcademicPaperReadingTools readingTools = mock(AcademicPaperReadingTools.class);
        AcademicPaperReadingTools scopedReadingTools = mock(AcademicPaperReadingTools.class);
        when(readingTools.scopedToConversation("conversation-1")).thenReturn(scopedReadingTools);

        AcademicPaperReadingResultDto ragPaper = readingResult(
                "Retrieval-Augmented Generation for Medical Question Answering",
                "READY",
                true,
                """
                        ## Abstract
                        Medical question answering requires grounded answers over clinical documents.
                        We propose a retrieval-augmented generation framework that retrieves evidence passages before generation.
                        The system is evaluated on medical QA datasets using exact match and F1 score.
                        """);
        AcademicPaperReadingResultDto weakPaper = readingResult(
                "Repository Guidance for Coding Agents",
                "READY",
                true,
                """
                        ## Abstract
                        Coding agents often fail to follow repository instructions.
                        We propose a probe-and-refine tuning method for repository guidance.
                        Experiments use software repositories and report pass@1 accuracy.
                        """);
        when(scopedReadingTools.readAcademicPaperFromLastSearch(1)).thenReturn(ragPaper);
        when(scopedReadingTools.readAcademicPaperFromLastSearch(2)).thenReturn(weakPaper);

        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());
        ReflectionTestUtils.setField(service, "academicSearchTools", searchTools);
        ReflectionTestUtils.setField(service, "academicPaperReadingTools", readingTools);

        AcademicResearchRequest request = new AcademicResearchRequest();
        request.setConversationId("conversation-1");
        request.setMessage("精读 1, 2，生成方法、数据集、指标对比表和 related work 草稿");
        request.setResearchTopic("RAG for medical question answering");
        request.setConfirmedPaperIndexes(List.of(1, 2));

        AcademicResearchResponse response = service.executeAcademicResearch(mock(ChatModel.class), request);

        assertEquals(AcademicResearchResponse.Status.COMPLETED, response.getStatus());
        assertTrue(response.getMessage().contains("研究问题"));
        assertTrue(response.getMessage().contains("方法"));
        assertTrue(response.getMessage().contains("数据/场景"));
        assertTrue(response.getMessage().contains("指标"));
        assertTrue(response.getMessage().contains("主题相关性"));
        assertFalse(response.getMessage().contains("AIOps 相关性"));
        assertTrue(response.getMessage().contains("Medical question answering requires grounded answers"));
        assertTrue(response.getMessage().contains("retrieval-augmented generation framework"));
        assertTrue(response.getMessage().contains("medical QA datasets"));
        assertTrue(response.getMessage().contains("F1 score"));
        assertTrue(response.getMessage().contains("直接相关"));
        assertTrue(response.getMessage().contains("弱相关"));
        assertTrue(response.getWarnings().stream()
                .anyMatch(warning -> warning.contains("第 2 篇") && warning.contains("研究主题直接相关性弱")));
    }

    @Test
    void readingSynthesisInfersResearchTopicFromMessageWhenStructuredTopicIsMissing() throws Exception {
        AcademicSearchTools searchTools = mock(AcademicSearchTools.class);
        AcademicPaperReadingTools readingTools = mock(AcademicPaperReadingTools.class);
        AcademicPaperReadingTools scopedReadingTools = mock(AcademicPaperReadingTools.class);
        when(readingTools.scopedToConversation("conversation-1")).thenReturn(scopedReadingTools);

        AcademicPaperReadingResultDto ragPaper = readingResult(
                "Retrieval-Augmented Generation for Medical Question Answering",
                "READY",
                true,
                """
                        ## Abstract
                        Medical question answering requires grounded answers over clinical documents.
                        We propose a retrieval-augmented generation framework that retrieves evidence passages before generation.
                        The system is evaluated on medical QA datasets using exact match and F1 score.
                        """);
        when(scopedReadingTools.readAcademicPaperFromLastSearch(1)).thenReturn(ragPaper);

        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());
        ReflectionTestUtils.setField(service, "academicSearchTools", searchTools);
        ReflectionTestUtils.setField(service, "academicPaperReadingTools", readingTools);

        AcademicResearchRequest request = new AcademicResearchRequest();
        request.setConversationId("conversation-1");
        request.setMessage("针对 RAG for medical question answering，精读 1，生成 related work 草稿");
        request.setConfirmedPaperIndexes(List.of(1));

        AcademicResearchResponse response = service.executeAcademicResearch(mock(ChatModel.class), request);

        assertEquals(AcademicResearchResponse.Status.COMPLETED, response.getStatus());
        assertTrue(response.getMessage().contains("研究主题：RAG for medical question answering"));
        assertTrue(response.getMessage().contains("主题相关性"));
        assertTrue(response.getMessage().contains("直接相关"));
    }

    @Test
    void readingSynthesisDoesNotUseParseErrorAsExtractedEvidenceCardFields() throws Exception {
        AcademicSearchTools searchTools = mock(AcademicSearchTools.class);
        AcademicPaperReadingTools readingTools = mock(AcademicPaperReadingTools.class);
        AcademicPaperReadingTools scopedReadingTools = mock(AcademicPaperReadingTools.class);
        when(readingTools.scopedToConversation("conversation-1")).thenReturn(scopedReadingTools);

        AcademicPaperReadingResultDto failed = readingResult(
                "Retrieval-Augmented Generation for Medical Question Answering",
                "FAILED",
                false,
                "");
        failed.setRetryable(true);
        failed.setErrorMessage("MinerU task failed: taskId=abc, error=parsing failed");
        failed.setDowngradeNote("MinerU 解析未完成，当前只能基于摘要和元数据回答；可以重试精读。");
        when(scopedReadingTools.readAcademicPaperFromLastSearch(1)).thenReturn(failed);

        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());
        ReflectionTestUtils.setField(service, "academicSearchTools", searchTools);
        ReflectionTestUtils.setField(service, "academicPaperReadingTools", readingTools);

        AcademicResearchRequest request = new AcademicResearchRequest();
        request.setConversationId("conversation-1");
        request.setMessage("精读 1，生成方法对比表");
        request.setResearchTopic("RAG for medical question answering");
        request.setConfirmedPaperIndexes(List.of(1));

        AcademicResearchResponse response = service.executeAcademicResearch(mock(ChatModel.class), request);

        assertEquals(AcademicResearchResponse.Status.COMPLETED, response.getStatus());
        assertTrue(response.getMessage().contains("MinerU task failed"));
        assertTrue(response.getMessage().contains("未从可用论文证据中抽取到"));
        assertFalse(response.getMessage().contains("问题是 MinerU task failed"));
    }

    @Test
    void explicitNumberedReadingMessageReadsSelectedPapersWithoutStructuredIndexes() throws Exception {
        AcademicSearchTools searchTools = mock(AcademicSearchTools.class);
        AcademicPaperReadingTools readingTools = mock(AcademicPaperReadingTools.class);
        AcademicPaperReadingTools scopedReadingTools = mock(AcademicPaperReadingTools.class);
        when(readingTools.scopedToConversation("conversation-1")).thenReturn(scopedReadingTools);

        AcademicPaperReadingResultDto first = readingResult("Paper A", "READY", true, "全文证据 A");
        AcademicPaperReadingResultDto second = readingResult("Paper B", "READY", true, "全文证据 B");
        when(scopedReadingTools.readAcademicPaperFromLastSearch(1)).thenReturn(first);
        when(scopedReadingTools.readAcademicPaperFromLastSearch(2)).thenReturn(second);

        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());
        ReflectionTestUtils.setField(service, "academicSearchTools", searchTools);
        ReflectionTestUtils.setField(service, "academicPaperReadingTools", readingTools);

        AcademicResearchRequest request = new AcademicResearchRequest();
        request.setConversationId("conversation-1");
        request.setMessage("精读 1, 2，生成方法对比表和 related work 草稿");

        AcademicResearchResponse response = service.executeAcademicResearch(mock(ChatModel.class), request);

        assertEquals(AcademicResearchResponse.Status.COMPLETED, response.getStatus());
        assertEquals(List.of(1, 2), response.getReadPaperIndexes());
        assertTrue(response.getMessage().contains("全文证据 A"));
        assertTrue(response.getMessage().contains("全文证据 B"));
        verify(scopedReadingTools).readAcademicPaperFromLastSearch(1);
        verify(scopedReadingTools).readAcademicPaperFromLastSearch(2);
    }

    @Test
    void invalidConfirmedIndexAsksUserToChooseFromStoredCandidatesWithoutReading() throws Exception {
        AcademicSearchTools searchTools = mock(AcademicSearchTools.class);
        AcademicPaperReadingTools readingTools = mock(AcademicPaperReadingTools.class);
        AcademicSearchSessionStore store = new AcademicSearchSessionStore();
        store.save("conversation-1", List.of(
                searchResult("Paper A", 2024, "arXiv"),
                searchResult("Paper B", 2023, "OpenAlex")));

        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());
        ReflectionTestUtils.setField(service, "academicSearchTools", searchTools);
        ReflectionTestUtils.setField(service, "academicPaperReadingTools", readingTools);
        ReflectionTestUtils.setField(service, "academicSearchSessionStore", store);

        AcademicResearchRequest request = new AcademicResearchRequest();
        request.setConversationId("conversation-1");
        request.setMessage("精读 3，生成 related work");
        request.setConfirmedPaperIndexes(List.of(3));

        AcademicResearchResponse response = service.executeAcademicResearch(mock(ChatModel.class), request);

        assertEquals(AcademicResearchResponse.Status.NEEDS_CONFIRMATION, response.getStatus());
        assertTrue(response.getReadPaperIndexes().isEmpty());
        assertTrue(response.getMessage().contains("最近一次搜索只有 2 篇"));
        assertTrue(response.getMessage().contains("精读 1, 2"));
        verify(readingTools, never()).scopedToConversation("conversation-1");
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

    @Test
    void confirmationResponseUsesStoredCandidatesCappedByRequestMaxPapers() {
        AcademicResearchService service = new AcademicResearchService(new AcademicResearchPromptLoader());
        AcademicSearchSessionStore store = new AcademicSearchSessionStore();
        ReflectionTestUtils.setField(service, "academicSearchSessionStore", store);

        AcademicResearchRequest request = new AcademicResearchRequest();
        request.setConversationId("conversation-1");
        request.setMessage("帮我做 related work");
        request.setMaxPapers(2);

        AcademicSearchResultDto first = searchResult("Paper A", 2024, "arXiv");
        AcademicSearchResultDto second = searchResult("Paper B", 2023, "OpenAlex");
        AcademicSearchResultDto third = searchResult("Paper C", 2022, "arXiv");
        store.save("conversation-1", List.of(first, second, third));

        OverAllState state = new OverAllState(Map.of(
                "synthesis", """
                        {
                          "status": "NEEDS_CONFIRMATION",
                          "candidateCount": 6,
                          "readPaperIndexes": [],
                          "warnings": ["模型返回候选过多"],
                          "finalReport": "Paper A\\nPaper B\\nPaper C\\nPaper D\\nPaper E\\nPaper F"
                        }
                        """
        ));

        AcademicResearchResponse response = service.extractAcademicResearchResponse(request, state);

        assertEquals(AcademicResearchResponse.Status.NEEDS_CONFIRMATION, response.getStatus());
        assertEquals(2, response.getCandidateCount());
        assertTrue(response.getMessage().contains("Paper A"));
        assertTrue(response.getMessage().contains("Paper B"));
        assertFalse(response.getMessage().contains("Paper C"));
        assertTrue(response.getMessage().contains("精读 1, 2"));
    }

    private AcademicSearchResultDto searchResult(String title, int year, String source) {
        AcademicSearchResultDto result = new AcademicSearchResultDto();
        result.setTitle(title);
        result.setYear(year);
        result.setSource(source);
        result.setSummary("摘要 " + title);
        return result;
    }

    private AcademicPaperReadingResultDto readingResult(String title, String status, boolean fullTextRead, String evidence) {
        AcademicPaperReadingResultDto result = new AcademicPaperReadingResultDto();
        result.setTitle(title);
        result.setStatus(status);
        result.setFullTextRead(fullTextRead);
        result.setEvidenceMarkdown(evidence);
        return result;
    }
}
