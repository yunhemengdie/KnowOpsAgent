package org.yun.service.academic;

import org.springframework.stereotype.Service;
import org.yun.document.entity.KnowledgeDocument;
import org.yun.document.service.DocumentProcessService;
import org.yun.dto.AcademicPaperReadingResultDto;
import org.yun.dto.AcademicSearchResultDto;
import org.yun.service.mineru.PdfParseService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class AcademicPaperReadingService {

    private static final int EVIDENCE_LIMIT = 12_000;

    private final AcademicSearchSessionStore sessionStore;
    private final DocumentProcessService documentProcessService;
    private final PdfParseService pdfParseService;

    public AcademicPaperReadingService(AcademicSearchSessionStore sessionStore,
                                       DocumentProcessService documentProcessService,
                                       PdfParseService pdfParseService) {
        this.sessionStore = sessionStore;
        this.documentProcessService = documentProcessService;
        this.pdfParseService = pdfParseService;
    }

    public AcademicPaperReadingResultDto readFromLastSearch(String conversationId, int oneBasedIndex) {
        AcademicSearchResultDto selected = sessionStore.select(conversationId, oneBasedIndex);
        AcademicPaperReadingResultDto result = baseResult(selected);
        List<String> stages = new ArrayList<>();
        stages.add("已选择第 " + oneBasedIndex + " 篇：" + safe(selected.getTitle()));

        if (!isSupportedReadablePdf(selected)) {
            stages.add("未找到可自动精读的 arXiv PDF 或 OpenAlex 开放 PDF 链接");
            result.setStatus("ABSTRACT_ONLY");
            result.setFullTextRead(false);
            result.setRetryable(false);
            result.setDowngradeNote("v1.4 支持 arXiv PDF 与 OpenAlex 明确提供的开放 PDF 全文精读；当前只能基于标题、摘要和元数据回答。");
            result.setStageMessages(stages);
            return result;
        }

        try {
            stages.add("正在提交开放 PDF 到 MinerU");
            KnowledgeDocument document = documentProcessService.registerRemotePdf(
                    conversationId,
                    academicExternalId(selected),
                    selected.getTitle(),
                    selected.getPdfUrl(),
                    metadata(selected));
            result.setDocumentId(document.getDocId());

            stages.add("MinerU 解析中");
            String markdown = pdfParseService.parsePdfToMarkdown(selected.getPdfUrl(),
                    document.getDocId(), conversationId);

            stages.add("正在将 Markdown 加入当前会话索引");
            documentProcessService.completePdfParsingAndIndex(document.getDocId(), markdown);

            stages.add("正在生成结构化阅读卡片");
            result.setStatus("READY");
            result.setFullTextRead(true);
            result.setRetryable(false);
            result.setEvidenceMarkdown(extractEvidenceMarkdown(markdown));
            result.setStageMessages(stages);
            return result;
        } catch (Exception e) {
            stages.add("MinerU 精读链路失败");
            result.setStatus("FAILED");
            result.setFullTextRead(false);
            result.setRetryable(true);
            result.setErrorMessage(e.getMessage());
            result.setDowngradeNote("MinerU 解析未完成，当前只能基于摘要和元数据回答；可以重试精读。");
            result.setStageMessages(stages);
            return result;
        }
    }

    private AcademicPaperReadingResultDto baseResult(AcademicSearchResultDto selected) {
        AcademicPaperReadingResultDto result = new AcademicPaperReadingResultDto();
        result.setTitle(selected.getTitle());
        result.setSource(selected.getSource());
        result.setArxivId(selected.getArxivId());
        result.setUrl(selected.getUrl());
        result.setPdfUrl(selected.getPdfUrl());
        return result;
    }

    private boolean isSupportedReadablePdf(AcademicSearchResultDto selected) {
        String pdfUrl = selected.getPdfUrl();
        if (pdfUrl == null || pdfUrl.isBlank()) {
            return false;
        }

        String source = safe(selected.getSource()).toLowerCase(Locale.ROOT);
        String url = safe(selected.getUrl()).toLowerCase(Locale.ROOT);
        String normalizedPdfUrl = pdfUrl.toLowerCase(Locale.ROOT);
        return "arxiv".equals(source)
                || normalizedPdfUrl.contains("arxiv.org/pdf/")
                || url.contains("arxiv.org/abs/")
                || "openalex".equals(source);
    }

    private Map<String, Object> metadata(AcademicSearchResultDto selected) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("source", safe(selected.getSource()));
        metadata.put("sourceId", safe(selected.getSourceId()));
        metadata.put("arxivId", safe(selected.getArxivId()));
        metadata.put("doi", safe(selected.getDoi()));
        metadata.put("url", safe(selected.getUrl()));
        metadata.put("pdfUrl", safe(selected.getPdfUrl()));
        metadata.put("venue", safe(selected.getVenue()));
        metadata.put("year", selected.getYear());
        return metadata;
    }

    private String academicExternalId(AcademicSearchResultDto selected) {
        if (selected.getArxivId() != null && !selected.getArxivId().isBlank()) {
            return selected.getArxivId();
        }
        if (selected.getSourceId() != null && !selected.getSourceId().isBlank()) {
            return selected.getSourceId();
        }
        return selected.getTitle();
    }

    private String extractEvidenceMarkdown(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return "";
        }

        String trimmed = markdown.trim();
        return trimmed.length() <= EVIDENCE_LIMIT ? trimmed : trimmed.substring(0, EVIDENCE_LIMIT);
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }
}
