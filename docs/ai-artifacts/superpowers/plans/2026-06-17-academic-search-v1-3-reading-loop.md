# Academic Search v1.3 Reading Loop Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a user-selected arXiv full-paper reading loop for `academic-search`, reusing existing MinerU parsing and current-conversation RAG indexing.

**Architecture:** Keep Spring AI Alibaba Skills as the chat entry point. Save the latest academic-search results per conversation, let users select a numbered paper by chat or frontend button, then run one shared reading service that resolves the selected paper, parses its arXiv PDF with MinerU, indexes the Markdown in the current conversation, and returns structured evidence for a reading card.

**Tech Stack:** Java 21, Spring Boot 3.2, Spring AI Alibaba Skills, Maven, MinerU cloud client, MinIO, Milvus, vanilla JS frontend.

---

## File Structure

- Create: `src/main/java/org/yun/service/academic/AcademicSearchSessionStore.java`
  - In-memory latest-result store keyed by `conversationId`.
- Create: `src/main/java/org/yun/service/academic/AcademicPaperReadingService.java`
  - Main orchestration for `conversationId + oneBasedIndex`.
- Create: `src/main/java/org/yun/dto/AcademicPaperReadingResultDto.java`
  - Tool/API result DTO with status, stage messages, selected paper metadata, document ID, evidence, retry flag, and downgrade note.
- Create: `src/main/java/org/yun/dto/AcademicPaperReadingRequest.java`
  - REST request body for frontend button path.
- Create: `src/main/java/org/yun/controller/AcademicPaperReadingController.java`
  - Frontend API endpoint for the `精读` button.
- Modify: `src/main/java/org/yun/agent/tool/AcademicSearchTools.java`
  - Save latest search results and add `readAcademicPaperFromLastSearch`.
- Modify: `src/main/java/org/yun/service/ChatService.java`
  - Bind `AcademicSearchTools` to the current conversation in the Skills hook.
- Modify: `src/main/java/org/yun/document/service/DocumentProcessService.java`
  - Add synchronous remote-PDF registration/indexing methods for reading-loop use.
- Modify: `src/main/java/org/yun/document/service/impl/DocumentProcessServiceImpl.java`
  - Implement remote PDF document registration and synchronous Markdown indexing.
- Modify: `src/main/resources/skills/academic-search/SKILL.md`
  - Update skill instructions for numbered results and user-selected full reading.
- Modify: `src/main/resources/static/app.js`
  - Render `精读` buttons for academic-search results and call the new API.
- Modify: `src/main/resources/static/styles.css`
  - Add compact paper action button and reading-stage styles.
- Test: `src/test/java/org/yun/service/academic/AcademicSearchSessionStoreTest.java`
- Test: `src/test/java/org/yun/service/academic/AcademicPaperReadingServiceTest.java`
- Test: `src/test/java/org/yun/agent/tool/AcademicSearchToolsTest.java`
- Test: `src/test/java/org/yun/service/ChatServiceTest.java`
- Test: `src/test/java/org/yun/controller/AcademicPaperReadingControllerTest.java`
- Docs: `docs/ai-artifacts/academic-search-v1.3-reading-loop-smoke-test.md`

## Task 1: Latest Search Result Store

**Files:**
- Create: `src/main/java/org/yun/service/academic/AcademicSearchSessionStore.java`
- Test: `src/test/java/org/yun/service/academic/AcademicSearchSessionStoreTest.java`

- [ ] **Step 1: Write the failing store tests**

Create `src/test/java/org/yun/service/academic/AcademicSearchSessionStoreTest.java`:

```java
package org.yun.service.academic;

import org.junit.jupiter.api.Test;
import org.yun.dto.AcademicSearchResultDto;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcademicSearchSessionStoreTest {

    @Test
    void savesDefensiveCopyAndSelectsOneBasedIndex() {
        AcademicSearchSessionStore store = new AcademicSearchSessionStore();
        AcademicSearchResultDto first = paper("First paper");
        AcademicSearchResultDto second = paper("Second paper");

        store.save("conversation-1", List.of(first, second));

        assertEquals("First paper", store.select("conversation-1", 1).getTitle());
        assertEquals("Second paper", store.select("conversation-1", 2).getTitle());
        assertEquals(2, store.get("conversation-1").size());
    }

    @Test
    void rejectsMissingConversationState() {
        AcademicSearchSessionStore store = new AcademicSearchSessionStore();

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> store.select("conversation-404", 1));

        assertEquals("请先搜索论文，我会保存最近一次搜索结果，然后你可以选择第 N 篇精读。", error.getMessage());
    }

    @Test
    void rejectsOutOfRangeOneBasedIndex() {
        AcademicSearchSessionStore store = new AcademicSearchSessionStore();
        store.save("conversation-1", List.of(paper("Only paper")));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> store.select("conversation-1", 2));

        assertEquals("最近一次搜索只有 1 篇，可选择 1-1。", error.getMessage());
    }

    @Test
    void ignoresBlankConversationIdAndEmptyResults() {
        AcademicSearchSessionStore store = new AcademicSearchSessionStore();

        store.save(" ", List.of(paper("Hidden")));
        store.save("conversation-1", List.of());

        assertTrue(store.get(" ").isEmpty());
        assertTrue(store.get("conversation-1").isEmpty());
    }

    private AcademicSearchResultDto paper(String title) {
        AcademicSearchResultDto dto = new AcademicSearchResultDto();
        dto.setTitle(title);
        return dto;
    }
}
```

