package org.yun.document.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.yun.document.constant.DocumentStatus;
import org.yun.document.entity.KnowledgeDocument;
import org.yun.document.entity.KnowledgeSegment;
import org.yun.document.service.KnowledgeDocumentService;
import org.yun.document.service.KnowledgeSegmentService;
import org.yun.service.DocumentChunkService;
import org.yun.service.FileStorageService;
import org.yun.service.VectorEmbeddingService;
import org.yun.service.VectorIndexService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentProcessServiceImplCleanupTest {

    @Test
    void cleanupConversationDocumentsDeletesResourcesAndMarksDocumentsDeleted() throws Exception {
        KnowledgeDocumentService documentService = mock(KnowledgeDocumentService.class);
        KnowledgeSegmentService segmentService = mock(KnowledgeSegmentService.class);
        VectorIndexService vectorIndexService = mock(VectorIndexService.class);
        FileStorageService fileStorageService = mock(FileStorageService.class);
        DocumentProcessServiceImpl service = newService(
                documentService, segmentService, vectorIndexService, fileStorageService);

        KnowledgeDocument document = document(42L, "conversation-1", DocumentStatus.DELETING);
        when(documentService.list(any(Wrapper.class))).thenReturn(List.of(document));
        when(fileStorageService.extractObjectName("http://minio/source.md")).thenReturn("source.md");
        when(fileStorageService.extractObjectName("http://minio/converted.md")).thenReturn("converted.md");

        service.cleanupConversationDocuments("conversation-1", List.of(42L));

        verify(fileStorageService).deleteFile("source.md");
        verify(fileStorageService).deleteFile("converted.md");
        verify(vectorIndexService).deleteByConversationId("conversation-1");
        verify(segmentService).evictTextCacheByDocumentId(42L);
        verify(segmentService).remove(any(Wrapper.class));

        ArgumentCaptor<KnowledgeDocument> documentCaptor = ArgumentCaptor.forClass(KnowledgeDocument.class);
        verify(documentService).updateById(documentCaptor.capture());
        assertEquals(DocumentStatus.DELETED, documentCaptor.getValue().getStatus());
        assertTrue(documentCaptor.getValue().getExtension().contains("cleanupFinishedAt"));
    }

    @Test
    void cleanupConversationDocumentsMarksDocumentFailedWhenCleanupThrows() throws Exception {
        KnowledgeDocumentService documentService = mock(KnowledgeDocumentService.class);
        KnowledgeSegmentService segmentService = mock(KnowledgeSegmentService.class);
        VectorIndexService vectorIndexService = mock(VectorIndexService.class);
        FileStorageService fileStorageService = mock(FileStorageService.class);
        DocumentProcessServiceImpl service = newService(
                documentService, segmentService, vectorIndexService, fileStorageService);

        KnowledgeDocument document = document(42L, "conversation-1", DocumentStatus.DELETING);
        when(documentService.list(any(Wrapper.class))).thenReturn(List.of(document));
        when(fileStorageService.extractObjectName("http://minio/source.md")).thenReturn("source.md");
        org.mockito.Mockito.doThrow(new RuntimeException("minio unavailable"))
                .when(fileStorageService).deleteFile("source.md");

        service.cleanupConversationDocuments("conversation-1", List.of(42L));

        ArgumentCaptor<KnowledgeDocument> documentCaptor = ArgumentCaptor.forClass(KnowledgeDocument.class);
        verify(documentService).updateById(documentCaptor.capture());
        assertEquals(DocumentStatus.DELETE_FAILED, documentCaptor.getValue().getStatus());
        assertTrue(documentCaptor.getValue().getExtension().contains("cleanupError"));
        assertTrue(documentCaptor.getValue().getExtension().contains("minio unavailable"));
    }

    @Test
    void cleanupConversationDocumentsSkipsAlreadyDeletedDocuments() throws Exception {
        KnowledgeDocumentService documentService = mock(KnowledgeDocumentService.class);
        KnowledgeSegmentService segmentService = mock(KnowledgeSegmentService.class);
        VectorIndexService vectorIndexService = mock(VectorIndexService.class);
        FileStorageService fileStorageService = mock(FileStorageService.class);
        DocumentProcessServiceImpl service = newService(
                documentService, segmentService, vectorIndexService, fileStorageService);

        KnowledgeDocument document = document(42L, "conversation-1", DocumentStatus.DELETED);
        when(documentService.list(any(Wrapper.class))).thenReturn(List.of(document));

        service.cleanupConversationDocuments("conversation-1", List.of(42L));

        verify(fileStorageService, never()).deleteFile(any());
        verify(vectorIndexService, never()).deleteByConversationId(any());
        verify(segmentService, never()).remove(any(Wrapper.class));
        verify(documentService, never()).updateById(any(KnowledgeDocument.class));
    }

    private DocumentProcessServiceImpl newService(KnowledgeDocumentService documentService,
                                                  KnowledgeSegmentService segmentService,
                                                  VectorIndexService vectorIndexService,
                                                  FileStorageService fileStorageService) {
        return new DocumentProcessServiceImpl(
                documentService,
                segmentService,
                mock(DocumentChunkService.class),
                mock(VectorEmbeddingService.class),
                vectorIndexService,
                mock(ApplicationEventPublisher.class),
                fileStorageService
        );
    }

    private KnowledgeDocument document(Long docId, String conversationId, DocumentStatus status) {
        KnowledgeDocument document = new KnowledgeDocument();
        document.setDocId(docId);
        document.setDocTitle("source.md");
        document.setConversationId(conversationId);
        document.setDocUrl("http://minio/source.md");
        document.setConvertedDocUrl("http://minio/converted.md");
        document.setStatus(status);
        document.setExtension("{}");
        return document;
    }
}
