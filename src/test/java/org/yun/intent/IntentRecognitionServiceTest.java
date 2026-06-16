package org.yun.intent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.yun.document.DocumentContext;
import org.yun.service.ChatService;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class IntentRecognitionServiceTest {

    private final IntentRecognitionService service = new IntentRecognitionService(null, new ObjectMapper());

    @Test
    void parsesPlainJsonResponse() throws Exception {
        IntentRecognitionResult result = service.parseResponse("""
                {"reasoning":"查告警","related":true,"intent":"METRICS_ALERTS","confidence":0.9,"entities":{"service":null,"alertName":null,"logTopic":null,"timeRange":null,"metricName":null,"namespace":null,"instance":null,"extra":{}}}
                """);

        assertEquals(IntentType.METRICS_ALERTS.name(), result.getIntent());
        assertEquals(0.9, result.getConfidence());
    }

    @Test
    void parsesSecondaryIntentsForMixedToolQuestions() throws Exception {
        IntentRecognitionResult result = service.parseResponse("""
                {"reasoning":"查告警并解释含义","related":true,"intent":"METRICS_ALERTS","secondaryIntents":["INTERNAL_DOCS","UNKNOWN","INTERNAL_DOCS"],"confidence":0.96,"entities":{"service":null,"alertName":null,"logTopic":null,"timeRange":null,"metricName":null,"namespace":null,"instance":null,"extra":{}}}
                """);

        assertEquals(IntentType.METRICS_ALERTS.name(), result.getIntent());
        assertEquals(List.of(IntentType.INTERNAL_DOCS.name()), result.getSecondaryIntents());
        assertEquals(List.of(IntentType.INTERNAL_DOCS), result.getSecondaryIntentTypes());
    }

    @Test
    void extractsJsonFromMarkdownFence() throws Exception {
        IntentRecognitionResult result = service.parseResponse("""
                ```json
                {"reasoning":"查日志","related":true,"intent":"LOG_QUERY","confidence":0.8,"entities":null}
                ```
                """);

        assertEquals(IntentType.LOG_QUERY.name(), result.getIntent());
        assertEquals(0.8, result.getConfidence());
    }

    @Test
    void rejectsEmptyResponse() {
        assertThrows(IllegalArgumentException.class, () -> service.extractJson(""));
    }

    @Test
    void documentQuestionFallsBackToInternalDocsWhenSessionHasSearchableDocument() {
        IntentRecognitionResult result = IntentRecognitionResult.fallback("model chose chat");
        result.setConfidence(0.95);

        IntentRecognitionResult fixed = service.applyDocumentContextFallback(
                "大作业要干什么",
                result,
                new DocumentContext(true, true, List.of("课程大作业要求.pdf"))
        );

        assertEquals(IntentType.INTERNAL_DOCS.name(), fixed.getIntent());
        assertEquals(true, fixed.isRelated());
        assertEquals(0.95, fixed.getConfidence());
        assertEquals("当前会话存在上传文档，问题指向文档内容。", fixed.getReasoning());
    }

    @Test
    void documentQuestionStaysGeneralChatWithoutSearchableDocument() {
        IntentRecognitionResult result = IntentRecognitionResult.fallback("model chose chat");
        result.setConfidence(0.95);

        IntentRecognitionResult fixed = service.applyDocumentContextFallback(
                "大作业要干什么",
                result,
                DocumentContext.empty()
        );

        assertEquals(IntentType.GENERAL_CHAT.name(), fixed.getIntent());
        assertEquals(false, fixed.isRelated());
        assertEquals(0.95, fixed.getConfidence());
    }

    @Test
    void nonDocumentQuestionStaysGeneralChatEvenWithSearchableDocument() {
        IntentRecognitionResult result = IntentRecognitionResult.fallback("model chose chat");
        result.setConfidence(0.95);

        IntentRecognitionResult fixed = service.applyDocumentContextFallback(
                "帮我写一段会议通知",
                result,
                new DocumentContext(true, true, List.of("课程大作业要求.pdf"))
        );

        assertEquals(IntentType.GENERAL_CHAT.name(), fixed.getIntent());
        assertEquals(false, fixed.isRelated());
        assertEquals(0.95, fixed.getConfidence());
    }

    @Test
    void promptIncludesDocumentContextAndTitles() throws Exception {
        IntentRecognitionService localService = new IntentRecognitionService(null, new ObjectMapper());
        ReflectionTestUtils.setField(localService, "intentPrompt", new ByteArrayResource("""
                最近对话历史：
                %s

                当前会话文档上下文：
                %s

                用户最新问题：
                %s
                """.getBytes(java.nio.charset.StandardCharsets.UTF_8)));

        String prompt = localService.buildPrompt(
                "大作业要干什么",
                List.of(),
                new DocumentContext(true, true, List.of("课程大作业要求.pdf"))
        );

        org.junit.jupiter.api.Assertions.assertTrue(prompt.contains("当前会话文档上下文"));
        org.junit.jupiter.api.Assertions.assertTrue(prompt.contains("课程大作业要求.pdf"));
    }
}