- [ ] **Step 2: Run the focused test to verify it fails**

Run:

```powershell
mvn -Dtest=AcademicSearchSessionStoreTest test
```

Expected: compile failure or test failure because `AcademicSearchSessionStore` does not exist.

- [ ] **Step 3: Implement the store**

Create `src/main/java/org/yun/service/academic/AcademicSearchSessionStore.java`:

```java
package org.yun.service.academic;

import org.springframework.stereotype.Component;
import org.yun.dto.AcademicSearchResultDto;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Component
public class AcademicSearchSessionStore {

    private final ConcurrentMap<String, List<AcademicSearchResultDto>> latestResults = new ConcurrentHashMap<>();

    public void save(String conversationId, List<AcademicSearchResultDto> results) {
        if (conversationId == null || conversationId.isBlank() || results == null || results.isEmpty()) {
            return;
        }
        latestResults.put(conversationId.trim(), List.copyOf(results));
    }

    public List<AcademicSearchResultDto> get(String conversationId) {
        if (conversationId == null || conversationId.isBlank()) {
            return List.of();
        }
        return new ArrayList<>(latestResults.getOrDefault(conversationId.trim(), List.of()));
    }

    public AcademicSearchResultDto select(String conversationId, int oneBasedIndex) {
        List<AcademicSearchResultDto> results = get(conversationId);
        if (results.isEmpty()) {
            throw new IllegalStateException("请先搜索论文，我会保存最近一次搜索结果，然后你可以选择第 N 篇精读。");
        }
        if (oneBasedIndex < 1 || oneBasedIndex > results.size()) {
            throw new IllegalArgumentException("最近一次搜索只有 " + results.size()
                    + " 篇，可选择 1-" + results.size() + "。");
        }
        return results.get(oneBasedIndex - 1);
    }
}
```

- [ ] **Step 4: Run the focused test to verify it passes**

Run:

```powershell
mvn -Dtest=AcademicSearchSessionStoreTest test
```

Expected: `Tests run: 4, Failures: 0, Errors: 0`.

- [ ] **Step 5: Commit**

```powershell
git add src/main/java/org/yun/service/academic/AcademicSearchSessionStore.java src/test/java/org/yun/service/academic/AcademicSearchSessionStoreTest.java
git commit -m "feat: store latest academic search results"
```

## Task 2: Document Service Support for Remote Academic PDFs

**Files:**
- Modify: `src/main/java/org/yun/document/service/DocumentProcessService.java`
- Modify: `src/main/java/org/yun/document/service/impl/DocumentProcessServiceImpl.java`
- Test: `src/test/java/org/yun/document/service/impl/DocumentProcessServiceImplAcademicPdfTest.java`

- [ ] **Step 1: Write the failing document-service tests**

Create `src/test/java/org/yun/document/service/impl/DocumentProcessServiceImplAcademicPdfTest.java`:

```java
package org.yun.document.service.impl;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.yun.document.constant.DocumentStatus;
import org.yun.document.entity.KnowledgeDocument;
import org.yun.document.service.KnowledgeDocumentService;
import org.yun.document.service.KnowledgeSegmentService;
import org.yun.service.DocumentChunkService;
import org.yun.service.FileStorageService;
import org.yun.service.VectorEmbeddingService;
import org.yun.service.VectorIndexService;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentProcessServiceImplAcademicPdfTest {

    @Test
    void registerRemotePdfCreatesSessionScopedAcademicDocument() {
        KnowledgeDocumentService documentService = mock(KnowledgeDocumentService.class);
        DocumentProcessServiceImpl service = service(documentService);

        when(documentService.save(any(KnowledgeDocument.class))).thenAnswer(invocation -> {
            KnowledgeDocument document = invocation.getArgument(0);
            document.setDocId(42L);
            return true;
        });

        KnowledgeDocument document = service.registerRemotePdf(
                "conversation-1",
                "2601.12345v1",
                "Smart Livestock Vision",
                "https://arxiv.org/pdf/2601.12345v1.pdf",
                Map.of("source", "arXiv", "arxivId", "2601.12345v1"));

        assertEquals(42L, document.getDocId());
        assertEquals("Smart Livestock Vision.pdf", document.getDocTitle());
        assertEquals("conversation-1", document.getConversationId());
        assertEquals("https://arxiv.org/pdf/2601.12345v1.pdf", document.getDocUrl());
        assertEquals(DocumentStatus.UPLOADED, document.getStatus());
        assertTrue(document.getExtension().contains("\"parseMethod\":\"mineru-cloud\""));
        assertTrue(document.getExtension().contains("\"source\":\"arXiv\""));
        verify(documentService).save(any(KnowledgeDocument.class));
    }

    @Test
    void completePdfParsingAndIndexRunsConvertedChunkAndVectorSteps() {
        KnowledgeDocumentService documentService = mock(KnowledgeDocumentService.class);
        DocumentProcessServiceImpl service = org.mockito.spy(service(documentService));

        service.completePdfParsingAndIndex(42L, "# Abstract\ncontent");

        verify(service).completePdfParsing(42L, "# Abstract\ncontent", false);
        verify(service).split(42L);
        verify(service).embedAndStore(42L);
    }

    private DocumentProcessServiceImpl service(KnowledgeDocumentService documentService) {
        return new DocumentProcessServiceImpl(
                documentService,
                mock(KnowledgeSegmentService.class),
                mock(DocumentChunkService.class),
                mock(VectorEmbeddingService.class),
                mock(VectorIndexService.class),
                mock(ApplicationEventPublisher.class),
                mock(FileStorageService.class)
        );
    }
}
```

