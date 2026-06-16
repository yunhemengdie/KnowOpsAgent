package org.yun.intent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.yun.document.DocumentContext;
import org.yun.service.ChatService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@Service
public class IntentRecognitionService {

    private static final Logger logger = LoggerFactory.getLogger(IntentRecognitionService.class);

    private final ChatService chatService;
    private final ObjectMapper objectMapper;

    @Value("classpath:prompts/intent-recognition-prompt.txt")
    private Resource intentPrompt;

    @Value("${intent-recognition.model}")
    private String model;

    public IntentRecognitionService(ChatService chatService, ObjectMapper objectMapper) {
        this.chatService = chatService;
        this.objectMapper = objectMapper;
    }

    public IntentRecognitionResult recognize(String question, List<Map<String, String>> history) {
        return recognize(question, history, DocumentContext.empty());
    }

    public IntentRecognitionResult recognize(String question, List<Map<String, String>> history,
                                             DocumentContext documentContext) {
        if (question == null || question.isBlank()) {
            return IntentRecognitionResult.fallback("用户问题为空，使用通用问答兜底。");
        }

        try {
            ChatModel chatModel = chatService.createChatModel(model, 0.1, 1200, 0.8);
            String response = chatModel.call(buildPrompt(question, history, documentContext));
            IntentRecognitionResult result = applyDocumentContextFallback(
                    question, parseResponse(response), documentContext);
            logger.info("意图识别完成: intent={}, confidence={}, related={}, question={}",
                    result.getIntent(), result.getConfidence(), result.isRelated(), question);
            return result;
        } catch (Exception e) {
            logger.warn("意图识别失败，降级为 GENERAL_CHAT: {}", e.getMessage(), e);
            return IntentRecognitionResult.fallback("意图识别失败：" + e.getMessage());
        }
    }

    String buildPrompt(String question, List<Map<String, String>> history) throws Exception {
        return buildPrompt(question, history, DocumentContext.empty());
    }

    String buildPrompt(String question, List<Map<String, String>> history,
                       DocumentContext documentContext) throws Exception {
        String template = intentPrompt.getContentAsString(StandardCharsets.UTF_8);
        DocumentContext safeContext = documentContext == null ? DocumentContext.empty() : documentContext;
        return template.formatted(formatHistory(history), safeContext.toPromptText(), question);
    }

    IntentRecognitionResult applyDocumentContextFallback(String question,
                                                         IntentRecognitionResult result,
                                                         DocumentContext documentContext) {
        DocumentContext safeContext = documentContext == null ? DocumentContext.empty() : documentContext;
        if (result == null || !safeContext.hasSearchableDocuments()
                || result.getIntentType() != IntentType.GENERAL_CHAT
                || !isDocumentDirectedQuestion(question)) {
            return result;
        }

        result.setIntent(IntentType.INTERNAL_DOCS.name());
        result.setRelated(true);
        result.setConfidence(Math.max(result.getConfidence(), 0.85));
        result.setReasoning("当前会话存在上传文档，问题指向文档内容。");
        result.normalize();
        return result;
    }

    private boolean isDocumentDirectedQuestion(String question) {
        if (question == null || question.isBlank()) {
            return false;
        }
        String normalized = question.toLowerCase();
        return List.of("文件", "文档", "资料", "作业", "大作业", "要求", "内容", "总结",
                        "概括", "讲什么", "要干什么", "怎么做", "怎么完成")
                .stream()
                .anyMatch(normalized::contains);
    }

    String formatHistory(List<Map<String, String>> history) {
        if (history == null || history.isEmpty()) {
            return "无";
        }

        StringBuilder builder = new StringBuilder();
        int start = Math.max(0, history.size() - 6);
        for (int i = start; i < history.size(); i++) {
            Map<String, String> message = history.get(i);
            String role = message.getOrDefault("role", "unknown");
            String content = message.getOrDefault("content", "");
            if (!content.isBlank()) {
                builder.append(role).append(": ").append(content).append('\n');
            }
        }
        return builder.isEmpty() ? "无" : builder.toString().trim();
    }

    IntentRecognitionResult parseResponse(String response) throws Exception {
        String json = extractJson(response);
        IntentRecognitionResult result = objectMapper.readValue(json, IntentRecognitionResult.class);
        result.normalize();
        return result;
    }

    String extractJson(String response) {
        if (response == null || response.isBlank()) {
            throw new IllegalArgumentException("LLM 返回为空");
        }

        String cleaned = response.trim();
        if (cleaned.startsWith("```")) {
            cleaned = cleaned.replaceFirst("^```(?:json)?\\s*", "")
                    .replaceFirst("\\s*```$", "")
                    .trim();
        }

        int start = cleaned.indexOf('{');
        int end = cleaned.lastIndexOf('}');
        if (start < 0 || end < start) {
            throw new IllegalArgumentException("LLM 未返回 JSON: " + response);
        }
        return cleaned.substring(start, end + 1);
    }
}
