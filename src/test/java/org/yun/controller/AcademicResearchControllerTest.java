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