- [ ] **Step 2: Run the focused test to verify it fails**

Run:

```powershell
mvn -Dtest=DocumentProcessServiceImplAcademicPdfTest test
```

Expected: compile failure because `registerRemotePdf`, `completePdfParsingAndIndex`, and the overload with `publishEvent` do not exist.

- [ ] **Step 3: Extend `DocumentProcessService`**

Modify `src/main/java/org/yun/document/service/DocumentProcessService.java`:

```java
KnowledgeDocument registerRemotePdf(String conversationId,
                                    String externalId,
                                    String title,
                                    String pdfUrl,
                                    java.util.Map<String, Object> metadata);

void completePdfParsing(Long documentId, String markdownContent, boolean publishEvent);

void completePdfParsingAndIndex(Long documentId, String markdownContent);
```

Keep the existing `void completePdfParsing(Long documentId, String markdownContent);` method.

- [ ] **Step 4: Implement remote registration and sync indexing**

Modify `DocumentProcessServiceImpl`:

```java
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

    String normalizedTitle = sanitizeAcademicPdfTitle(title, externalId);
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
    document.setDocTitle(normalizedTitle);
    document.setStatus(DocumentStatus.UPLOADED);
    document.setConversationId(conversationId.trim());
    document.setDocUrl(pdfUrl.trim());
    document.setExtension(toJson(extension));
    knowledgeDocumentService.save(document);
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
    split(documentId);
    embedAndStore(documentId);
}

private String sanitizeAcademicPdfTitle(String title, String fallbackId) {
    String base = title == null || title.isBlank() ? fallbackId : title;
    if (base == null || base.isBlank()) {
        base = "academic-paper";
    }
    String sanitized = base.replaceAll("[\\\\/:*?\"<>|]", " ").replaceAll("\\s+", " ").trim();
    if (sanitized.length() > 120) {
        sanitized = sanitized.substring(0, 120).trim();
    }
    return sanitized.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf") ? sanitized : sanitized + ".pdf";
}
```

When editing, replace the old body of `completePdfParsing(Long, String)` with the overload delegation instead of keeping two duplicated implementations.

- [ ] **Step 5: Run the focused test**

Run:

```powershell
mvn -Dtest=DocumentProcessServiceImplAcademicPdfTest test
```

Expected: `Tests run: 2, Failures: 0, Errors: 0`.

- [ ] **Step 6: Commit**

```powershell
git add src/main/java/org/yun/document/service/DocumentProcessService.java src/main/java/org/yun/document/service/impl/DocumentProcessServiceImpl.java src/test/java/org/yun/document/service/impl/DocumentProcessServiceImplAcademicPdfTest.java
git commit -m "feat: register academic PDFs for session parsing"
```

## Task 3: Academic Paper Reading Service

**Files:**
- Create: `src/main/java/org/yun/dto/AcademicPaperReadingResultDto.java`
- Create: `src/main/java/org/yun/service/academic/AcademicPaperReadingService.java`
- Test: `src/test/java/org/yun/service/academic/AcademicPaperReadingServiceTest.java`

- [ ] **Step 1: Write the failing service tests**

Create `src/test/java/org/yun/service/academic/AcademicPaperReadingServiceTest.java`:

```java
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
        assertTrue(result.getStageMessages().contains("正在提交 arXiv PDF 到 MinerU"));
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
        store.save("conversation-1", List.of(paper));

        AcademicPaperReadingService service = new AcademicPaperReadingService(
                store, mock(DocumentProcessService.class), mock(PdfParseService.class));

        AcademicPaperReadingResultDto result = service.readFromLastSearch("conversation-1", 1);

        assertEquals("ABSTRACT_ONLY", result.getStatus());
        assertTrue(result.getDowngradeNote().contains("v1.3 仅支持 arXiv PDF"));
        assertFalse(result.isFullTextRead());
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
```

- [ ] **Step 2: Run the focused test to verify it fails**

Run:

```powershell
mvn -Dtest=AcademicPaperReadingServiceTest test
```

Expected: compile failure because `AcademicPaperReadingService` and `AcademicPaperReadingResultDto` do not exist.

- [ ] **Step 3: Create the reading result DTO**

Create `src/main/java/org/yun/dto/AcademicPaperReadingResultDto.java`:

```java
package org.yun.dto;

import java.util.ArrayList;
import java.util.List;

public class AcademicPaperReadingResultDto {

    private String status;
    private boolean fullTextRead;
    private boolean retryable;
    private Long documentId;
    private String title;
    private String source;
    private String arxivId;
    private String url;
    private String pdfUrl;
    private String evidenceMarkdown;
    private String downgradeNote;
    private String errorMessage;
    private List<String> stageMessages = new ArrayList<>();

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public boolean isFullTextRead() { return fullTextRead; }
    public void setFullTextRead(boolean fullTextRead) { this.fullTextRead = fullTextRead; }
    public boolean isRetryable() { return retryable; }
    public void setRetryable(boolean retryable) { this.retryable = retryable; }
    public Long getDocumentId() { return documentId; }
    public void setDocumentId(Long documentId) { this.documentId = documentId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public String getArxivId() { return arxivId; }
    public void setArxivId(String arxivId) { this.arxivId = arxivId; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public String getPdfUrl() { return pdfUrl; }
    public void setPdfUrl(String pdfUrl) { this.pdfUrl = pdfUrl; }
    public String getEvidenceMarkdown() { return evidenceMarkdown; }
    public void setEvidenceMarkdown(String evidenceMarkdown) { this.evidenceMarkdown = evidenceMarkdown; }
    public String getDowngradeNote() { return downgradeNote; }
    public void setDowngradeNote(String downgradeNote) { this.downgradeNote = downgradeNote; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public List<String> getStageMessages() { return stageMessages; }
    public void setStageMessages(List<String> stageMessages) {
        this.stageMessages = stageMessages == null ? new ArrayList<>() : new ArrayList<>(stageMessages);
    }
}
```

