package org.yun.agent.tool;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.tool.annotation.Tool;
import org.yun.dto.AcademicResearchRequest;
import org.yun.dto.AcademicResearchResponse;
import org.yun.service.AcademicResearchService;
import org.yun.service.LlmChatModelFactory;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AcademicResearchToolsTest {

    @Test
    void startWorkflowDelegatesToAcademicResearchServiceWithBoundConversation() throws Exception {
        AcademicResearchService researchService = mock(AcademicResearchService.class);
        LlmChatModelFactory modelFactory = mock(LlmChatModelFactory.class);
        ChatModel chatModel = mock(ChatModel.class);
        when(modelFactory.createChatModel("glm-5.1", 0.3, 8000, 0.9)).thenReturn(chatModel);

        AcademicResearchResponse expected = AcademicResearchResponse.needsConfirmation(
                "conversation-1",
                "请确认要精读哪些编号",
                8,
                List.of("尚未进行全文精读"));
        when(researchService.executeAcademicResearch(org.mockito.Mockito.eq(chatModel), argThat(request ->
                "conversation-1".equals(request.getConversationId())
                        && "find 8 papers about RAG for medical question answering".equals(request.getMessage())
                        && "RAG for medical question answering".equals(request.getResearchTopic())
                        && request.normalizedMaxPapers() == 8
                        && request.normalizedConfirmedPaperIndexes().isEmpty()
                        && request.getOutputType() == AcademicResearchRequest.OutputType.METHOD_TABLE
        ))).thenReturn(expected);

        AcademicResearchTools tools = new AcademicResearchTools(researchService, modelFactory)
                .scopedToConversation("conversation-1");
        org.springframework.test.util.ReflectionTestUtils.setField(tools, "llmProvider", "dashscope");
        org.springframework.test.util.ReflectionTestUtils.setField(tools, "standardChatModelName", "glm-5.1");

        AcademicResearchResponse actual = tools.startAcademicResearchWorkflow(
                "find 8 papers about RAG for medical question answering",
                "RAG for medical question answering",
                8,
                List.of(),
                "METHOD_TABLE");

        assertEquals(AcademicResearchResponse.Status.NEEDS_CONFIRMATION, actual.getStatus());
        assertEquals(expected, actual);
        verify(researchService).executeAcademicResearch(org.mockito.Mockito.eq(chatModel), argThat(request ->
                "conversation-1".equals(request.getConversationId())
                        && request.normalizedConfirmedPaperIndexes().isEmpty()));
    }

    @Test
    void startWorkflowPassesConfirmedIndexesWithoutAddingAutomaticReads() throws Exception {
        AcademicResearchService researchService = mock(AcademicResearchService.class);
        LlmChatModelFactory modelFactory = mock(LlmChatModelFactory.class);
        ChatModel chatModel = mock(ChatModel.class);
        when(modelFactory.createChatModel("glm-5.1", 0.3, 8000, 0.9)).thenReturn(chatModel);

        AcademicResearchResponse expected = AcademicResearchResponse.completed(
                "conversation-1",
                "## Reading Status",
                0,
                List.of(1, 3),
                List.of());
        when(researchService.executeAcademicResearch(org.mockito.Mockito.eq(chatModel), argThat(request ->
                request.normalizedConfirmedPaperIndexes().equals(List.of(1, 3))
        ))).thenReturn(expected);

        AcademicResearchTools tools = new AcademicResearchTools(researchService, modelFactory)
                .scopedToConversation("conversation-1");
        org.springframework.test.util.ReflectionTestUtils.setField(tools, "llmProvider", "dashscope");
        org.springframework.test.util.ReflectionTestUtils.setField(tools, "standardChatModelName", "glm-5.1");

        AcademicResearchResponse actual = tools.startAcademicResearchWorkflow(
                "精读 1, 3，生成 related work",
                "RAG for medical question answering",
                8,
                List.of(1, 3),
                "RELATED_WORK");

        assertEquals(AcademicResearchResponse.Status.COMPLETED, actual.getStatus());
        assertEquals(List.of(1, 3), actual.getReadPaperIndexes());
        verify(researchService).executeAcademicResearch(org.mockito.Mockito.eq(chatModel), argThat(request ->
                request.normalizedConfirmedPaperIndexes().equals(List.of(1, 3))));
    }

    @Test
    void startWorkflowRequiresBoundConversation() {
        AcademicResearchTools tools = new AcademicResearchTools(
                mock(AcademicResearchService.class),
                mock(LlmChatModelFactory.class));

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> tools.startAcademicResearchWorkflow(
                        "帮我做 related work",
                        "LLM agents for AIOps",
                        8,
                        List.of(),
                        "RELATED_WORK"));

        assertTrue(exception.getMessage().contains("当前会话未绑定"));
    }

    @Test
    void startWorkflowIsExposedAsSingleAcademicResearchTool() throws Exception {
        Method method = AcademicResearchTools.class.getMethod(
                "startAcademicResearchWorkflow",
                String.class,
                String.class,
                Integer.class,
                List.class,
                String.class);

        assertEquals("startAcademicResearchWorkflow", method.getName());
        assertTrue(method.getAnnotation(Tool.class).description().contains("multi-paper academic research"));
    }
}
