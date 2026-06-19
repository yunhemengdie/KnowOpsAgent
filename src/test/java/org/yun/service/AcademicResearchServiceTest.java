package org.yun.service;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.test.util.ReflectionTestUtils;
import org.yun.agent.tool.AcademicPaperReadingTools;
import org.yun.agent.tool.AcademicSearchTools;
import org.yun.dto.AcademicResearchRequest;
import org.yun.dto.AcademicResearchResponse;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
}