- [ ] **Step 4: Implement the reading service**

Create `src/main/java/org/yun/service/academic/AcademicPaperReadingService.java`:

```java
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
import java.util.Map;

@Service
public class AcademicPaperReadingService {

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

        if (selected.getPdfUrl() == null || selected.getPdfUrl().isBlank()) {
            stages.add("未找到可自动精读的 arXiv PDF 链接");
            result.setStatus("ABSTRACT_ONLY");
            result.setFullTextRead(false);
            result.setRetryable(false);
            result.setDowngradeNote("v1.3 仅支持 arXiv PDF 全文精读；当前只能基于标题、摘要和元数据回答。");
            result.setStageMessages(stages);
            return result;
        }

        try {
            stages.add("正在提交 arXiv PDF 到 MinerU");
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
        return trimmed.length() <= 12000 ? trimmed : trimmed.substring(0, 12000);
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }
}
```

- [ ] **Step 5: Run the focused test**

Run:

```powershell
mvn -Dtest=AcademicPaperReadingServiceTest test
```

Expected: `Tests run: 3, Failures: 0, Errors: 0`.

- [ ] **Step 6: Commit**

```powershell
git add src/main/java/org/yun/dto/AcademicPaperReadingResultDto.java src/main/java/org/yun/service/academic/AcademicPaperReadingService.java src/test/java/org/yun/service/academic/AcademicPaperReadingServiceTest.java
git commit -m "feat: read selected academic papers with MinerU"
```

## Task 4: Academic Search Tool Binding and Reading Tool

**Files:**
- Modify: `src/main/java/org/yun/agent/tool/AcademicSearchTools.java`
- Modify: `src/main/java/org/yun/service/ChatService.java`
- Test: `src/test/java/org/yun/agent/tool/AcademicSearchToolsTest.java`
- Test: `src/test/java/org/yun/service/ChatServiceTest.java`

- [ ] **Step 1: Extend tool tests**

Modify `AcademicSearchToolsTest` with these additional tests:

```java
@Test
void savesSearchResultsWhenScopedToConversation() {
    AcademicSearchService service = mock(AcademicSearchService.class);
    org.yun.service.academic.AcademicSearchSessionStore store =
            mock(org.yun.service.academic.AcademicSearchSessionStore.class);
    org.yun.service.academic.AcademicPaperReadingService readingService =
            mock(org.yun.service.academic.AcademicPaperReadingService.class);
    AcademicSearchTools tools = new AcademicSearchTools(service, store, readingService)
            .scopedToConversation("conversation-1");
    String query = "smart livestock behavior recognition";
    org.yun.dto.AcademicSearchResultDto paper = new org.yun.dto.AcademicSearchResultDto();
    when(service.search(query, 8)).thenReturn(List.of(paper));

    assertEquals(List.of(paper), tools.searchAcademicPapers(query));

    verify(store).save("conversation-1", List.of(paper));
}

@Test
void readToolDelegatesToReadingServiceWithBoundConversation() {
    AcademicSearchService service = mock(AcademicSearchService.class);
    org.yun.service.academic.AcademicSearchSessionStore store =
            mock(org.yun.service.academic.AcademicSearchSessionStore.class);
    org.yun.service.academic.AcademicPaperReadingService readingService =
            mock(org.yun.service.academic.AcademicPaperReadingService.class);
    org.yun.dto.AcademicPaperReadingResultDto expected = new org.yun.dto.AcademicPaperReadingResultDto();
    when(readingService.readFromLastSearch("conversation-1", 2)).thenReturn(expected);

    AcademicSearchTools tools = new AcademicSearchTools(service, store, readingService)
            .scopedToConversation("conversation-1");

    assertEquals(expected, tools.readAcademicPaperFromLastSearch(2));
    verify(readingService).readFromLastSearch("conversation-1", 2);
}
```

Modify the existing constructor usage in the first test:

```java
AcademicSearchTools tools = new AcademicSearchTools(service);
```

should remain valid, so the production class must keep a one-argument constructor for existing tests and wiring.

- [ ] **Step 2: Extend ChatService tests**

Modify `ChatServiceTest`:

```java
@Test
void academicSearchToolsAreBoundToConversationInSkillsHook() {
    ChatService service = new ChatService();
    AcademicSearchTools tools = mock(AcademicSearchTools.class);
    AcademicSearchTools scoped = mock(AcademicSearchTools.class);
    org.mockito.Mockito.when(tools.scopedToConversation("conversation-1")).thenReturn(scoped);
    ReflectionTestUtils.setField(service, "academicSearchTools", tools);
    ReflectionTestUtils.setField(service, "skillsClasspathPath", "skills");

    var hook = service.buildSkillsHook("conversation-1");

    assertNotNull(hook);
    verify(tools).scopedToConversation("conversation-1");
}
```

- [ ] **Step 3: Run focused tests to verify they fail**

Run:

```powershell
mvn -Dtest=AcademicSearchToolsTest,ChatServiceTest test
```

