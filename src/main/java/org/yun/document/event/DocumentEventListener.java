package org.yun.document.event;

import org.yun.document.constant.DocumentStatus;
import org.yun.document.entity.KnowledgeDocument;
import org.yun.document.service.DocumentProcessService;
import org.yun.document.service.KnowledgeDocumentService;
import org.yun.service.mineru.PdfParseService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class DocumentEventListener {

    private static final Logger logger = LoggerFactory.getLogger(DocumentEventListener.class);

    private final DocumentProcessService documentProcessService;
    private final KnowledgeDocumentService knowledgeDocumentService;
    private final PdfParseService pdfParseService;

    public DocumentEventListener(DocumentProcessService documentProcessService,
                                 KnowledgeDocumentService knowledgeDocumentService,
                                 PdfParseService pdfParseService) {
        this.documentProcessService = documentProcessService;
        this.knowledgeDocumentService = knowledgeDocumentService;
        this.pdfParseService = pdfParseService;
    }

    @Async("eventListenerExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onDocumentUploaded(DocumentUploadedEvent event) {
        Long documentId = event.getDocumentId();
        String pdfUrl = event.getPdfUrl();
        try {
            // 更新状态为 PARSING
            KnowledgeDocument document = knowledgeDocumentService.getById(documentId);
            if (document != null) {
                document.setStatus(DocumentStatus.PARSING);
                knowledgeDocumentService.updateById(document);
            }

            String conversationId = document != null ? document.getConversationId() : null;

            // 调用 MinerU 解析 PDF
            String markdownContent = pdfParseService.parsePdfToMarkdown(pdfUrl, documentId, conversationId);

            // 保存 Markdown 到 MinIO 并更新文档状态
            documentProcessService.completePdfParsing(documentId, markdownContent);
            logger.info("PDF 解析流程完成, documentId={}", documentId);
        } catch (Exception e) {
            logger.error("PDF 解析失败, documentId={}", documentId, e);
            documentProcessService.markDocumentFailed(documentId, e);
        }
    }

    @Async("eventListenerExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onDocumentConverted(DocumentConvertedEvent event) {
        try {
            int segmentCount = documentProcessService.split(event.getDocumentId());
            logger.info("文档分段完成, documentId={}, segmentCount={}", event.getDocumentId(), segmentCount);
        } catch (Exception e) {
            logger.error("文档分段失败, documentId={}", event.getDocumentId(), e);
            documentProcessService.markDocumentFailed(event.getDocumentId(), e);
        }
    }

    @Async("eventListenerExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onDocumentChunked(DocumentChunkedEvent event) {
        try {
            boolean success = documentProcessService.embedAndStore(event.getDocumentId());
            logger.info("文档向量化完成, documentId={}, success={}", event.getDocumentId(), success);
        } catch (Exception e) {
            logger.error("文档向量化失败, documentId={}", event.getDocumentId(), e);
            documentProcessService.markDocumentFailed(event.getDocumentId(), e);
        }
    }

    @Async("eventListenerExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onDocumentCleanupRequested(DocumentCleanupRequestedEvent event) {
        try {
            documentProcessService.cleanupConversationDocuments(
                    event.getConversationId(), event.getDocumentIds());
            logger.info("会话文档异步清理完成, conversationId={}, documentIds={}",
                    event.getConversationId(), event.getDocumentIds());
        } catch (Exception e) {
            logger.error("会话文档异步清理失败, conversationId={}, documentIds={}",
                    event.getConversationId(), event.getDocumentIds(), e);
        }
    }
}
