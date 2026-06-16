package org.yun.intent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.yun.document.DocumentContext;
import org.yun.service.ChatService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class AcademicSearchIntentRecognitionTest {

    @Test
    void academicSearchQuestionShouldNotBeGeneralChat() throws Exception {
        IntentRecognitionService service = new IntentRecognitionService(new StubChatService(), new ObjectMapper());
        ReflectionTestUtils.setField(service, "intentPrompt", new ByteArrayResource("""
                最近对话历史：
                %s

                当前会话文档上下文：
                %s

                用户最新问题：
                %s
                """.getBytes(StandardCharsets.UTF_8)));

        IntentRecognitionResult result = service.recognize(
                "帮我找最近关于智能养殖行为识别的论文", List.of(), DocumentContext.empty());

        assertEquals(IntentType.ACADEMIC_SEARCH, result.getIntentType());
        assertFalse(result.isRelated());
    }

    @Test
    void academicSurveyAndPaperRecommendationShouldRouteToAcademicSearch() throws Exception {
        IntentRecognitionService service = new IntentRecognitionService(new StubChatService(), new ObjectMapper());
        ReflectionTestUtils.setField(service, "intentPrompt", new ByteArrayResource("""
                最近对话历史：
                %s

                当前会话文档上下文：
                %s

                用户最新问题：
                %s
                """.getBytes(StandardCharsets.UTF_8)));

        IntentRecognitionResult result = service.recognize(
                "帮我找几篇行为识别方向的 survey 和 related work", List.of(), DocumentContext.empty());

        assertEquals(IntentType.ACADEMIC_SEARCH, result.getIntentType());
        assertFalse(result.isRelated());
    }

    @Test
    void nonAcademicWritingRequestShouldRouteToGeneralChat() throws Exception {
        IntentRecognitionService service = new IntentRecognitionService(new StubChatService(), new ObjectMapper());
        ReflectionTestUtils.setField(service, "intentPrompt", new ByteArrayResource("""
                最近对话历史：
                %s

                当前会话文档上下文：
                %s

                用户最新问题：
                %s
                """.getBytes(StandardCharsets.UTF_8)));

        IntentRecognitionResult result = service.recognize(
                "帮我写一段会议通知", List.of(), DocumentContext.empty());

        assertEquals(IntentType.GENERAL_CHAT, result.getIntentType());
        assertFalse(result.isRelated());
    }

    private static final class StubChatService extends ChatService {
        @Override
        public ChatModel createChatModel(String modelName, double temperature, int maxToken, double topP) {
            return new StubChatModel();
        }
    }

    private static final class StubChatModel implements ChatModel {
        @Override
        public String call(String prompt) {
            if (prompt.contains("论文") || prompt.contains("survey") || prompt.contains("related work")) {
                return """
                    {
                      "reasoning":"用户请求论文搜索。",
                      "related":false,
                      "intent":"ACADEMIC_SEARCH",
                      "secondaryIntents":[],
                      "confidence":0.95,
                      "entities":{"service":null,"alertName":null,"logTopic":null,"timeRange":null,"metricName":null,"namespace":null,"instance":null,"extra":{}}
                    }
                    """;
            }
            return """
                    {
                      "reasoning":"用户请求普通写作任务。",
                      "related":false,
                      "intent":"GENERAL_CHAT",
                      "secondaryIntents":[],
                      "confidence":0.95,
                      "entities":{"service":null,"alertName":null,"logTopic":null,"timeRange":null,"metricName":null,"namespace":null,"instance":null,"extra":{}}
                    }
                    """;
        }

        @Override
        public org.springframework.ai.chat.model.ChatResponse call(org.springframework.ai.chat.prompt.Prompt prompt) {
            throw new UnsupportedOperationException();
        }
    }
}