Expected: compile failure because `AcademicSearchTools` does not expose the new constructor, scope method, or reading tool, and `ChatService.buildSkillsHook(String)` does not exist.

- [ ] **Step 4: Modify `AcademicSearchTools`**

Replace the class with a scoped version:

```java
package org.yun.agent.tool;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;
import org.yun.dto.AcademicPaperReadingResultDto;
import org.yun.dto.AcademicSearchResultDto;
import org.yun.service.AcademicSearchService;
import org.yun.service.academic.AcademicPaperReadingService;
import org.yun.service.academic.AcademicSearchSessionStore;

import java.util.List;

@Component
public class AcademicSearchTools {

    private final AcademicSearchService academicSearchService;
    private final AcademicSearchSessionStore sessionStore;
    private final AcademicPaperReadingService readingService;
    private final String conversationId;

    public AcademicSearchTools(AcademicSearchService academicSearchService) {
        this(academicSearchService, null, null, null);
    }

    public AcademicSearchTools(AcademicSearchService academicSearchService,
                               AcademicSearchSessionStore sessionStore,
                               AcademicPaperReadingService readingService) {
        this(academicSearchService, sessionStore, readingService, null);
    }

    private AcademicSearchTools(AcademicSearchService academicSearchService,
                                AcademicSearchSessionStore sessionStore,
                                AcademicPaperReadingService readingService,
                                String conversationId) {
        this.academicSearchService = academicSearchService;
        this.sessionStore = sessionStore;
        this.readingService = readingService;
        this.conversationId = conversationId;
    }

    public AcademicSearchTools scopedToConversation(String conversationId) {
        return new AcademicSearchTools(academicSearchService, sessionStore, readingService, conversationId);
    }

    @Tool(description = "Search external academic papers via configured academic metadata sources such as arXiv and optional OpenAlex. Use concise English academic keywords for Chinese or conversational input. Returns up to 8 numbered abstract-level paper metadata results and saves them as the latest academic-search results for this conversation.")
    public List<AcademicSearchResultDto> searchAcademicPapers(
            @ToolParam(description = "Research topic, paper title, or concise English academic search query") String query) {
        List<AcademicSearchResultDto> results = academicSearchService.search(query, 8);
        if (sessionStore != null && conversationId != null && !conversationId.isBlank()) {
            sessionStore.save(conversationId, results);
        }
        return results;
    }

    @Tool(description = "Read a paper selected from the latest academic-search results in this conversation. The index is one-based, for example 2 means the second listed paper. V1.3 supports full reading only for arXiv PDF results; if parsing fails, returns a retryable failure and abstract-level downgrade note.")
    public AcademicPaperReadingResultDto readAcademicPaperFromLastSearch(
            @ToolParam(description = "One-based paper number from the latest academic-search result list") Integer index) {
        if (readingService == null) {
            throw new IllegalStateException("academic paper reading service is unavailable");
        }
        if (conversationId == null || conversationId.isBlank()) {
            throw new IllegalStateException("当前会话未绑定，无法从最近一次论文搜索结果中选择。");
        }
        int selectedIndex = index == null ? 0 : index;
        return readingService.readFromLastSearch(conversationId, selectedIndex);
    }
}
```

- [ ] **Step 5: Modify `ChatService` Skills hook binding**

Change `createReactAgent`:

```java
SkillsAgentHook skillsHook = buildSkillsHook();
```

to:

```java
SkillsAgentHook skillsHook = buildSkillsHook(conversationId);
```

Add an overload near the existing `buildSkillsHook()`:

```java
SkillsAgentHook buildSkillsHook() {
    return buildSkillsHook(null);
}

SkillsAgentHook buildSkillsHook(String conversationId) {
    ClasspathSkillRegistry skillRegistry = ClasspathSkillRegistry.builder()
            .classpathPath(skillsClasspathPath)
            .basePath("skills")
            .autoLoad(true)
            .build();

    AcademicSearchTools scopedAcademicTools = conversationId == null || conversationId.isBlank()
            ? academicSearchTools
            : academicSearchTools.scopedToConversation(conversationId);
    ToolCallback[] academicToolCallbacks = MethodToolCallbackProvider.builder()
            .toolObjects(scopedAcademicTools)
            .build()
            .getToolCallbacks();

    Map<String, List<org.springframework.ai.tool.ToolCallback>> groupedTools = new LinkedHashMap<>();
    groupedTools.put("academic-search", Arrays.asList(academicToolCallbacks));

    return SkillsAgentHook.builder()
            .skillRegistry(skillRegistry)
            .autoReload(false)
            .groupedTools(groupedTools)
            .build();
}
```

Remove the old duplicate body from `buildSkillsHook()`.

- [ ] **Step 6: Run focused tests**

Run:

```powershell
mvn -Dtest=AcademicSearchToolsTest,ChatServiceTest test
```

Expected: both test classes pass.

- [ ] **Step 7: Commit**

```powershell
git add src/main/java/org/yun/agent/tool/AcademicSearchTools.java src/main/java/org/yun/service/ChatService.java src/test/java/org/yun/agent/tool/AcademicSearchToolsTest.java src/test/java/org/yun/service/ChatServiceTest.java
git commit -m "feat: bind academic reading tools to chat sessions"
```

## Task 5: Frontend Button API

**Files:**
- Create: `src/main/java/org/yun/dto/AcademicPaperReadingRequest.java`
- Create: `src/main/java/org/yun/controller/AcademicPaperReadingController.java`
- Test: `src/test/java/org/yun/controller/AcademicPaperReadingControllerTest.java`
- Modify: `src/main/resources/static/app.js`
- Modify: `src/main/resources/static/styles.css`

