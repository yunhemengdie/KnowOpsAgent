package org.yun.document.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.yun.constant.MetadataKeys;
import org.yun.document.constant.DocumentStatus;
import org.yun.document.constant.SegmentStatus;
import org.yun.document.entity.KnowledgeDocument;
import org.yun.document.entity.KnowledgeSegment;
import org.yun.document.event.DocumentChunkedEvent;
import org.yun.document.event.DocumentConvertedEvent;
import org.yun.document.event.DocumentUploadedEvent;
import org.yun.document.service.DocumentProcessService;
import org.yun.document.service.KnowledgeDocumentService;
import org.yun.document.service.KnowledgeSegmentService;
import org.yun.dto.DocumentChunk;
import org.yun.service.DocumentChunkService;
import org.yun.service.FileStorageService;
import org.yun.service.VectorEmbeddingService;
import org.yun.service.VectorIndexService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class DocumentProcessServiceImpl implements DocumentProcessService {

    private static final Logger logger = LoggerFactory.getLogger(DocumentProcessServiceImpl.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final KnowledgeDocumentService knowledgeDocumentService;
    private final KnowledgeSegmentService knowledgeSegmentService;
    private final DocumentChunkService documentChunkService;
    private final VectorEmbeddingService embeddingService;
    private final VectorIndexService vectorIndexService;
    private final ApplicationEventPublisher eventPublisher;
    private final FileStorageService fileStorageService;

    @Value("${file.upload.path}")
    private String uploadPath;

    public DocumentProcessServiceImpl(KnowledgeDocumentService knowledgeDocumentService,
                                      KnowledgeSegmentService knowledgeSegmentService,
                                      DocumentChunkService documentChunkService,
                                      VectorEmbeddingService embeddingService,
                                      VectorIndexService vectorIndexService,
                                      ApplicationEventPublisher eventPublisher,
                                      FileStorageService fileStorageService) {
        this.knowledgeDocumentService = knowledgeDocumentService;
        this.knowledgeSegmentService = knowledgeSegmentService;
        this.documentChunkService = documentChunkService;
        this.embeddingService = embeddingService;
        this.vectorIndexService = vectorIndexService;
        this.eventPublisher = eventPublisher;
        this.fileStorageService = fileStorageService;
    }

    @Override
    @Transactional
    public KnowledgeDocument upload(MultipartFile file) throws IOException {
        return upload(file, null);
    }

    @Override
    @Transactional
    public KnowledgeDocument upload(MultipartFile file, String conversationId) throws IOException {
        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null || originalFilename.isBlank()) {
            throw new IllegalArgumentException("文件名不能为空");
        }

        Path uploadDir = Paths.get(uploadPath).normalize();
        Files.createDirectories(uploadDir);
        Path filePath = uploadDir.resolve(originalFilename).normalize();

        List<KnowledgeDocument> oldDocuments = knowledgeDocumentService.list(new LambdaQueryWrapper<KnowledgeDocument>()
                .eq(KnowledgeDocument::getDocTitle, originalFilename));
        for (KnowledgeDocument oldDocument : oldDocuments) {
            removeExistingDocumentData(oldDocument);
        }

        if (Files.exists(filePath)) {
            Files.delete(filePath);
        }
        Files.copy(file.getInputStream(), filePath);

        String scope = (conversationId != null && !conversationId.isBlank()) ? "session" : "global";
        String scopePath = scope.equals("session") ? conversationId.trim() : "global";

        // 先保存获取 docId
        KnowledgeDocument document = new KnowledgeDocument();
        document.setDocTitle(originalFilename);
        document.setStatus(DocumentStatus.UPLOADED);
        document.setConversationId(conversationId != null && !conversationId.isBlank() ? conversationId.trim() : null);
        document.setExtension(toJson(Map.of(
                "fileSize", file.getSize(),
                "contentType", file.getContentType() == null ? "" : file.getContentType()
        )));
        knowledgeDocumentService.save(document);
        Long docId = document.getDocId();

        // 上传源文件到 MinIO: docs/{scope}/source/{docId}/{filename}
        String sourceObjectName = "docs/" + scopePath + "/source/" + docId + "/" + originalFilename;
        String minioUrl = uploadToMinioOrFallback(file, sourceObjectName, filePath);

        // 文本文件直接上传 MinIO 作为 converted: docs/{scope}/md/{docId}/{filename}
        String convertedUrl;
        try {
            byte[] content = Files.readAllBytes(filePath);
            String mdObjectName = "docs/" + scopePath + "/md/" + docId + "/" + originalFilename;
            convertedUrl = fileStorageService.uploadFile(mdObjectName, content, "text/markdown");
        } catch (Exception e) {
            logger.warn("MinIO converted upload failed, using local path: {}", e.getMessage());
            convertedUrl = filePath.toString();
        }

        document.setDocUrl(minioUrl);
        document.setConvertedDocUrl(convertedUrl);
        document.setStatus(DocumentStatus.CONVERTED);
        knowledgeDocumentService.updateById(document);

        logger.info("文件上传: filename={}, docId={}, conversationId={}, scope={}, minioPath={}",
                originalFilename, docId, conversationId, scope, sourceObjectName);

        eventPublisher.publishEvent(new DocumentConvertedEvent(this, docId));
        return document;
    }

    @Override
    @Transactional
    public KnowledgeDocument uploadPdf(MultipartFile file, String conversationId) throws IOException {
        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null || originalFilename.isBlank()) {
            throw new IllegalArgumentException("文件名不能为空");
        }

        // 保存到本地备份
        Path uploadDir = Paths.get(uploadPath).toAbsolutePath().normalize();
        Files.createDirectories(uploadDir);
        Path localPath = uploadDir.resolve(originalFilename).normalize();
        file.transferTo(localPath);

        String scope = (conversationId != null && !conversationId.isBlank()) ? "session" : "global";
        String scopePath = scope.equals("session") ? conversationId.trim() : "global";

        // 先保存获取 docId
        KnowledgeDocument document = new KnowledgeDocument();
        document.setDocTitle(originalFilename);
        document.setStatus(DocumentStatus.UPLOADED);
        document.setConversationId(conversationId != null && !conversationId.isBlank() ? conversationId.trim() : null);
        document.setExtension(toJson(Map.of(
                "fileSize", file.getSize(),
                "contentType", "application/pdf",
                "fileType", "pdf",
                "parseMethod", "mineru-cloud"
        )));
        knowledgeDocumentService.save(document);
        Long docId = document.getDocId();

        // 上传 PDF 到 MinIO: docs/{scope}/pdf/{docId}/{filename}
        String objectName = "docs/" + scopePath + "/pdf/" + docId + "/" + originalFilename;
        String pdfMinioUrl;
        try {
            pdfMinioUrl = fileStorageService.uploadFile(file, objectName);
        } catch (Exception e) {
            throw new IOException("PDF 上传 MinIO 失败: " + e.getMessage(), e);
        }

        document.setDocUrl(pdfMinioUrl);
        knowledgeDocumentService.updateById(document);

        logger.info("PDF 上传: filename={}, docId={}, scope={}, minioPath={}", originalFilename, docId, scope, objectName);

        eventPublisher.publishEvent(new DocumentUploadedEvent(this, docId, pdfMinioUrl));
        return document;
    }

    @Override
    @Transactional
    public KnowledgeDocument uploadPdfByUrl(String pdfUrl, String title, String conversationId) {
        if (pdfUrl == null || pdfUrl.isBlank()) {
            throw new IllegalArgumentException("PDF URL 不能为空");
        }
        if (title == null || title.isBlank()) {
            title = "paper-" + System.currentTimeMillis() + ".pdf";
        }

        KnowledgeDocument document = new KnowledgeDocument();
        document.setDocTitle(title.endsWith(".pdf") ? title : title + ".pdf");
        document.setDocUrl(pdfUrl);
        document.setStatus(DocumentStatus.UPLOADED);
        document.setConversationId(conversationId != null && !conversationId.isBlank() ? conversationId.trim() : null);
        document.setExtension(toJson(Map.of(
                "fileType", "pdf",
                "parseMethod", "mineru-cloud",
                "source", "arxiv",
                "pdfUrl", pdfUrl
        )));
        knowledgeDocumentService.save(document);

        logger.info("PDF URL 导入: title={}, docId={}, pdfUrl={}", title, document.getDocId(), pdfUrl);

        eventPublisher.publishEvent(new DocumentUploadedEvent(this, document.getDocId(), pdfUrl));
        return document;
    }

    @Override
    @Transactional
    public KnowledgeDocument registerRemotePdf(String conversationId,
                                               String externalId,
                                               String title,
                                               String pdfUrl,
                                               Map<String, Object> metadata) {
        if (conversationId == null || conversationId.isBlank()) {
            throw new IllegalArgumentException("conversationId 不能为空");
        }
        if (pdfUrl == null || pdfUrl.isBlank()) {
            throw new IllegalArgumentException("pdfUrl 不能为空");
        }

        Map<String, Object> extension = new HashMap<>();
        if (metadata != null) {
            extension.putAll(metadata);
        }
        extension.put("contentType", "application/pdf");
        extension.put("fileType", "pdf");
        extension.put("parseMethod", "mineru-cloud");
        extension.put("origin", "academic-search");
        extension.put("externalId", externalId == null ? "" : externalId);

        KnowledgeDocument document = new KnowledgeDocument();
        document.setDocTitle(sanitizeAcademicPdfTitle(title, externalId));
        document.setStatus(DocumentStatus.UPLOADED);
        document.setConversationId(conversationId.trim());
        document.setDocUrl(pdfUrl.trim());
        document.setExtension(toJson(extension));
        knowledgeDocumentService.save(document);

        logger.info("远程学术 PDF 注册: title={}, docId={}, conversationId={}, pdfUrl={}",
                document.getDocTitle(), document.getDocId(), document.getConversationId(), document.getDocUrl());
        return document;
    }

    @Override
    @Transactional
    public KnowledgeDocument uploadFromText(String fileName, String textContent, String conversationId) {
        if (fileName == null || fileName.isBlank()) {
            throw new IllegalArgumentException("文件名不能为空");
        }
        if (textContent == null || textContent.isBlank()) {
            throw new IllegalArgumentException("文本内容不能为空");
        }

        // 写入物理文件备份
        Path uploadDir = Paths.get(uploadPath).normalize();
        try {
            Files.createDirectories(uploadDir);
        } catch (IOException e) {
            throw new RuntimeException("创建上传目录失败", e);
        }
        String safeFileName = System.currentTimeMillis() + "_" + fileName;
        Path filePath = uploadDir.resolve(safeFileName).normalize();
        try {
            Files.writeString(filePath, textContent, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new RuntimeException("写入文本文件失败: " + filePath, e);
        }

        String scope = (conversationId != null && !conversationId.isBlank()) ? "session" : "global";
        String scopePath = scope.equals("session") ? conversationId.trim() : "global";

        // 先保存获取 docId
        KnowledgeDocument document = new KnowledgeDocument();
        document.setDocTitle(fileName);
        document.setStatus(DocumentStatus.UPLOADED);
        document.setConversationId(conversationId != null && !conversationId.isBlank() ? conversationId.trim() : null);
        document.setExtension(toJson(Map.of(
                "fileSize", (long) textContent.getBytes(StandardCharsets.UTF_8).length,
                "contentType", "text/markdown",
                "importSource", "research-feed"
        )));
        knowledgeDocumentService.save(document);
        Long docId = document.getDocId();

        // 上传到 MinIO: docs/{scope}/md/{docId}/{filename}
        String objectName = "docs/" + scopePath + "/md/" + docId + "/" + fileName;
        String convertedUrl;
        try {
            byte[] content = textContent.getBytes(StandardCharsets.UTF_8);
            convertedUrl = fileStorageService.uploadFile(objectName, content, "text/markdown");
        } catch (Exception e) {
            logger.warn("MinIO upload failed for text, using local path: {}", e.getMessage());
            convertedUrl = filePath.toString();
        }

        document.setDocUrl(convertedUrl);
        document.setConvertedDocUrl(convertedUrl);
        document.setStatus(DocumentStatus.CONVERTED);
        knowledgeDocumentService.updateById(document);

        logger.info("文本导入: fileName={}, docId={}, conversationId={}, scope={}, minioPath={}",
                fileName, docId, conversationId, scope, objectName);

        eventPublisher.publishEvent(new DocumentConvertedEvent(this, docId));
        return document;
    }

    @Override
    @Transactional
    public void completePdfParsing(Long documentId, String markdownContent) {
        completePdfParsing(documentId, markdownContent, true);
    }

    @Override
    @Transactional
    public void completePdfParsing(Long documentId, String markdownContent, boolean publishEvent) {
        KnowledgeDocument document = knowledgeDocumentService.getById(documentId);
        if (document == null) {
            throw new IllegalArgumentException("文档不存在: " + documentId);
        }

        String scopePath = (document.getConversationId() != null && !document.getConversationId().isBlank())
                ? document.getConversationId() : "global";

        // 上传 Markdown 到 MinIO: docs/{scope}/md/{docId}/{filename.md}
        String mdFileName = document.getDocTitle().replaceAll("\\.pdf$", ".md");
        String objectName = "docs/" + scopePath + "/md/" + documentId + "/" + mdFileName;
        String convertedUrl;
        try {
            convertedUrl = fileStorageService.uploadFile(objectName,
                    markdownContent.getBytes(StandardCharsets.UTF_8), "text/markdown");
        } catch (Exception e) {
            throw new RuntimeException("Markdown 上传 MinIO 失败: " + e.getMessage(), e);
        }

        document.setConvertedDocUrl(convertedUrl);
        document.setStatus(DocumentStatus.CONVERTED);
        knowledgeDocumentService.updateById(document);

        logger.info("PDF 解析完成: docId={}, convertedUrl={}", documentId, convertedUrl);

        if (publishEvent) {
            eventPublisher.publishEvent(new DocumentConvertedEvent(this, documentId));
        }
    }

    @Override
    @Transactional
    public void completePdfParsingAndIndex(Long documentId, String markdownContent) {
        completePdfParsing(documentId, markdownContent, false);
        split(documentId, false);
        embedAndStore(documentId);
    }

    @Override
    @Transactional
    public int split(Long documentId) {
        return split(documentId, true);
    }

    int split(Long documentId, boolean publishEvent) {
        KnowledgeDocument document = knowledgeDocumentService.getById(documentId);
        if (document == null) {
            throw new IllegalArgumentException("文档不存在: " + documentId);
        }
        if (document.getStatus() == DocumentStatus.CHUNKED || document.getStatus() == DocumentStatus.VECTOR_STORED) {
            return Math.toIntExact(knowledgeSegmentService.count(new LambdaQueryWrapper<KnowledgeSegment>()
                    .eq(KnowledgeSegment::getDocumentId, documentId)));
        }
        if (document.getStatus() != DocumentStatus.CONVERTED) {
            throw new IllegalStateException("文档状态不是 CONVERTED: " + document.getStatus());
        }

        String content = readDocumentContent(document);

        List<DocumentChunk> chunks = documentChunkService.chunkDocument(content, document.getDocUrl());
        String source = vectorIndexService.normalizeSource(document.getDocUrl());
        String extension = extensionOf(document.getDocTitle());
        String fileName = document.getDocTitle();

        List<KnowledgeSegment> segments = chunks.stream().map(chunk -> {
            Map<String, Object> metadata = new HashMap<>(chunk.getMetadata());
            metadata.put(MetadataKeys.DOC_ID, document.getDocId());
            metadata.put(MetadataKeys.SOURCE, source);
            metadata.put(MetadataKeys.EXTENSION, extension);
            metadata.put(MetadataKeys.FILE_NAME, fileName);

            if (document.getConversationId() != null && !document.getConversationId().isBlank()) {
                metadata.put(MetadataKeys.KB_SCOPE, "session");
                metadata.put(MetadataKeys.SESSION_ID, document.getConversationId());
            } else {
                metadata.put(MetadataKeys.KB_SCOPE, "global");
            }

            KnowledgeSegment segment = new KnowledgeSegment();
            segment.setText(chunk.getContent());
            segment.setChunkId(chunk.getChunkId());
            segment.setMetadata(toJson(metadata));
            segment.setDocumentId(document.getDocId());
            segment.setChunkOrder(chunk.getChunkIndex());
            segment.setSkipEmbedding(chunk.getSkipEmbedding());
            segment.setStatus(SegmentStatus.STORED);
            return segment;
        }).toList();

        if (!segments.isEmpty()) {
            knowledgeSegmentService.saveBatch(segments);
        }

        logger.info("文档分段: docId={}, conversationId={}, segmentCount={}",
                document.getDocId(), document.getConversationId(), segments.size());

        document.setStatus(DocumentStatus.CHUNKED);
        knowledgeDocumentService.updateById(document);
        if (publishEvent) {
            eventPublisher.publishEvent(new DocumentChunkedEvent(this, document.getDocId(), segments.size()));
        }
        return segments.size();
    }

    @Override
    @Transactional
    public boolean embedAndStore(Long documentId) {
        KnowledgeDocument document = knowledgeDocumentService.getById(documentId);
        if (document == null) {
            throw new IllegalArgumentException("文档不存在: " + documentId);
        }
        if (document.getStatus() != DocumentStatus.CHUNKED) {
            throw new IllegalStateException("文档状态不是 CHUNKED: " + document.getStatus());
        }

        List<KnowledgeSegment> segments = knowledgeSegmentService.list(new LambdaQueryWrapper<KnowledgeSegment>()
                .eq(KnowledgeSegment::getDocumentId, documentId)
                .eq(KnowledgeSegment::getStatus, SegmentStatus.STORED)
                .eq(KnowledgeSegment::getSkipEmbedding, 0));

        for (KnowledgeSegment segment : segments) {
            try {
                List<Float> embedding = embeddingService.generateEmbedding(segment.getText());
                Map<String, Object> metadata = parseExtension(segment.getMetadata());
                vectorIndexService.insertToMilvus(
                        segment.getChunkId(), segment.getText(), embedding, metadata);
                segment.setEmbeddingId(segment.getChunkId());
                segment.setStatus(SegmentStatus.VECTOR_STORED);
                knowledgeSegmentService.updateById(segment);
            } catch (Exception e) {
                segment.setStatus(SegmentStatus.FAILED);
                knowledgeSegmentService.updateById(segment);
                throw new RuntimeException("分段向量化失败, chunkId=" + segment.getChunkId(), e);
            }
        }

        long remaining = knowledgeSegmentService.count(new LambdaQueryWrapper<KnowledgeSegment>()
                .eq(KnowledgeSegment::getDocumentId, documentId)
                .eq(KnowledgeSegment::getStatus, SegmentStatus.STORED)
                .eq(KnowledgeSegment::getSkipEmbedding, 0));
        if (remaining == 0) {
            document.setStatus(DocumentStatus.VECTOR_STORED);
            knowledgeDocumentService.updateById(document);
            return true;
        }
        return false;
    }

    @Override
    @Transactional
    public void cleanupConversationDocuments(String conversationId, List<Long> documentIds) {
        if (conversationId == null || conversationId.isBlank() || documentIds == null || documentIds.isEmpty()) {
            return;
        }

        List<KnowledgeDocument> documents = knowledgeDocumentService.list(new LambdaQueryWrapper<KnowledgeDocument>()
                .in(KnowledgeDocument::getDocId, documentIds));
        List<KnowledgeDocument> scopedDocuments = documents.stream()
                .filter(document -> conversationId.equals(document.getConversationId()))
                .filter(document -> document.getStatus() != DocumentStatus.DELETED)
                .toList();
        if (scopedDocuments.isEmpty()) {
            return;
        }

        try {
            vectorIndexService.deleteByConversationId(conversationId);
        } catch (Exception e) {
            for (KnowledgeDocument document : scopedDocuments) {
                markDocumentDeleteFailed(document, e);
            }
            return;
        }

        for (KnowledgeDocument document : scopedDocuments) {
            try {
                deleteMinioObject(document.getDocUrl());
                deleteMinioObject(document.getConvertedDocUrl());
                knowledgeSegmentService.evictTextCacheByDocumentId(document.getDocId());
                knowledgeSegmentService.remove(new LambdaQueryWrapper<KnowledgeSegment>()
                        .eq(KnowledgeSegment::getDocumentId, document.getDocId()));
                markDocumentDeleted(document);
                logger.info("会话文档清理完成: conversationId={}, docId={}",
                        conversationId, document.getDocId());
            } catch (Exception e) {
                logger.warn("会话文档清理失败: conversationId={}, docId={}, error={}",
                        conversationId, document.getDocId(), e.getMessage(), e);
                markDocumentDeleteFailed(document, e);
            }
        }
    }

    @Override
    public void markDocumentFailed(Long documentId, Exception exception) {
        KnowledgeDocument document = knowledgeDocumentService.getById(documentId);
        if (document == null) {
            return;
        }
        Map<String, Object> extension = parseExtension(document.getExtension());
        extension.put("errorMessage", exception.getMessage());
        document.setExtension(toJson(extension));
        document.setStatus(DocumentStatus.FAILED);
        knowledgeDocumentService.updateById(document);
    }

    // ==================== private helpers ====================

    private String readDocumentContent(KnowledgeDocument document) {
        String convertedUrl = document.getConvertedDocUrl();
        if (convertedUrl != null && convertedUrl.startsWith("http")) {
            // 优先通过 MinIO SDK 读取（带鉴权，避免 bucket policy / 网络问题）
            String objectName = fileStorageService.extractObjectName(convertedUrl);
            if (objectName != null) {
                try (InputStream is = fileStorageService.downloadFile(objectName)) {
                    return new String(is.readAllBytes(), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    logger.warn("通过 MinIO SDK 读取失败, objectName={}, 尝试 HTTP 直连: {}", objectName, e.getMessage());
                }
            }
            // fallback: HTTP 直连（公开 bucket 场景）
            try {
                URI uri = encodeUri(convertedUrl);
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(30)).build();
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(uri)
                        .GET().timeout(Duration.ofSeconds(60)).build();
                HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 200) {
                    return response.body();
                }
                throw new RuntimeException("下载文档失败: HTTP " + response.statusCode());
            } catch (Exception e) {
                throw new RuntimeException("读取 MinIO 文档失败: " + convertedUrl, e);
            }
        }
        // fallback: 本地文件
        Path path = Paths.get(convertedUrl).normalize();
        try {
            return Files.readString(path);
        } catch (IOException e) {
            throw new UncheckedIOException("读取文档失败: " + path, e);
        }
    }

    /**
     * 将可能包含中文等非 ASCII 字符的 URL 转为合法的 URI。
     * 对路径中的每一段单独进行 URL 编码，保留分隔符 '/'。
     */
    private URI encodeUri(String rawUrl) throws Exception {
        URL url = new URL(rawUrl);
        String path = url.getPath();
        // 对路径中每段分别编码
        String[] segments = path.split("/", -1);
        StringBuilder encodedPath = new StringBuilder();
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) encodedPath.append("/");
            if (!segments[i].isEmpty()) {
                encodedPath.append(URLEncoder.encode(segments[i], StandardCharsets.UTF_8).replace("+", "%20"));
            }
        }
        // 重新组装 URI
        int port = url.getPort();
        return new URI(url.getProtocol(), null, url.getHost(), port, encodedPath.toString(), url.getQuery(), null);
    }

    private String uploadToMinioOrFallback(MultipartFile file, String objectName, Path localPath) {
        try {
            return fileStorageService.uploadFile(file, objectName);
        } catch (Exception e) {
            logger.warn("MinIO upload failed, using local path: {}", e.getMessage());
            return localPath.toString();
        }
    }

    private void removeExistingDocumentData(KnowledgeDocument document) {
        vectorIndexService.deleteExistingData(document.getDocUrl());
        knowledgeSegmentService.evictTextCacheByDocumentId(document.getDocId());
        knowledgeSegmentService.remove(new LambdaQueryWrapper<KnowledgeSegment>()
                .eq(KnowledgeSegment::getDocumentId, document.getDocId()));
        knowledgeDocumentService.removeById(document.getDocId());
    }

    private void deleteMinioObject(String fileUrl) throws Exception {
        if (fileUrl == null || fileUrl.isBlank()) {
            return;
        }
        String objectName = fileStorageService.extractObjectName(fileUrl);
        if (objectName != null && !objectName.isBlank()) {
            fileStorageService.deleteFile(objectName);
        }
    }

    private void markDocumentDeleted(KnowledgeDocument document) {
        Map<String, Object> extension = parseExtension(document.getExtension());
        extension.put("cleanupFinishedAt", LocalDateTime.now().toString());
        extension.remove("cleanupError");
        extension.remove("cleanupFailedAt");
        document.setExtension(toJson(extension));
        document.setStatus(DocumentStatus.DELETED);
        knowledgeDocumentService.updateById(document);
    }

    private void markDocumentDeleteFailed(KnowledgeDocument document, Exception exception) {
        Map<String, Object> extension = parseExtension(document.getExtension());
        extension.put("cleanupFailedAt", LocalDateTime.now().toString());
        extension.put("cleanupError", exception.getMessage());
        document.setExtension(toJson(extension));
        document.setStatus(DocumentStatus.DELETE_FAILED);
        knowledgeDocumentService.updateById(document);
    }

    private String extensionOf(String fileName) {
        int dotIndex = fileName == null ? -1 : fileName.lastIndexOf('.');
        return dotIndex > -1 ? fileName.substring(dotIndex) : "";
    }

    private String sanitizeAcademicPdfTitle(String title, String externalId) {
        String rawTitle = title;
        if (rawTitle == null || rawTitle.isBlank()) {
            rawTitle = externalId;
        }
        if (rawTitle == null || rawTitle.isBlank()) {
            rawTitle = "academic-paper";
        }

        String sanitized = rawTitle.replaceAll("[\\\\/:*?\"<>|]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (sanitized.isBlank()) {
            sanitized = "academic-paper";
        }
        if (sanitized.length() > 120) {
            sanitized = sanitized.substring(0, 120).trim();
        }
        if (!sanitized.toLowerCase().endsWith(".pdf")) {
            sanitized = sanitized + ".pdf";
        }
        return sanitized;
    }

    private Map<String, Object> parseExtension(String extension) {
        if (extension == null || extension.isBlank()) {
            return new HashMap<>();
        }
        try {
            return OBJECT_MAPPER.readValue(extension, new TypeReference<>() {});
        } catch (IOException e) {
            return new HashMap<>();
        }
    }

    private String toJson(Map<String, Object> value) {
        try {
            return OBJECT_MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("JSON 序列化失败", e);
        }
    }
}
