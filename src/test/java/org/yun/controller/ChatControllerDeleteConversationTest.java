package org.yun.controller;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.yun.chat.service.ChatConversationService;
import org.yun.chat.service.ChatHistoryCacheService;
import org.yun.chat.service.ChatMessageService;
import org.yun.document.constant.DocumentStatus;
import org.yun.document.entity.KnowledgeDocument;
import org.yun.document.event.DocumentCleanupRequestedEvent;
import org.yun.document.service.KnowledgeDocumentService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatControllerDeleteConversationTest {

    @Test
    void deleteConversationMarksDocumentsDeletingAndPublishesCleanupEvent() {
        ChatController controller = new ChatController();
        ChatMessageService messageService = mock(ChatMessageService.class);
        ChatHistoryCacheService historyCacheService = mock(ChatHistoryCacheService.class);
        ChatConversationService conversationService = mock(ChatConversationService.class);
        KnowledgeDocumentService documentService = mock(KnowledgeDocumentService.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);

        ReflectionTestUtils.setField(controller, "chatMessageService", messageService);
        ReflectionTestUtils.setField(controller, "chatHistoryCacheService", historyCacheService);
        ReflectionTestUtils.setField(controller, "chatConversationService", conversationService);
        ReflectionTestUtils.setField(controller, "knowledgeDocumentService", documentService);
        ReflectionTestUtils.setField(controller, "eventPublisher", eventPublisher);

        KnowledgeDocument document = new KnowledgeDocument();
        document.setDocId(42L);
        document.setConversationId("conversation-1");
        document.setStatus(DocumentStatus.VECTOR_STORED);
        when(documentService.list(any(Wrapper.class))).thenReturn(List.of(document));
        when(conversationService.deleteConversation("conversation-1")).thenReturn(true);

        controller.deleteConversation("conversation-1");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<KnowledgeDocument>> docsCaptor =
                ArgumentCaptor.forClass(Collection.class);
        verify(documentService).updateBatchById(docsCaptor.capture());
        KnowledgeDocument updated = docsCaptor.getValue().iterator().next();
        assertEquals(DocumentStatus.DELETING, updated.getStatus());
        assertTrue(updated.getExtension().contains("cleanupStartedAt"));

        ArgumentCaptor<DocumentCleanupRequestedEvent> eventCaptor =
                ArgumentCaptor.forClass(DocumentCleanupRequestedEvent.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());
        assertEquals("conversation-1", eventCaptor.getValue().getConversationId());
        assertEquals(List.of(42L), eventCaptor.getValue().getDocumentIds());
    }

    @Test
    void deleteConversationDoesNotPublishCleanupEventWhenNoDocumentsExist() {
        ChatController controller = new ChatController();
        ChatMessageService messageService = mock(ChatMessageService.class);
        ChatHistoryCacheService historyCacheService = mock(ChatHistoryCacheService.class);
        ChatConversationService conversationService = mock(ChatConversationService.class);
        KnowledgeDocumentService documentService = mock(KnowledgeDocumentService.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);

        ReflectionTestUtils.setField(controller, "chatMessageService", messageService);
        ReflectionTestUtils.setField(controller, "chatHistoryCacheService", historyCacheService);
        ReflectionTestUtils.setField(controller, "chatConversationService", conversationService);
        ReflectionTestUtils.setField(controller, "knowledgeDocumentService", documentService);
        ReflectionTestUtils.setField(controller, "eventPublisher", eventPublisher);

        when(documentService.list(any(Wrapper.class))).thenReturn(List.of());
        when(conversationService.deleteConversation("conversation-1")).thenReturn(true);

        controller.deleteConversation("conversation-1");

        verify(documentService, never()).updateBatchById(any(Collection.class));
        verify(eventPublisher, never()).publishEvent(any(DocumentCleanupRequestedEvent.class));
    }
}