- [ ] **Step 1: Write controller test**

Create `src/test/java/org/yun/controller/AcademicPaperReadingControllerTest.java`:

```java
package org.yun.controller;

import org.junit.jupiter.api.Test;
import org.yun.dto.AcademicPaperReadingRequest;
import org.yun.dto.AcademicPaperReadingResultDto;
import org.yun.service.academic.AcademicPaperReadingService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AcademicPaperReadingControllerTest {

    @Test
    void readFromLastSearchDelegatesConversationAndIndex() {
        AcademicPaperReadingService service = mock(AcademicPaperReadingService.class);
        AcademicPaperReadingController controller = new AcademicPaperReadingController(service);
        AcademicPaperReadingResultDto result = new AcademicPaperReadingResultDto();
        result.setStatus("READY");
        when(service.readFromLastSearch("conversation-1", 2)).thenReturn(result);

        AcademicPaperReadingRequest request = new AcademicPaperReadingRequest();
        request.setConversationId("conversation-1");
        request.setIndex(2);

        var response = controller.readFromLastSearch(request);

        assertEquals(200, response.getBody().getCode());
        assertEquals("READY", response.getBody().getData().getStatus());
        verify(service).readFromLastSearch("conversation-1", 2);
    }
}
```

- [ ] **Step 2: Run controller test to verify it fails**

Run:

```powershell
mvn -Dtest=AcademicPaperReadingControllerTest test
```

Expected: compile failure because controller and request DTO do not exist.

- [ ] **Step 3: Create request DTO**

Create `src/main/java/org/yun/dto/AcademicPaperReadingRequest.java`:

```java
package org.yun.dto;

public class AcademicPaperReadingRequest {
    private String conversationId;
    private Integer index;

    public String getConversationId() { return conversationId; }
    public void setConversationId(String conversationId) { this.conversationId = conversationId; }
    public Integer getIndex() { return index; }
    public void setIndex(Integer index) { this.index = index; }
}
```

- [ ] **Step 4: Create controller**

Create `src/main/java/org/yun/controller/AcademicPaperReadingController.java`:

```java
package org.yun.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.yun.dto.AcademicPaperReadingRequest;
import org.yun.dto.AcademicPaperReadingResultDto;
import org.yun.service.academic.AcademicPaperReadingService;

@RestController
@RequestMapping("/api/academic/papers")
public class AcademicPaperReadingController {

    private final AcademicPaperReadingService readingService;

    public AcademicPaperReadingController(AcademicPaperReadingService readingService) {
        this.readingService = readingService;
    }

    @PostMapping("/read")
    public ResponseEntity<ApiResponse<AcademicPaperReadingResultDto>> readFromLastSearch(
            @RequestBody AcademicPaperReadingRequest request) {
        if (request == null || request.getConversationId() == null || request.getConversationId().isBlank()) {
            return ResponseEntity.ok(ApiResponse.error("conversationId 不能为空"));
        }
        if (request.getIndex() == null || request.getIndex() < 1) {
            return ResponseEntity.ok(ApiResponse.error("index 必须是从 1 开始的论文编号"));
        }
        return ResponseEntity.ok(ApiResponse.success(
                readingService.readFromLastSearch(request.getConversationId(), request.getIndex())));
    }

    public static class ApiResponse<T> {
        private int code;
        private String message;
        private T data;

        public static <T> ApiResponse<T> success(T data) {
            ApiResponse<T> response = new ApiResponse<>();
            response.setCode(200);
            response.setMessage("success");
            response.setData(data);
            return response;
        }

        public static <T> ApiResponse<T> error(String message) {
            ApiResponse<T> response = new ApiResponse<>();
            response.setCode(400);
            response.setMessage(message);
            return response;
        }

        public int getCode() { return code; }
        public void setCode(int code) { this.code = code; }
        public String getMessage() { return message; }
        public void setMessage(String message) { this.message = message; }
        public T getData() { return data; }
        public void setData(T data) { this.data = data; }
    }
}
```

- [ ] **Step 5: Run controller test**

Run:

```powershell
mvn -Dtest=AcademicPaperReadingControllerTest test
```

Expected: `Tests run: 1, Failures: 0, Errors: 0`.

- [ ] **Step 6: Add frontend behavior**

Modify `src/main/resources/static/app.js`:

Add this method inside the main app class:

