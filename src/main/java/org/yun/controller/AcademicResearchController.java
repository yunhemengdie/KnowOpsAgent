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
