package org.yun.document.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.yun.document.constant.DocumentStatus;
import org.yun.document.entity.KnowledgeDocument;
import org.yun.document.event.DocumentChunkedEvent;
import org.yun.document.event.DocumentConvertedEvent;
import org.yun.document.service.KnowledgeDocumentService;
import org.yun.document.service.KnowledgeSegmentService;
import org.yun.dto.DocumentChunk;
import org.yun.service.DocumentChunkService;
import org.yun.service.FileStorageService;
import org.yun.service.VectorEmbeddingService;
import org.yun.service.VectorIndexService;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentProcessServiceImplAcademicPdfTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Test
    void registerRemotePdfCreatesSessionScopedAcademicDocument() throws Exception {
        KnowledgeDocumentService documentService = mock(KnowledgeDocumentService.class);
        when(documentService.save(any(KnowledgeDocument.class))).thenAnswer(invocation -> {
            KnowledgeDocument document = invocation.getArgument(0);
            document.setDocId(123L);
            return true;
        });
        DocumentProcessServiceImpl service = newService(documentService);

        KnowledgeDocument document = service.registerRemotePdf(
                " conversation-1 ",
                "arxiv:2501.12345",
                "A/B: Academic* PDF?",
                " https://arxiv.org/pdf/2501.12345 ",
                Map.of("provider", "arxiv")
        );

        assertEquals(123L, document.getDocId());
        assertEquals("A B Academic PDF.pdf", document.getDocTitle());
        assertEquals("conversation-1", document.getConversationId());
        assertEquals("https://arxiv.org/pdf/2501.12345", document.getDocUrl());
        assertEquals(DocumentStatus.UPLOADED, document.getStatus());

        Map<String, Object> extension = parseExtension(document.getExtension());
        assertEquals("arxiv", extension.get("provider"));
        assertEquals("application/pdf", extension.get("contentType"));
        assertEquals("pdf", extension.get("fileType"));
        assertEquals("mineru-cloud", extension.get("parseMethod"));
        assertEquals("academic-search", extension.get("origin"));
        assertEquals("arxiv:2501.12345", extension.get("externalId"));

        ArgumentCaptor<KnowledgeDocument> documentCaptor = ArgumentCaptor.forClass(KnowledgeDocument.class);
        verify(documentService).save(documentCaptor.capture());
        assertEquals(document, documentCaptor.getValue());
    }

    @Test
    void completePdfParsingAndIndexRunsConvertedChunkAndVectorSteps() {
        DocumentProcessServiceImpl service = spy(newService(mock(KnowledgeDocumentService.class)));
        String markdown = "# Paper";
        doNothing().when(service).completePdfParsing(42L, markdown, false);
        doReturn(3).when(service).split(42L, false);
        doReturn(true).when(service).embedAndStore(42L);

        service.completePdfParsingAndIndex(42L, markdown);

        InOrder inOrder = inOrder(service);
        inOrder.verify(service).completePdfParsing(42L, markdown, false);
        inOrder.verify(service).split(42L, false);
        inOrder.verify(service).embedAndStore(42L);
    }

    @Test
    void splitPublishesChunkedEventWhenPublishEventIsTrue() throws Exception {
        KnowledgeDocumentService documentService = mock(KnowledgeDocumentService.class);
        KnowledgeSegmentService segmentService = mock(KnowledgeSegmentService.class);
        DocumentChunkService chunkService = mock(DocumentChunkService.class);
        VectorIndexService vectorIndexService = mock(VectorIndexService.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        DocumentProcessServiceImpl service = newService(
                documentService, segmentService, chunkService, vectorIndexService, eventPublisher);
        KnowledgeDocument document = convertedDocumentWithLocalMarkdown(42L);
        when(documentService.getById(42L)).thenReturn(document);
        when(chunkService.chunkDocument("# Paper", "https://example.com/Paper.pdf"))
                .thenReturn(List.of(chunk("chunk-1", "# Paper")));
        when(vectorIndexService.normalizeSource("https://example.com/Paper.pdf"))
                .thenReturn("https://example.com/Paper.pdf");

        int segmentCount = service.split(42L, true);

        assertEquals(1, segmentCount);
        ArgumentCaptor<DocumentChunkedEvent> eventCaptor = ArgumentCaptor.forClass(DocumentChunkedEvent.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());
        DocumentChunkedEvent event = eventCaptor.getValue();
        assertEquals(42L, event.getDocumentId());
        assertEquals(1, event.getSegmentCount());
    }

    @Test
    void splitSkipsChunkedEventWhenPublishEventIsFalse() throws Exception {
        KnowledgeDocumentService documentService = mock(KnowledgeDocumentService.class);
        KnowledgeSegmentService segmentService = mock(KnowledgeSegmentService.class);
        DocumentChunkService chunkService = mock(DocumentChunkService.class);
        VectorIndexService vectorIndexService = mock(VectorIndexService.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        DocumentProcessServiceImpl service = newService(
                documentService, segmentService, chunkService, vectorIndexService, eventPublisher);
        KnowledgeDocument document = convertedDocumentWithLocalMarkdown(42L);
        when(documentService.getById(42L)).thenReturn(document);
        when(chunkService.chunkDocument("# Paper", "https://example.com/Paper.pdf"))
                .thenReturn(List.of(chunk("chunk-1", "# Paper")));
        when(vectorIndexService.normalizeSource("https://example.com/Paper.pdf"))
                .thenReturn("https://example.com/Paper.pdf");

        int segmentCount = service.split(42L, false);

        assertEquals(1, segmentCount);
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void completePdfParsingDefaultsToPublishingConvertedEvent() throws Exception {
        KnowledgeDocumentService documentService = mock(KnowledgeDocumentService.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        FileStorageService fileStorageService = mock(FileStorageService.class);
        DocumentProcessServiceImpl service = newService(documentService, eventPublisher, fileStorageService);
        KnowledgeDocument document = document(42L);
        when(documentService.getById(42L)).thenReturn(document);
        when(fileStorageService.uploadFile(eq("docs/conversation-1/md/42/Paper.md"),
                any(byte[].class), eq("text/markdown"))).thenReturn("http://minio/Paper.md");

        service.completePdfParsing(42L, "# Paper");

        assertEquals(DocumentStatus.CONVERTED, document.getStatus());
        assertEquals("http://minio/Paper.md", document.getConvertedDocUrl());
        ArgumentCaptor<DocumentConvertedEvent> eventCaptor = ArgumentCaptor.forClass(DocumentConvertedEvent.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());
        DocumentConvertedEvent event = eventCaptor.getValue();
        assertEquals(42L, event.getDocumentId());
    }

    @Test
    void completePdfParsingSkipsConvertedEventWhenPublishEventIsFalse() throws Exception {
        KnowledgeDocumentService documentService = mock(KnowledgeDocumentService.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        FileStorageService fileStorageService = mock(FileStorageService.class);
        DocumentProcessServiceImpl service = newService(documentService, eventPublisher, fileStorageService);
        KnowledgeDocument document = document(42L);
        when(documentService.getById(42L)).thenReturn(document);
        when(fileStorageService.uploadFile(eq("docs/conversation-1/md/42/Paper.md"),
                any(byte[].class), eq("text/markdown"))).thenReturn("http://minio/Paper.md");

        service.completePdfParsing(42L, "# Paper", false);

        assertEquals(DocumentStatus.CONVERTED, document.getStatus());
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void registerRemotePdfRejectsBlankConversationId() {
        DocumentProcessServiceImpl service = newService(mock(KnowledgeDocumentService.class));

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> service.registerRemotePdf(" ", "paper-1", "Paper", "https://example.com/paper.pdf", Map.of()));

        assertEquals("conversationId 不能为空", exception.getMessage());
    }

    @Test
    void registerRemotePdfRejectsBlankPdfUrl() {
        DocumentProcessServiceImpl service = newService(mock(KnowledgeDocumentService.class));

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> service.registerRemotePdf("conversation-1", "paper-1", "Paper", " ", Map.of()));

        assertEquals("pdfUrl 不能为空", exception.getMessage());
    }

    @Test
    void registerRemotePdfSanitizesTruncatesAndAppendsPdfExtension() {
        KnowledgeDocumentService documentService = mock(KnowledgeDocumentService.class);
        DocumentProcessServiceImpl service = newService(documentService);
        String longTitle = "Bad/Title: With*Invalid?Characters<>|" + "x".repeat(130);

        KnowledgeDocument document = service.registerRemotePdf(
                "conversation-1",
                "fallback-id",
                longTitle,
                "https://example.com/source",
                Map.of()
        );

        assertEquals(124, document.getDocTitle().length());
        assertTrue(document.getDocTitle().endsWith(".pdf"));
        assertTrue(document.getDocTitle().startsWith("Bad Title With Invalid Characters"));
        assertTrue(document.getDocTitle().chars().noneMatch(ch -> "\\/:*?\"<>|".indexOf(ch) >= 0));

        KnowledgeDocument fallbackDocument = service.registerRemotePdf(
                "conversation-1",
                "external/paper",
                " ",
                "https://example.com/fallback",
                Map.of()
        );
        assertEquals("external paper.pdf", fallbackDocument.getDocTitle());

        KnowledgeDocument existingExtensionDocument = service.registerRemotePdf(
                "conversation-1",
                "external-id",
                "Already.PDF",
                "https://example.com/already",
                Map.of()
        );
        assertEquals("Already.PDF", existingExtensionDocument.getDocTitle());
    }

    private DocumentProcessServiceImpl newService(KnowledgeDocumentService documentService) {
        return newService(documentService, mock(ApplicationEventPublisher.class), mock(FileStorageService.class));
    }

    private DocumentProcessServiceImpl newService(KnowledgeDocumentService documentService,
                                                  ApplicationEventPublisher eventPublisher,
                                                  FileStorageService fileStorageService) {
        return new DocumentProcessServiceImpl(
                documentService,
                mock(KnowledgeSegmentService.class),
                mock(DocumentChunkService.class),
                mock(VectorEmbeddingService.class),
                mock(VectorIndexService.class),
                eventPublisher,
                fileStorageService
        );
    }

    private DocumentProcessServiceImpl newService(KnowledgeDocumentService documentService,
                                                  KnowledgeSegmentService segmentService,
                                                  DocumentChunkService chunkService,
                                                  VectorIndexService vectorIndexService,
                                                  ApplicationEventPublisher eventPublisher) {
        return new DocumentProcessServiceImpl(
                documentService,
                segmentService,
                chunkService,
                mock(VectorEmbeddingService.class),
                vectorIndexService,
                eventPublisher,
                mock(FileStorageService.class)
        );
    }

    private Map<String, Object> parseExtension(String extension) throws Exception {
        return OBJECT_MAPPER.readValue(extension, new TypeReference<>() {});
    }

    private KnowledgeDocument document(Long docId) {
        KnowledgeDocument document = new KnowledgeDocument();
        document.setDocId(docId);
        document.setDocTitle("Paper.pdf");
        document.setConversationId("conversation-1");
        document.setStatus(DocumentStatus.UPLOADED);
        return document;
    }

    private KnowledgeDocument convertedDocumentWithLocalMarkdown(Long docId) throws Exception {
        Path markdownPath = Files.createTempFile("paper-", ".md");
        Files.writeString(markdownPath, "# Paper");

        KnowledgeDocument document = document(docId);
        document.setStatus(DocumentStatus.CONVERTED);
        document.setDocUrl("https://example.com/Paper.pdf");
        document.setConvertedDocUrl(markdownPath.toString());
        return document;
    }

    private DocumentChunk chunk(String chunkId, String content) {
        DocumentChunk chunk = new DocumentChunk(content, 0, content.length(), 0);
        chunk.setChunkId(chunkId);
        chunk.setSkipEmbedding(0);
        return chunk;
    }
}