```javascript
decorateAcademicSearchResults(container) {
    if (!container) return;
    const orderedItems = container.querySelectorAll('ol > li');
    orderedItems.forEach((item, index) => {
        if (item.querySelector('.academic-read-btn')) return;
        const button = document.createElement('button');
        button.className = 'academic-read-btn';
        button.type = 'button';
        button.textContent = '精读';
        button.title = `精读第 ${index + 1} 篇`;
        button.addEventListener('click', () => this.readAcademicPaper(index + 1));
        item.appendChild(button);
    });
}

async readAcademicPaper(index) {
    if (!this.sessionId) {
        this.showNotification('请先完成一次论文搜索，再选择精读。', 'error');
        return;
    }
    const loadingMessage = this.addLoadingMessage();
    try {
        const response = await fetch(`${this.apiBaseUrl}/academic/papers/read`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ conversationId: this.sessionId, index })
        });
        const payload = await response.json();
        if (payload.code !== 200) {
            throw new Error(payload.message || '精读失败');
        }
        const data = payload.data;
        const markdown = this.renderAcademicReadingResult(data);
        this.updateLoadingMessage(loadingMessage, markdown, []);
    } catch (error) {
        this.updateLoadingMessage(loadingMessage, '精读失败：' + error.message, []);
    }
}

renderAcademicReadingResult(result) {
    const stages = (result.stageMessages || []).map(stage => `- ${stage}`).join('\n');
    if (result.status === 'READY') {
        return `### 论文精读已完成\n\n${stages}\n\n#### 阅读卡片素材\n\n${result.evidenceMarkdown || ''}`;
    }
    if (result.status === 'ABSTRACT_ONLY') {
        return `### 暂不能全文精读\n\n${stages}\n\n${result.downgradeNote || ''}`;
    }
    return `### 精读失败，可重试\n\n${stages}\n\n${result.errorMessage || ''}\n\n${result.downgradeNote || ''}`;
}
```

After existing calls that set `messageContent.innerHTML = this.renderMarkdown(...)`, add:

```javascript
this.decorateAcademicSearchResults(messageContent);
```

Add it in both non-streaming and streaming assistant-render paths so loaded academic-search answers get buttons.

- [ ] **Step 7: Add button styles**

Modify `src/main/resources/static/styles.css`:

```css
.academic-read-btn {
    margin-left: 8px;
    padding: 3px 8px;
    border: 1px solid #b8d4ff;
    background: #e8f1ff;
    color: #174ea6;
    border-radius: 6px;
    font-size: 12px;
    line-height: 1.4;
    cursor: pointer;
}

.academic-read-btn:hover {
    background: #d7e8ff;
}
```

- [ ] **Step 8: Run compile check for frontend/backend integration**

Run:

```powershell
mvn -DskipTests test-compile
```

Expected: `BUILD SUCCESS`.

- [ ] **Step 9: Commit**

```powershell
git add src/main/java/org/yun/dto/AcademicPaperReadingRequest.java src/main/java/org/yun/controller/AcademicPaperReadingController.java src/test/java/org/yun/controller/AcademicPaperReadingControllerTest.java src/main/resources/static/app.js src/main/resources/static/styles.css
git commit -m "feat: add academic paper reading button API"
```

## Task 6: Skill Wording and Prompt Boundaries

**Files:**
- Modify: `src/main/resources/skills/academic-search/SKILL.md`
- Test: `src/test/java/org/yun/service/AcademicSearchSkillWiringTest.java`
- Test: `src/test/java/org/yun/service/ChatServiceTest.java`

- [ ] **Step 1: Update tests for v1.3 wording**

In `AcademicSearchSkillWiringTest`, assert the skill contains:

```java
assertTrue(text.contains("readAcademicPaperFromLastSearch"));
assertTrue(text.contains("latest academic-search results"));
assertTrue(text.contains("Do not claim full-text reading unless MinerU parsing succeeds"));
```

In `ChatServiceTest.academicSearchPromptMentionsSkillAndAbstractBoundary`, add:

```java
assertTrue(prompt.contains("精读第 N 篇") || prompt.contains("readAcademicPaperFromLastSearch"));
```

- [ ] **Step 2: Run focused tests to verify they fail**

Run:

```powershell
mvn -Dtest=AcademicSearchSkillWiringTest,ChatServiceTest test
```

Expected: skill wording assertion failure.

- [ ] **Step 3: Update `SKILL.md`**

Modify `src/main/resources/skills/academic-search/SKILL.md` so it includes these rules:

```markdown
## Full-reading v1.3

- Call `searchAcademicPapers` before answering paper-search questions.
- The search result list is numbered and saved as the latest academic-search results for the current conversation.
- If the user asks to read, deep-read, 精读, or analyze the Nth paper from the latest results, call `readAcademicPaperFromLastSearch`.
- `readAcademicPaperFromLastSearch` uses one-based numbering: 1 means the first paper shown to the user.
- V1.3 supports full reading only for arXiv PDF results.
- Do not claim full-text reading unless MinerU parsing succeeds and the tool result says `fullTextRead=true`.
- If the tool result says `ABSTRACT_ONLY` or `FAILED`, clearly say the answer is based only on metadata and abstracts, and mention retry when `retryable=true`.
```

Keep the existing multi-source search wording and the no-invented-papers boundary.

- [ ] **Step 4: Update ChatService academic prompt**

In `ChatService.appendIntentRoutingContext`, extend the academic-search branch with:

```java
systemPromptBuilder.append("如果用户在最近一次论文搜索后要求“精读第 N 篇”，应通过 academic-search skill 调用 readAcademicPaperFromLastSearch；只有工具返回 fullTextRead=true 时才可声称基于全文精读。\n");
```

- [ ] **Step 5: Run focused tests**

Run:

```powershell
mvn -Dtest=AcademicSearchSkillWiringTest,ChatServiceTest test
```

Expected: both classes pass.

- [ ] **Step 6: Commit**

```powershell
git add src/main/resources/skills/academic-search/SKILL.md src/test/java/org/yun/service/AcademicSearchSkillWiringTest.java src/test/java/org/yun/service/ChatServiceTest.java src/main/java/org/yun/service/ChatService.java
git commit -m "docs: update academic search skill for reading loop"
```

## Task 7: Compile, Secret Check, and Smoke Record

**Files:**
- Create: `docs/ai-artifacts/academic-search-v1.3-reading-loop-smoke-test.md`

- [ ] **Step 1: Run compile verification**

Run:

```powershell
mvn -DskipTests test-compile
```

Expected: `BUILD SUCCESS`.

- [ ] **Step 2: Run secret scan on staged and changed files**

Run:

```powershell
git diff --cached
rg -n "OPENALEX_API_KEY|DASHSCOPE_API_KEY|MINERU_TOKEN|api-key:|sk-|dashscope|openalex.*api-key|mineru.*token" src docs
```

Expected:

- no real OpenAlex, DashScope, MinerU, MinIO, or model keys in staged diffs
- example config matches contain only documented dummy values such as `${ENV_VAR:}` or `your-key`
- do not stage `src/main/resources/application.yml`
- do not stage `docs/ai-artifacts/OPTIMIZATION.md` until the historical key-fragment risk is cleaned separately

- [ ] **Step 3: Write smoke record**

Create `docs/ai-artifacts/academic-search-v1.3-reading-loop-smoke-test.md`:

```markdown
# Academic Search v1.3 Reading Loop Smoke Test

