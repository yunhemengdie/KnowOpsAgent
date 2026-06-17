package org.yun.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.yun.dto.AcademicPaperReadingRequest;
import org.yun.dto.AcademicPaperReadingResultDto;
import org.yun.service.academic.AcademicPaperReadingService;

@RestController
@RequestMapping("/api/academic/papers")
public class AcademicPaperReadingController {

    private final AcademicPaperReadingService readingService;

    public AcademicPaperReadingController(AcademicPaperReadingService readingService) {
        this.readingService = readingService;
    }

    @PostMapping("/read")
    public ResponseEntity<ChatController.ApiResponse<AcademicPaperReadingResultDto>> readFromLastSearch(
            @RequestBody AcademicPaperReadingRequest request) {
        if (request == null || request.getConversationId() == null || request.getConversationId().isBlank()) {
            return ResponseEntity.ok(ChatController.ApiResponse.error("conversationId 不能为空"));
        }
        if (request.getIndex() == null || request.getIndex() < 1) {
            return ResponseEntity.ok(ChatController.ApiResponse.error("index 必须是从 1 开始的论文编号"));
        }
        return ResponseEntity.ok(ChatController.ApiResponse.success(
                readingService.readFromLastSearch(request.getConversationId(), request.getIndex())));
    }
}
