package org.yun.controller;

import org.yun.chat.service.ChatConversationService;
import org.yun.document.service.DocumentProcessService;
import org.yun.dto.ResearchFeedItemDto;
import org.yun.service.ResearchFeedService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 最近一周养殖智能化相关：arXiv 论文 + GitHub 仓库聚合 + 导入到会话。
 */
@RestController
@RequestMapping("/api/research-feed")
public class ResearchFeedController {

    private static final Logger logger = LoggerFactory.getLogger(ResearchFeedController.class);
    private static final String DEFAULT_USER_ID = "user_001";

    @Autowired
    private ResearchFeedService researchFeedService;

    @Autowired
    private DocumentProcessService documentProcessService;

    @Autowired
    private ChatConversationService chatConversationService;

    @PostMapping("/start")
    public ResponseEntity<ChatController.ApiResponse<Map<String, Object>>> start() {
        try {
            Map<String, Object> data = researchFeedService.startFeed();
            if (Boolean.FALSE.equals(data.get("ok"))) {
                return ResponseEntity.ok(ChatController.ApiResponse.error(
                        String.valueOf(data.getOrDefault("error", "unknown"))));
            }
            return ResponseEntity.ok(ChatController.ApiResponse.success(data));
        } catch (Exception e) {
            logger.error("research-feed start failed", e);
            return ResponseEntity.ok(ChatController.ApiResponse.error(e.getMessage()));
        }
    }

    @GetMapping("/cached")
    public ResponseEntity<ChatController.ApiResponse<Map<String, Object>>> cached() {
        try {
            return ResponseEntity.ok(ChatController.ApiResponse.success(researchFeedService.cachedFeed()));
        } catch (Exception e) {
            logger.error("research-feed cached failed", e);
            return ResponseEntity.ok(ChatController.ApiResponse.error(e.getMessage()));
        }
    }

    @PostMapping("/more")
    public ResponseEntity<ChatController.ApiResponse<Map<String, Object>>> more(
            @RequestBody Map<String, String> body) {
        try {
            String sessionId = body != null ? body.get("sessionId") : null;
            Map<String, Object> data = researchFeedService.more(sessionId);
            if (Boolean.FALSE.equals(data.get("ok"))) {
                return ResponseEntity.ok(ChatController.ApiResponse.error(
                        String.valueOf(data.getOrDefault("error", "unknown"))));
            }
            return ResponseEntity.ok(ChatController.ApiResponse.success(data));
        } catch (Exception e) {
            logger.error("research-feed more failed", e);
            return ResponseEntity.ok(ChatController.ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * 批量导入选中的文献到指定会话（或新建会话）。
     * 请求体: { "items": [...], "conversationId": "xxx" or null, "userId": "xxx", "parsePdf": true/false }
     */
    @PostMapping("/import")
    public ResponseEntity<ChatController.ApiResponse<Map<String, Object>>> importToConversation(
            @RequestBody ImportRequest request) {
        try {
            if (request.getItems() == null || request.getItems().isEmpty()) {
                return ResponseEntity.ok(ChatController.ApiResponse.error("未选择任何文献"));
            }

            String userId = request.getUserId();
            if (userId == null || userId.isBlank()) {
                userId = DEFAULT_USER_ID;
            }

            String conversationId = request.getConversationId();
            if (conversationId == null || conversationId.isBlank()) {
                // 新建会话
                conversationId = chatConversationService.createConversation(
                        userId, "论文导入 - 养殖智能化");
            }

            int importedCount = 0;
            for (ResearchFeedItemDto item : request.getItems()) {
                try {
                    // 始终先以摘要文本导入，确保论文立即可用
                    String content = buildDocumentContent(item);
                    String fileName = sanitizeFileName(item.getTitle()) + ".md";
                    documentProcessService.uploadFromText(fileName, content, conversationId);
                    importedCount++;

                    // 如果开启 PDF 解析且有 PDF URL，后台异步增强（失败不影响已导入的摘要）
                    if (request.isParsePdf() && "arXiv".equals(item.getSource()) && item.getPdfUrl() != null) {
                        try {
                            documentProcessService.uploadPdfByUrl(item.getPdfUrl(), item.getTitle(), conversationId);
                        } catch (Exception pdfEx) {
                            logger.warn("PDF 全文解析提交失败（摘要已导入）: title={}, error={}",
                                    item.getTitle(), pdfEx.getMessage());
                        }
                    }
                } catch (Exception e) {
                    logger.warn("导入文献失败: title={}, error={}", item.getTitle(), e.getMessage());
                }
            }

            return ResponseEntity.ok(ChatController.ApiResponse.success(Map.of(
                    "ok", true,
                    "conversationId", conversationId,
                    "importedCount", importedCount,
                    "totalRequested", request.getItems().size(),
                    "parsePdf", request.isParsePdf()
            )));
        } catch (Exception e) {
            logger.error("research-feed import failed", e);
            return ResponseEntity.ok(ChatController.ApiResponse.error(e.getMessage()));
        }
    }

    private String buildDocumentContent(ResearchFeedItemDto item) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(item.getTitle() != null ? item.getTitle() : "Untitled").append("\n\n");
        sb.append("- 来源: ").append(item.getSource() != null ? item.getSource() : "Unknown").append("\n");
        sb.append("- 链接: ").append(item.getUrl() != null ? item.getUrl() : "").append("\n");
        if (item.getPublishedAt() != null && !item.getPublishedAt().isBlank()) {
            sb.append("- 发布时间: ").append(item.getPublishedAt()).append("\n");
        }
        sb.append("\n## 摘要\n\n");
        sb.append(item.getSummary() != null ? item.getSummary() : "无摘要");
        sb.append("\n");
        return sb.toString();
    }

    private String sanitizeFileName(String title) {
        if (title == null || title.isBlank()) {
            return "paper-" + System.currentTimeMillis();
        }
        // 移除文件名非法字符，截断过长标题
        String safe = title.replaceAll("[\\\\/:*?\"<>|]", "").trim();
        if (safe.length() > 80) {
            safe = safe.substring(0, 80);
        }
        return safe.isBlank() ? "paper-" + System.currentTimeMillis() : safe;
    }

    @lombok.Getter
    @lombok.Setter
    public static class ImportRequest {
        private List<ResearchFeedItemDto> items;
        private String conversationId;
        private String userId;
        private boolean parsePdf;
    }
}