## Goal

Verify the user-selected arXiv full-paper reading loop:

```text
searchAcademicPapers -> latest result store -> readAcademicPaperFromLastSearch -> MinerU -> current conversation indexing
```

## Reference Repository Borrowing

- `Imbad0202/academic-research-skills`: trust boundary and no full-text claim before parsing.
- `ustc-ai4science/academic-search`: numbered post-search selection and layered source verification.
- `chtc66/academic-skills`: digest-style Chinese reading card and reading-priority guidance.

## Test Prompt

```text
帮我找最近 5 年关于智能养殖行为识别、动物行为识别、计算机视觉监测的论文，给出 5 篇并说明优先读哪几篇。
```

Then:

```text
精读第 1 篇
```

## Verification

- Compile: `mvn -DskipTests test-compile`
- Compile result: `BUILD SUCCESS`
- Full tests: not run because `AGENTS.md` says not to run `mvn test`.
- Latest search store: `saved`, with the observed conversation ID.
- Selection result: selected title and arXiv ID copied from the server log or response body.
- MinerU call: one of `called`, `failed`, or `skipped`, followed by the sanitized reason when not called successfully.
- Current conversation indexing: one of `reached`, `failed`, or `skipped`, followed by the document ID when reached.
- Final answer: one of `succeeded` or `blocked by model HTTPS bad_record_mac`.

## Acceptance Notes

- Full-text reading is claimed only if MinerU parsing succeeded.
- OpenAlex remains metadata-only.
- Failed MinerU parsing shows retry and abstract-level downgrade.
- Model HTTPS errors are recorded as model-channel blockers, not provider or MinerU failures.
```

If any value differs from the successful value shown above, replace that line with the exact observed value and the sanitized failure reason before committing.

- [ ] **Step 4: Commit smoke record after real verification**

```powershell
git add docs/ai-artifacts/academic-search-v1.3-reading-loop-smoke-test.md
git commit -m "docs: record academic reading loop smoke test"
```

## Task 8: Final Integration Check

**Files:**
- Review only; no file changes expected unless verification exposes a scoped defect.

- [ ] **Step 1: Confirm commit history**

Run:

```powershell
git log --oneline -8
```

Expected: includes the v1.3 feature commits and docs commits after `eb9d55d docs: design academic paper reading loop`.

- [ ] **Step 2: Confirm unrelated worktree changes remain unstaged**

Run:

```powershell
git status --short
```

Expected:

- v1.3 files are committed or intentionally staged
- unrelated README/static/research-feed/rerank changes remain separate unless explicitly part of the v1.3 work
- `src/main/resources/application.yml` is not staged

- [ ] **Step 3: Run final compile verification**

Run:

```powershell
mvn -DskipTests test-compile
```

Expected: `BUILD SUCCESS`.

- [ ] **Step 4: Final staged-diff secret check**

Run:

```powershell
git diff --cached
rg -n "OPENALEX_API_KEY|DASHSCOPE_API_KEY|MINERU_TOKEN|api-key:|sk-|dashscope|openalex.*api-key|mineru.*token" .
```

Expected:

- no staged secret values
- known historical matches are documented and not staged unless cleaned in this work

- [ ] **Step 5: Handoff summary**

Report:

```text
Implemented: latest-result store, reading service, chat tool, frontend button API, skill wording, smoke record.
Verified: mvn -DskipTests test-compile -> BUILD SUCCESS.
Not run: mvn test, per AGENTS.md.
Known blocker: model HTTPS bad_record_mac if still observed.
Remaining unrelated worktree changes: summarize from git status.
```

## Self-Review

- Spec coverage:
  - Dual entry points: Tasks 4 and 5.
  - Latest result store: Task 1.
  - arXiv PDF + MinerU: Tasks 2 and 3.
  - Current conversation indexing: Tasks 2 and 3.
  - Full-text claim boundary: Tasks 3 and 6.
  - Failure retry/downgrade: Task 3.
  - OpenAlex metadata-only boundary: Tasks 3 and 6.
  - Smoke and secret checks: Tasks 7 and 8.
- Placeholder scan:
  - The smoke-test template contains `record ...` instructions only inside a task step and explicitly says to replace them before commit.
  - No implementation task depends on unspecified behavior.
- Type consistency:
  - `AcademicPaperReadingResultDto` is used by service, tool, and controller.
  - `readFromLastSearch(String conversationId, int oneBasedIndex)` is the single backend selection path.
  - `AcademicSearchTools.scopedToConversation(String)` matches `ChatService.buildSkillsHook(String)`.
