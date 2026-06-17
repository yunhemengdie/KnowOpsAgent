package org.yun.document.service;

import org.yun.document.entity.KnowledgeDocument;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

public interface DocumentProcessService {

    KnowledgeDocument upload(MultipartFile file) throws IOException;

    /**
     * 上传文件并关联到指定会话（会话级文档仅该会话可检索）。
     * @param file 上传文件
     * @param conversationId 关联会话 ID（可为 null，null 等同于全局上传）
     */
    KnowledgeDocument upload(MultipartFile file, String conversationId) throws IOException;

    /**
     * 上传 PDF 文件：存到 MinIO 后触发 MinerU 解析流程。
     */
    KnowledgeDocument uploadPdf(MultipartFile file, String conversationId) throws IOException;

    /**
     * 通过公网 PDF URL 导入文档（适用于 arxiv 等）。
     */
    KnowledgeDocument uploadPdfByUrl(String pdfUrl, String title, String conversationId);

    KnowledgeDocument registerRemotePdf(String conversationId,
                                        String externalId,
                                        String title,
                                        String pdfUrl,
                                        Map<String, Object> metadata);

    /**
     * 从纯文本内容创建文档并关联到指定会话（用于论文推送等场景，无需物理文件）。
     * @param fileName 虚拟文件名（含扩展名，如 "paper.md"）
     * @param textContent 文本内容
     * @param conversationId 关联会话 ID（可为 null，null 等同于全局）
     */
    KnowledgeDocument uploadFromText(String fileName, String textContent, String conversationId);

    /**
     * PDF 解析完成后的回调：保存 Markdown 到 MinIO，更新文档状态为 CONVERTED。
     */
    void completePdfParsing(Long documentId, String markdownContent);

    void completePdfParsing(Long documentId, String markdownContent, boolean publishEvent);

    void completePdfParsingAndIndex(Long documentId, String markdownContent);

    int split(Long documentId);

    boolean embedAndStore(Long documentId);

    void cleanupConversationDocuments(String conversationId, List<Long> documentIds);

    void markDocumentFailed(Long documentId, Exception exception);
}
