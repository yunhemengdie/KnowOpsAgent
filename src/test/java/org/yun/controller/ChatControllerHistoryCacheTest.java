package org.yun.controller;

import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.streaming.OutputType;
import com.alibaba.cloud.ai.graph.streaming.StreamingOutput;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.yun.chat.dto.ChatMessageResponse;
import org.yun.chat.entity.ChatConversation;
import org.yun.chat.entity.ChatMessage;
import org.yun.chat.service.ChatConversationService;
import org.yun.chat.service.ChatHistoryCacheService;
import org.yun.chat.service.ChatMessageService;
import org.yun.chat.service.ChatReferenceResponseAssembler;
import org.yun.chat.service.ChatReferenceCollector;
import org.yun.document.DocumentContext;
import org.yun.document.constant.DocumentStatus;
import org.yun.document.entity.KnowledgeDocument;
import org.yun.document.service.KnowledgeDocumentService;
import org.yun.intent.IntentRecognitionResult;
import org.yun.intent.IntentRecognitionService;
import org.yun.service.ChatService;
import org.yun.service.RewriteContext;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatControllerHistoryCacheTest {

    @Test
    void streamErrorHandlerDoesNotThrowWhenEmitterAlreadyCompleted() throws Exception {
        ChatController controller = new ChatController();
        ChatReferenceCollector referenceCollector = mock(ChatReferenceCollector.class);
        ChatHistoryCacheService historyCacheService = mock(ChatHistoryCacheService.class);
        ReflectionTestUtils.setField(controller, "chatReferenceCollector", referenceCollector);
        ReflectionTestUtils.setField(controller, "chatHistoryCacheService", historyCacheService);

        SseEmitter emitter = new SseEmitter();
        emitter.complete();
        Object context = conversationContext("conversation-1", "assistant-1");

        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(
                controller,
                "handleStreamError",
                new RuntimeException("upstream failed"),
                context,
                emitter));

        verify(referenceCollector).clear("assistant-1");
        verify(historyCacheService).deleteHistory("conversation-1");
    }

    @Test
    void streamOutputHandlerDoesNotThrowWhenEmitterAlreadyCompleted() {
        ChatController controller = new ChatController();
        SseEmitter emitter = new SseEmitter();
        emitter.complete();

        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(
                controller,
                "handleStreamOutput",
                new StreamingOutput<>(
                        new AssistantMessage("chunk"),
                        "node",
                        "task",
                        new OverAllState(),
                        OutputType.AGENT_MODEL_STREAMING),
                new StringBuilder(),
                emitter));
    }

    @Test
    void historyEndpointsReturnHydratedMessageResponses() {
        ChatController controller = new ChatController();
        ChatMessageService messageService = mock(ChatMessageService.class);
        ChatReferenceResponseAssembler responseAssembler = mock(ChatReferenceResponseAssembler.class);
        ReflectionTestUtils.setField(controller, "chatMessageService", messageService);
        ReflectionTestUtils.setField(controller, "chatReferenceResponseAssembler", responseAssembler);

        ChatMessage dbMessage = new ChatMessage();
        ChatMessageResponse hydrated = new ChatMessageResponse();
        hydrated.setMessageId("assistant-1");
        List<ChatMessage> dbMessages = List.of(dbMessage);
        List<ChatMessageResponse> hydratedMessages = List.of(hydrated);
        when(messageService.getMessagesByConversationId("conversation-1")).thenReturn(dbMessages);
        when(responseAssembler.toMessageResponses(dbMessages)).thenReturn(hydratedMessages);

        assertSame(hydratedMessages, controller.listMessages("conversation-1").getBody().getData());
        assertSame(hydratedMessages, controller.listHistory("conversation-1").getBody().getData());
    }

    @Test
    void chatRejectsUnknownExternalConversationIdBeforeSavingMessages() {
        ChatController controller = new ChatController();
        ChatConversationService conversationService = mock(ChatConversationService.class);
        ChatMessageService messageService = mock(ChatMessageService.class);
        ChatHistoryCacheService historyCacheService = mock(ChatHistoryCacheService.class);
        ChatReferenceCollector referenceCollector = mock(ChatReferenceCollector.class);

        ReflectionTestUtils.setField(controller, "chatConversationService", conversationService);
        ReflectionTestUtils.setField(controller, "chatMessageService", messageService);
        ReflectionTestUtils.setField(controller, "chatHistoryCacheService", historyCacheService);
        ReflectionTestUtils.setField(controller, "chatReferenceCollector", referenceCollector);

        when(conversationService.getByConversationId("external-missing")).thenReturn(null);

        ChatController.ChatRequest request = new ChatController.ChatRequest();
        request.setConversationId("external-missing");
        request.setQuestion("帮我做 RAG related work");

        var response = controller.chat(request);

        org.junit.jupiter.api.Assertions.assertEquals(200, response.getBody().getCode());
        org.junit.jupiter.api.Assertions.assertFalse(response.getBody().getData().isSuccess());
        org.junit.jupiter.api.Assertions.assertEquals("会话不存在，请先创建会话或不传 conversationId。",
                response.getBody().getData().getErrorMessage());
        verify(messageService, never()).saveUserMessage(any(), any());
        verify(messageService, never()).saveAssistantMessage(any());
        verify(historyCacheService, never()).getHistory(any());
        verify(referenceCollector, never()).start(any());
    }

    @Test
    void chatUsesRedisHistoryAndRefreshesCacheAfterAnswer() throws Exception {
        ChatController controller = new ChatController();
        ChatService chatService = mock(ChatService.class);
        ChatConversationService conversationService = mock(ChatConversationService.class);
        ChatMessageService messageService = mock(ChatMessageService.class);
        ChatReferenceCollector referenceCollector = mock(ChatReferenceCollector.class);
        IntentRecognitionService intentRecognitionService = mock(IntentRecognitionService.class);
        ChatHistoryCacheService historyCacheService = mock(ChatHistoryCacheService.class);
        KnowledgeDocumentService knowledgeDocumentService = mock(KnowledgeDocumentService.class);

        ReflectionTestUtils.setField(controller, "chatService", chatService);
        ReflectionTestUtils.setField(controller, "chatConversationService", conversationService);
        ReflectionTestUtils.setField(controller, "chatMessageService", messageService);
        ReflectionTestUtils.setField(controller, "chatReferenceCollector", referenceCollector);
        ReflectionTestUtils.setField(controller, "intentRecognitionService", intentRecognitionService);
        ReflectionTestUtils.setField(controller, "chatHistoryCacheService", historyCacheService);
        ReflectionTestUtils.setField(controller, "knowledgeDocumentService", knowledgeDocumentService);

        List<Map<String, String>> cachedHistory = List.of(
                Map.of("role", "user", "content", "之前有哪些告警"),
                Map.of("role", "assistant", "content", "HighCPUUsage")
        );
        List<Map<String, String>> refreshedHistory = List.of(
                Map.of("role", "user", "content", "之前有哪些告警"),
                Map.of("role", "assistant", "content", "HighCPUUsage"),
                Map.of("role", "user", "content", "帮我分析原因"),
                Map.of("role", "assistant", "content", "需要结合日志和指标分析")
        );

        ChatModel chatModel = mock(ChatModel.class);
        ReactAgent agent = mock(ReactAgent.class);
        IntentRecognitionResult intentResult = IntentRecognitionResult.fallback("test");

        when(conversationService.getByConversationId("conversation-1")).thenReturn(existingConversation());
        when(historyCacheService.getHistory("conversation-1")).thenReturn(Optional.of(cachedHistory));
        when(knowledgeDocumentService.list(any(Wrapper.class))).thenReturn(List.of());
        when(messageService.saveAssistantMessage("conversation-1")).thenReturn("assistant-1");
        when(chatService.createStandardChatModel()).thenReturn(chatModel);
        when(chatService.getStandardChatModelName()).thenReturn("glm-5.1");
        when(intentRecognitionService.recognize(eq("帮我分析原因"), eq(cachedHistory), any(DocumentContext.class)))
                .thenReturn(intentResult);
        when(chatService.buildSystemPrompt(eq(cachedHistory), eq(intentResult), eq(false), any(DocumentContext.class)))
                .thenReturn("system prompt");
        when(chatService.createReactAgent(eq(chatModel), eq("system prompt"), eq("assistant-1"),
                any(RewriteContext.class), eq(false), eq("conversation-1")))
                .thenReturn(agent);
        when(chatService.executeChat(agent, "帮我分析原因")).thenReturn("需要结合日志和指标分析");
        when(referenceCollector.finish("assistant-1")).thenReturn(List.of());
        when(historyCacheService.appendTurn(cachedHistory, "帮我分析原因", "需要结合日志和指标分析", 6))
                .thenReturn(refreshedHistory);

        ChatController.ChatRequest request = new ChatController.ChatRequest();
        request.setConversationId("conversation-1");
        request.setQuestion("帮我分析原因");

        controller.chat(request);

        verify(messageService, never()).getRecentMessages(any(), eq(6));
        verify(historyCacheService).putHistory("conversation-1", refreshedHistory, 6);
        verify(messageService).updateAssistantMessage(eq("assistant-1"), eq("需要结合日志和指标分析"),
                eq(List.of()), anyInt(), eq("glm-5.1"));
        verify(conversationService).touchConversation("conversation-1");
    }

    @Test
    void chatFallsBackToDbHistoryAndBackfillsRedisOnCacheMiss() throws Exception {
        ChatController controller = new ChatController();
        ChatService chatService = mock(ChatService.class);
        ChatConversationService conversationService = mock(ChatConversationService.class);
        ChatMessageService messageService = mock(ChatMessageService.class);
        ChatReferenceCollector referenceCollector = mock(ChatReferenceCollector.class);
        IntentRecognitionService intentRecognitionService = mock(IntentRecognitionService.class);
        ChatHistoryCacheService historyCacheService = mock(ChatHistoryCacheService.class);
        KnowledgeDocumentService knowledgeDocumentService = mock(KnowledgeDocumentService.class);

        ReflectionTestUtils.setField(controller, "chatService", chatService);
        ReflectionTestUtils.setField(controller, "chatConversationService", conversationService);
        ReflectionTestUtils.setField(controller, "chatMessageService", messageService);
        ReflectionTestUtils.setField(controller, "chatReferenceCollector", referenceCollector);
        ReflectionTestUtils.setField(controller, "intentRecognitionService", intentRecognitionService);
        ReflectionTestUtils.setField(controller, "chatHistoryCacheService", historyCacheService);
        ReflectionTestUtils.setField(controller, "knowledgeDocumentService", knowledgeDocumentService);

        List<ChatMessage> dbMessages = List.of(new ChatMessage());
        List<Map<String, String>> dbHistory = List.of(Map.of("role", "user", "content", "查告警"));
        List<Map<String, String>> refreshedHistory = List.of(
                Map.of("role", "user", "content", "查告警"),
                Map.of("role", "user", "content", "继续"),
                Map.of("role", "assistant", "content", "回答")
        );

        ChatModel chatModel = mock(ChatModel.class);
        ReactAgent agent = mock(ReactAgent.class);
        IntentRecognitionResult intentResult = IntentRecognitionResult.fallback("test");

        when(conversationService.getByConversationId("conversation-1")).thenReturn(existingConversation());
        when(historyCacheService.getHistory("conversation-1")).thenReturn(Optional.empty());
        when(messageService.getRecentMessages("conversation-1", 6)).thenReturn(dbMessages);
        when(messageService.toPromptHistory(dbMessages)).thenReturn(dbHistory);
        when(knowledgeDocumentService.list(any(Wrapper.class))).thenReturn(List.of());
        when(messageService.saveAssistantMessage("conversation-1")).thenReturn("assistant-1");
        when(chatService.createStandardChatModel()).thenReturn(chatModel);
        when(chatService.getStandardChatModelName()).thenReturn("glm-5.1");
        when(intentRecognitionService.recognize(eq("继续"), eq(dbHistory), any(DocumentContext.class)))
                .thenReturn(intentResult);
        when(chatService.buildSystemPrompt(eq(dbHistory), eq(intentResult), eq(false), any(DocumentContext.class)))
                .thenReturn("system prompt");
        when(chatService.createReactAgent(eq(chatModel), eq("system prompt"), eq("assistant-1"),
                any(RewriteContext.class), eq(false), eq("conversation-1")))
                .thenReturn(agent);
        when(chatService.executeChat(agent, "继续")).thenReturn("回答");
        when(referenceCollector.finish("assistant-1")).thenReturn(List.of());
        when(historyCacheService.appendTurn(dbHistory, "继续", "回答", 6)).thenReturn(refreshedHistory);

        ChatController.ChatRequest request = new ChatController.ChatRequest();
        request.setConversationId("conversation-1");
        request.setQuestion("继续");

        controller.chat(request);

        org.mockito.InOrder inOrder = inOrder(historyCacheService);
        verify(messageService).getRecentMessages("conversation-1", 6);
        inOrder.verify(historyCacheService).putHistory("conversation-1", dbHistory, 6);
        inOrder.verify(historyCacheService).putHistory("conversation-1", refreshedHistory, 6);
    }

    @Test
    void chatPassesSessionDocumentContextToIntentRecognitionAndAgent() throws Exception {
        ChatController controller = new ChatController();
        ChatService chatService = mock(ChatService.class);
        ChatConversationService conversationService = mock(ChatConversationService.class);
        ChatMessageService messageService = mock(ChatMessageService.class);
        ChatReferenceCollector referenceCollector = mock(ChatReferenceCollector.class);
        IntentRecognitionService intentRecognitionService = mock(IntentRecognitionService.class);
        ChatHistoryCacheService historyCacheService = mock(ChatHistoryCacheService.class);
        KnowledgeDocumentService knowledgeDocumentService = mock(KnowledgeDocumentService.class);

        ReflectionTestUtils.setField(controller, "chatService", chatService);
        ReflectionTestUtils.setField(controller, "chatConversationService", conversationService);
        ReflectionTestUtils.setField(controller, "chatMessageService", messageService);
        ReflectionTestUtils.setField(controller, "chatReferenceCollector", referenceCollector);
        ReflectionTestUtils.setField(controller, "intentRecognitionService", intentRecognitionService);
        ReflectionTestUtils.setField(controller, "chatHistoryCacheService", historyCacheService);
        ReflectionTestUtils.setField(controller, "knowledgeDocumentService", knowledgeDocumentService);

        List<Map<String, String>> cachedHistory = List.of();
        KnowledgeDocument document = new KnowledgeDocument();
        document.setDocTitle("课程大作业要求.pdf");
        document.setStatus(DocumentStatus.VECTOR_STORED);

        ChatModel chatModel = mock(ChatModel.class);
        ReactAgent agent = mock(ReactAgent.class);
        IntentRecognitionResult intentResult = IntentRecognitionResult.fallback("test");

        when(conversationService.getByConversationId("conversation-1")).thenReturn(existingConversation());
        when(historyCacheService.getHistory("conversation-1")).thenReturn(Optional.of(cachedHistory));
        when(knowledgeDocumentService.list(any(Wrapper.class))).thenReturn(List.of(document));
        when(messageService.saveAssistantMessage("conversation-1")).thenReturn("assistant-1");
        when(chatService.createStandardChatModel()).thenReturn(chatModel);
        when(chatService.getStandardChatModelName()).thenReturn("glm-5.1");
        when(intentRecognitionService.recognize(eq("大作业要干什么"), eq(cachedHistory), any(DocumentContext.class)))
                .thenReturn(intentResult);
        when(chatService.buildSystemPrompt(eq(cachedHistory), eq(intentResult), eq(false), any(DocumentContext.class)))
                .thenReturn("system prompt");
        when(chatService.createReactAgent(eq(chatModel), eq("system prompt"), eq("assistant-1"),
                any(RewriteContext.class), eq(false), eq("conversation-1")))
                .thenReturn(agent);
        when(chatService.executeChat(agent, "大作业要干什么")).thenReturn("请按文档要求完成大作业");
        when(referenceCollector.finish("assistant-1")).thenReturn(List.of());
        when(historyCacheService.appendTurn(cachedHistory, "大作业要干什么", "请按文档要求完成大作业", 6))
                .thenReturn(List.of());

        ChatController.ChatRequest request = new ChatController.ChatRequest();
        request.setConversationId("conversation-1");
        request.setQuestion("大作业要干什么");

        controller.chat(request);

        org.mockito.ArgumentCaptor<DocumentContext> contextCaptor =
                org.mockito.ArgumentCaptor.forClass(DocumentContext.class);
        verify(intentRecognitionService).recognize(eq("大作业要干什么"), eq(cachedHistory), contextCaptor.capture());
        DocumentContext documentContext = contextCaptor.getValue();
        org.junit.jupiter.api.Assertions.assertTrue(documentContext.hasSessionDocuments());
        org.junit.jupiter.api.Assertions.assertTrue(documentContext.hasSearchableDocuments());
        org.junit.jupiter.api.Assertions.assertEquals(List.of("课程大作业要求.pdf"), documentContext.documentTitles());
        verify(chatService).createReactAgent(eq(chatModel), eq("system prompt"), eq("assistant-1"),
                any(RewriteContext.class), eq(false), eq("conversation-1"));
    }

    private ChatConversation existingConversation() {
        ChatConversation conversation = new ChatConversation();
        conversation.setConversationId("conversation-1");
        return conversation;
    }

    private Object conversationContext(String conversationId, String assistantMessageId) throws Exception {
        Class<?> contextClass = Class.forName("org.yun.controller.ChatController$ConversationContext");
        java.lang.reflect.Constructor<?> constructor = contextClass.getDeclaredConstructor(
                String.class,
                String.class,
                String.class,
                String.class,
                List.class,
                boolean.class,
                DocumentContext.class);
        constructor.setAccessible(true);
        return constructor.newInstance(
                "user-1",
                conversationId,
                assistantMessageId,
                "question",
                List.of(),
                false,
                DocumentContext.empty());
    }
}
