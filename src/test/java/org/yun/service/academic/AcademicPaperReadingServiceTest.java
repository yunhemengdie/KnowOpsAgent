package org.yun.service.academic;

import org.junit.jupiter.api.Test;
import org.yun.document.entity.KnowledgeDocument;
import org.yun.document.service.DocumentProcessService;
import org.yun.dto.AcademicPaperReadingResultDto;
import org.yun.dto.AcademicSearchResultDto;
import org.yun.service.mineru.PdfParseService;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AcademicPaperReadingServiceTest {

    @Test
    void readsSelectedArxivPaperThroughMineruAndIndexesMarkdown() throws Exception {
        AcademicSearchSessionStore store = new AcademicSearchSessionStore();
        AcademicSearchResultDto paper = paper("2601.12345v1", "Smart Livestock Vision",
                "https://arxiv.org/pdf/2601.12345v1.pdf");
        store.save("conversation-1", List.of(paper));

        DocumentProcessService documentProcessService = mock(DocumentProcessService.class);
        PdfParseService pdfParseService = mock(PdfParseService.class);
        KnowledgeDocument document = new KnowledgeDocument();
        document.setDocId(42L);
        when(documentProcessService.registerRemotePdf(eq("conversation-1"), eq("2601.12345v1"),
                eq("Smart Livestock Vision"), eq("https://arxiv.org/pdf/2601.12345v1.pdf"), any()))
                .thenReturn(document);
        when(pdfParseService.parsePdfToMarkdown("https://arxiv.org/pdf/2601.12345v1.pdf", 42L, "conversation-1"))
                .thenReturn("# Abstract\nThis paper studies livestock vision.\n# Method\nA detector is trained.");

        AcademicPaperReadingService service = new AcademicPaperReadingService(store, documentProcessService, pdfParseService);

        AcademicPaperReadingResultDto result = service.readFromLastSearch("conversation-1", 1);

        assertEquals("READY", result.getStatus());
        assertEquals(42L, result.getDocumentId());
        assertEquals("Smart Livestock Vision", result.getTitle());
        assertTrue(result.getStageMessages().contains("正在提交开放 PDF 到 MinerU"));
        assertTrue(result.getEvidenceMarkdown().contains("Abstract"));
        assertTrue(result.getEvidenceMarkdown().contains("Method"));
        assertFalse(result.isRetryable());
        verify(documentProcessService).completePdfParsingAndIndex(42L,
                "# Abstract\nThis paper studies livestock vision.\n# Method\nA detector is trained.");
    }

    @Test
    void downgradesWhenSelectedPaperHasNoPdfUrl() {
        AcademicSearchSessionStore store = new AcademicSearchSessionStore();
        AcademicSearchResultDto paper = paper("W123", "OpenAlex Metadata Paper", "");
        paper.setSource("OpenAlex");
        store.save("conversation-1", List.of(paper));

        AcademicPaperReadingService service = new AcademicPaperReadingService(
                store, mock(DocumentProcessService.class), mock(PdfParseService.class));

        AcademicPaperReadingResultDto result = service.readFromLastSearch("conversation-1", 1);

        assertEquals("ABSTRACT_ONLY", result.getStatus());
        assertTrue(result.getDowngradeNote().contains("v1.4 支持 arXiv PDF 与 OpenAlex 明确提供的开放 PDF"));
        assertFalse(result.isFullTextRead());
    }

    @Test
    void readsSelectedOpenAlexPaperWhenOpenAccessPdfUrlExists() throws Exception {
        AcademicSearchSessionStore store = new AcademicSearchSessionStore();
        AcademicSearchResultDto paper = paper("W123", "OpenAlex OA Vision Paper",
                "https://example.org/open-access.pdf");
        paper.setSource("OpenAlex");
        paper.setArxivId(null);
        paper.setSourceId("https://openalex.org/W123");
        paper.setUrl("https://openalex.org/W123");
        store.save("conversation-1", List.of(paper));

        DocumentProcessService documentProcessService = mock(DocumentProcessService.class);
        PdfParseService pdfParseService = mock(PdfParseService.class);
        KnowledgeDocument document = new KnowledgeDocument();
        document.setDocId(84L);
        when(documentProcessService.registerRemotePdf(eq("conversation-1"), eq("https://openalex.org/W123"),
                eq("OpenAlex OA Vision Paper"), eq("https://example.org/open-access.pdf"), any()))
                .thenReturn(document);
        when(pdfParseService.parsePdfToMarkdown("https://example.org/open-access.pdf", 84L, "conversation-1"))
                .thenReturn("# Abstract\nOpen access paper content.");

        AcademicPaperReadingService service = new AcademicPaperReadingService(store, documentProcessService, pdfParseService);

        AcademicPaperReadingResultDto result = service.readFromLastSearch("conversation-1", 1);

        assertEquals("READY", result.getStatus());
        assertTrue(result.isFullTextRead());
        assertEquals(84L, result.getDocumentId());
        verify(documentProcessService).completePdfParsingAndIndex(84L, "# Abstract\nOpen access paper content.");
    }

    @Test
    void returnsRetryableFailureWhenMineruFails() throws Exception {
        AcademicSearchSessionStore store = new AcademicSearchSessionStore();
        AcademicSearchResultDto paper = paper("2601.12345v1", "Smart Livestock Vision",
                "https://arxiv.org/pdf/2601.12345v1.pdf");
        store.save("conversation-1", List.of(paper));

        DocumentProcessService documentProcessService = mock(DocumentProcessService.class);
        PdfParseService pdfParseService = mock(PdfParseService.class);
        KnowledgeDocument document = new KnowledgeDocument();
        document.setDocId(42L);
        when(documentProcessService.registerRemotePdf(any(), any(), any(), any(), any())).thenReturn(document);
        when(pdfParseService.parsePdfToMarkdown(any(), any(), any())).thenThrow(new RuntimeException("MinerU timeout"));

        AcademicPaperReadingService service = new AcademicPaperReadingService(store, documentProcessService, pdfParseService);

        AcademicPaperReadingResultDto result = service.readFromLastSearch("conversation-1", 1);

        assertEquals("FAILED", result.getStatus());
        assertTrue(result.isRetryable());
        assertTrue(result.getErrorMessage().contains("MinerU timeout"));
        assertTrue(result.getDowngradeNote().contains("当前只能基于摘要和元数据回答"));
    }

    private AcademicSearchResultDto paper(String id, String title, String pdfUrl) {
        AcademicSearchResultDto dto = new AcademicSearchResultDto();
        dto.setSource("arXiv");
        dto.setArxivId(id);
        dto.setSourceId(id);
        dto.setTitle(title);
        dto.setUrl("https://arxiv.org/abs/" + id);
        dto.setPdfUrl(pdfUrl);
        dto.setSummary("summary");
        return dto;
    }
}
