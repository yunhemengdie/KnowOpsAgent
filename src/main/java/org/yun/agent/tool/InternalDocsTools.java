package org.yun.agent.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import org.yun.chat.entity.ChatMessage;
import org.yun.chat.service.ChatMessageService;
import org.yun.chat.service.ChatReferenceCollector;
import org.yun.service.RewriteContext;
import org.yun.service.VectorSearchService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内部文档查询工具
 * 使用 RAG (Retrieval-Augmented Generation) 从内部知识库检索相关文档
 */
@Component
public class InternalDocsTools {
    
    private static final Logger logger = LoggerFactory.getLogger(InternalDocsTools.class);
    private static final Object TOOL_CALL_LOG_LOCK = new Object();
    private static final Path TOOL_CALL_LOG_PATH = Path.of("logs", "internal-docs-tool.log");
    private static final DateTimeFormatter TOOL_CALL_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    
    /** 工具名常量，用于动态构建提示词 */
    public static final String TOOL_QUERY_INTERNAL_DOCS = "queryInternalDocs";
    
    private final VectorSearchService vectorSearchService;
    private final ChatReferenceCollector chatReferenceCollector;
    private final ChatMessageService chatMessageService;
    private final String assistantMessageId;
    private final RewriteContext rewriteContext;

    /**
     * 非 null 时：Milvus 检索固定使用该会话 ID 做隔离过滤（解决流式/ReactAgent 在异步线程执行工具时
     * 无法通过 ThreadLocal 拿到会话信息的问题）。
     */
    private final String boundConversationId;
    
    @Value("${rag.top-k:3}")
    private int topK = 3; // 默认值

    @Value("${rag.content-max-chars:800}")
    private int contentMaxChars = 800;

    @Value("${rag.min-rerank-score:0.5}")
    private double minRerankScore = 0.5;
    
    private final ObjectMapper objectMapper = new ObjectMapper();
    
    /**
     * 构造函数注入依赖
     * Spring 会自动注入 VectorSearchService
     */
    @Autowired
    public InternalDocsTools(VectorSearchService vectorSearchService,
                             ChatReferenceCollector chatReferenceCollector,
                             ChatMessageService chatMessageService) {
        this.vectorSearchService = vectorSearchService;
        this.chatReferenceCollector = chatReferenceCollector;
        this.chatMessageService = chatMessageService;
        this.assistantMessageId = null;
        this.rewriteContext = RewriteContext.empty();
        this.boundConversationId = null;
    }

    private InternalDocsTools(VectorSearchService vectorSearchService,
                              ChatReferenceCollector chatReferenceCollector,
                              ChatMessageService chatMessageService,
                              String assistantMessageId,
                              RewriteContext rewriteContext,
                              String boundConversationId) {
        this.vectorSearchService = vectorSearchService;
        this.chatReferenceCollector = chatReferenceCollector;
        this.chatMessageService = chatMessageService;
        this.assistantMessageId = assistantMessageId;
        this.rewriteContext = rewriteContext == null ? RewriteContext.empty() : rewriteContext;
        this.boundConversationId = boundConversationId;
    }

    public InternalDocsTools bindAssistantMessage(String assistantMessageId) {
        return bindContext(assistantMessageId, RewriteContext.empty());
    }

    public InternalDocsTools bindContext(String assistantMessageId, RewriteContext rewriteContext) {
        return new InternalDocsTools(vectorSearchService, chatReferenceCollector, chatMessageService,
                assistantMessageId, rewriteContext, this.boundConversationId);
    }

    /**
     * 绑定会话 ID 的副本，用于 Milvus 会话隔离过滤（焊死到工具对象，不依赖 ThreadLocal）。
     */
    public InternalDocsTools scopedToConversation(String conversationId) {
        logger.debug("InternalDocsTools 作用域绑定: boundConversationId={}, assistantMessageId={}",
                conversationId, this.assistantMessageId);
        return new InternalDocsTools(vectorSearchService, chatReferenceCollector, chatMessageService,
                this.assistantMessageId, this.rewriteContext, conversationId);
    }
    
    /**
     * 查询内部文档工具
     *
     * @param query 搜索查询，描述您要查找的信息
     * @return JSON 格式的搜索结果，包含精简后的相关文档内容
     */
    @Tool(description = "Use this tool to search internal documentation and knowledge base for relevant information. " +
            "It performs RAG (Retrieval-Augmented Generation) to find similar documents and extract processing steps. " +
            "This is useful when you need to understand internal procedures, best practices, or step-by-step guides " +
            "stored in the company's documentation. The application captures document references separately, so answer " +
            "only from the returned content and do not add citation numbers, inline citations, or a 来源 section. " +
            "For exact facts such as tool parameters, configuration values, contacts, thresholds, regions, log topics, " +
            "or query conditions, use only values explicitly present in the returned content; if a requested fact is " +
            "not present, say the internal documentation did not provide it. Do not add general best practices that " +
            "are not supported by the returned content. " +
            "If the tool returns status no_results or no_confident_results, say that no reliable internal documentation " +
            "evidence was found and do not invent internal procedures.")
    public String queryInternalDocs(
            @ToolParam(description = "Search query describing what information you are looking for") 
            String query) {
        

        try {
            // 使用向量搜索服务检索相关文档（传入 conversationId 实现会话隔离）
            VectorSearchService.SearchTrace searchTrace =
                    vectorSearchService.searchSimilarDocumentsWithTrace(query, topK, rewriteContext, boundConversationId);
            persistTransformContent(query, searchTrace);
            List<VectorSearchService.SearchResult> searchResults = searchTrace.getFinalResults();
            
            if (searchResults.isEmpty()) {
                appendToolCallLog(query, searchTrace, null);
                return buildStatusResponse("no_results", query,
                        "No relevant documents found in the knowledge base.");
            }

            List<VectorSearchService.SearchResult> confidentResults =
                    filterByRerankConfidence(searchTrace, searchResults);
            
            appendToolCallLog(query, searchTrace, null);

            if (confidentResults.isEmpty()) {
                return buildStatusResponse("no_confident_results", query,
                        "No retrieved documents met the minimum rerank confidence threshold.");
            }

            return buildOkResponse(query, confidentResults);
            
        } catch (Exception e) {
            appendToolCallLog(query, null, e);
            logger.error("[工具错误] queryInternalDocs 执行失败", e);
            return buildStatusResponse("error", query, "Failed to query internal docs: " + e.getMessage());
        }
    }

    private void persistTransformContent(String query, VectorSearchService.SearchTrace searchTrace) {
        if (assistantMessageId == null || assistantMessageId.isBlank() || chatMessageService == null) {
            return;
        }
        String transformContent = null;
        if (searchTrace != null) {
            transformContent = firstNonBlank(searchTrace.getRewrittenDenseQuery(), searchTrace.getRewrittenSparseQuery());
        }
        if (transformContent == null || transformContent.isBlank()) {
            transformContent = query;
        }
        try {
            chatMessageService.updateTransformContent(assistantMessageId, transformContent);
        } catch (Exception e) {
            logger.warn("写入改写查询失败: assistantMessageId={}, error={}", assistantMessageId, e.getMessage());
        }
    }

    private String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first;
        }
        if (second != null && !second.isBlank()) {
            return second;
        }
        return null;
    }

    private List<VectorSearchService.SearchResult> filterByRerankConfidence(
            VectorSearchService.SearchTrace searchTrace,
            List<VectorSearchService.SearchResult> searchResults) {

        if (searchTrace == null || !"success".equals(searchTrace.getRerankStatus())) {
            return searchResults;
        }

        boolean hasRerankScore = searchResults.stream().anyMatch(result -> result.getRerankScore() != null);
        if (!hasRerankScore) {
            searchTrace.setConfidenceFilteredResults(searchResults);
            searchTrace.setConfidenceDiscardedResults(List.of());
            return searchResults;
        }

        List<VectorSearchService.SearchResult> filtered = searchResults.stream()
                .filter(result -> result.isRescueCandidate()
                        || (result.getRerankScore() != null && result.getRerankScore() >= minRerankScore))
                .toList();
        List<VectorSearchService.SearchResult> discarded = searchResults.stream()
                .filter(result -> !result.isRescueCandidate()
                        && (result.getRerankScore() == null || result.getRerankScore() < minRerankScore))
                .toList();

        if (filtered.isEmpty()) {
            List<VectorSearchService.SearchResult> rescued = searchResults.stream()
                    .filter(VectorSearchService.SearchResult::isRescueCandidate)
                    .toList();
            if (!rescued.isEmpty()) {
                filtered = rescued;
            }
        }

        searchTrace.setConfidenceFilteredResults(filtered);
        searchTrace.setConfidenceDiscardedResults(discarded);
        return filtered;
    }

    private String buildOkResponse(String query, List<VectorSearchService.SearchResult> searchResults)
            throws IOException {

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("status", "ok");
        response.put("query", query);

        List<Map<String, Object>> results = new ArrayList<>();
        List<ChatMessage.RagReference> ragReferences = new ArrayList<>();
        for (VectorSearchService.SearchResult result : searchResults) {
            JsonNode metadata = parseMetadata(result.getMetadata());
            String source = extractSource(metadata, result);

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("source", source);
            item.put("chunkIndex", extractInt(metadata, "chunkIndex"));
            item.put("score", result.getScore());
            if (result.getRerankScore() != null) {
                item.put("rerankScore", result.getRerankScore());
            }
            item.put("signalCoverageScore", result.getSignalCoverageScore());
            item.put("matchedSignals", result.getMatchedSignals());
            item.put("sectionMatchScore", result.getSectionMatchScore());
            item.put("matchedSectionSignals", result.getMatchedSectionSignals());
            item.put("content", truncateContent(
                    result.getContent(),
                    result.getMatchedSignals(),
                    result.getMatchedSectionSignals()));
            results.add(item);
            ragReferences.add(buildRagReference(result, metadata, source));
        }

        if (assistantMessageId == null || assistantMessageId.isBlank()) {
            chatReferenceCollector.collect(ragReferences);
        } else {
            chatReferenceCollector.collect(assistantMessageId, ragReferences);
        }
        response.put("results", results);
        return objectMapper.writeValueAsString(response);
    }

    private ChatMessage.RagReference buildRagReference(VectorSearchService.SearchResult result,
                                                       JsonNode metadata,
                                                       String source) {
        String documentTitle = extractText(metadata, "_file_name");
        if (documentTitle.isBlank()) {
            documentTitle = source;
        }

        String chunkId = extractText(metadata, "chunkId");
        if (chunkId.isBlank()) {
            chunkId = result.getExpandedParentChunkId();
        }
        if (chunkId == null || chunkId.isBlank()) {
            chunkId = result.getId();
        }

        return ChatMessage.RagReference.builder()
                .documentId(extractText(metadata, "docId"))
                .documentTitle(documentTitle)
                .url(source)
                .source(source)
                .chunkId(chunkId)
                .chunkContent(truncateContent(
                        referenceContent(result),
                        result.getMatchedSignals(),
                        result.getMatchedSectionSignals()))
                .similarityScore((double) result.getScore())
                .rerankScore(result.getRerankScore())
                .retrievalSource(result.getRerankScore() == null ? "hybrid" : "rerank")
                .metadata(toMetadataMap(metadata))
                .build();
    }

    private Map<String, Object> toMetadataMap(JsonNode metadata) {
        if (metadata == null || metadata.isNull()) {
            return Map.of();
        }
        return objectMapper.convertValue(metadata, new com.fasterxml.jackson.core.type.TypeReference<>() {
        });
    }

    private String buildStatusResponse(String status, String query, String message) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("status", status);
        response.put("query", query);
        response.put("message", message);
        try {
            return objectMapper.writeValueAsString(response);
        } catch (IOException e) {
            logger.warn("构建 queryInternalDocs 状态响应失败: {}", e.getMessage(), e);
            return "{\"status\":\"error\",\"message\":\"Failed to build internal docs response.\"}";
        }
    }

    private JsonNode parseMetadata(String metadata) {
        if (metadata == null || metadata.isBlank()) {
            return null;
        }

        try {
            return objectMapper.readTree(metadata);
        } catch (IOException e) {
            logger.warn("解析搜索结果 metadata 失败: {}", e.getMessage());
            return null;
        }
    }

    private String extractSource(JsonNode metadata, VectorSearchService.SearchResult result) {
        String fileName = extractText(metadata, "_file_name");
        if (!fileName.isBlank()) {
            return fileName;
        }

        String source = extractText(metadata, "_source");
        if (!source.isBlank()) {
            return source;
        }

        return result.getId() == null ? "" : result.getId();
    }

    private String extractText(JsonNode metadata, String fieldName) {
        if (metadata == null || !metadata.has(fieldName) || metadata.get(fieldName).isNull()) {
            return "";
        }
        return metadata.get(fieldName).asText("");
    }

    private Integer extractInt(JsonNode metadata, String fieldName) {
        if (metadata == null || !metadata.has(fieldName) || metadata.get(fieldName).isNull()) {
            return null;
        }

        JsonNode value = metadata.get(fieldName);
        if (value.isInt() || value.isLong()) {
            return value.asInt();
        }

        String text = value.asText("");
        try {
            return text.isBlank() ? null : Integer.parseInt(text);
        } catch (NumberFormatException e) {
            logger.warn("解析 metadata.{} 为整数失败: {}", fieldName, text);
            return null;
        }
    }

    private String truncateContent(String content) {
        return truncateContent(content, List.of());
    }

    private String truncateContent(String content, List<String> matchedSignals) {
        return truncateContent(content, matchedSignals, List.of());
    }

    private String truncateContent(String content, List<String> matchedSignals, List<String> matchedSectionSignals) {
        if (content == null) {
            return "";
        }

        int maxChars = Math.max(contentMaxChars, 0);
        if (maxChars == 0 || content.length() <= maxChars) {
            return content;
        }

        String headingBlock = matchedHeadingBlock(content, matchedSignals, matchedSectionSignals, maxChars);
        if (headingBlock != null && !headingBlock.isBlank()) {
            return headingBlock;
        }

        int signalIndex = firstSignalIndex(content, matchedSignals);
        if (signalIndex < 0) {
            return content.substring(0, maxChars) + "...[truncated]";
        }

        int start = Math.max(0, signalIndex - maxChars / 3);
        int end = Math.min(content.length(), start + maxChars);
        if (end - start < maxChars) {
            start = Math.max(0, end - maxChars);
        }
        String prefix = start > 0 ? "...[truncated]\n" : "";
        String suffix = end < content.length() ? "\n...[truncated]" : "";
        return prefix + content.substring(start, end) + suffix;
    }

    private String matchedHeadingBlock(String content,
                                       List<String> matchedSignals,
                                       List<String> matchedSectionSignals,
                                       int maxChars) {
        List<String> needles = combinedNeedles(matchedSectionSignals, matchedSignals);
        if (needles.isEmpty()) {
            return null;
        }

        String[] lines = content.split("\\R", -1);
        int bestHeadingIndex = -1;
        int bestHeadingOffset = -1;
        int bestScore = 0;
        int charOffset = 0;
        for (int i = 0; i < lines.length; i++) {
            String trimmed = lines[i].trim();
            if (!trimmed.startsWith("#")) {
                charOffset += lines[i].length() + 1;
                continue;
            }
            String normalizedHeading = trimmed.toLowerCase(java.util.Locale.ROOT);
            int score = 0;
            for (String needle : needles) {
                if (normalizedHeading.contains(needle.toLowerCase(java.util.Locale.ROOT))) {
                    score += matchedSectionSignals != null && matchedSectionSignals.contains(needle) ? 3 : 1;
                }
            }
            if (score > bestScore) {
                bestScore = score;
                bestHeadingIndex = i;
                bestHeadingOffset = charOffset;
            }
            charOffset += lines[i].length() + 1;
        }

        if (bestHeadingIndex < 0) {
            return null;
        }

        int start = Math.max(0, bestHeadingOffset);
        int end = Math.min(content.length(), start + maxChars);
        String block = content.substring(start, end).strip();
        if (block.isBlank() || block.length() < Math.min(120, Math.max(maxChars / 3, 1))) {
            return null;
        }
        String prefix = bestHeadingIndex > 0 ? "...[truncated]\n" : "";
        String suffix = end < content.length() ? "\n...[truncated]" : "";
        String wrapped = prefix + block + suffix;
        if (wrapped.length() <= maxChars) {
            return wrapped;
        }
        String blockPrefix = bestHeadingIndex > 0 ? "...[truncated]\n" : "";
        int remaining = Math.max(maxChars - blockPrefix.length() - "\n...[truncated]".length(), 0);
        if (remaining <= 0) {
            return wrapped.substring(0, maxChars);
        }
        return blockPrefix + block.substring(0, Math.min(block.length(), remaining)) + "\n...[truncated]";
    }

    private List<String> combinedNeedles(List<String> matchedSectionSignals, List<String> matchedSignals) {
        List<String> needles = new ArrayList<>();
        if (matchedSectionSignals != null) {
            matchedSectionSignals.stream()
                    .filter(signal -> signal != null && !signal.isBlank())
                    .forEach(needles::add);
        }
        if (matchedSignals != null) {
            matchedSignals.stream()
                    .filter(signal -> signal != null && !signal.isBlank() && !needles.contains(signal))
                    .forEach(needles::add);
        }
        return needles;
    }

    private int firstSignalIndex(String content, List<String> matchedSignals) {
        if (content == null || matchedSignals == null || matchedSignals.isEmpty()) {
            return -1;
        }
        String lowerContent = content.toLowerCase(java.util.Locale.ROOT);
        int bestIndex = -1;
        for (String signal : matchedSignals) {
            if (signal == null || signal.isBlank()) {
                continue;
            }
            int index = lowerContent.indexOf(signal.toLowerCase(java.util.Locale.ROOT));
            if (index >= 0 && (bestIndex < 0 || index < bestIndex)) {
                bestIndex = index;
            }
        }
        return bestIndex;
    }

    private String referenceContent(VectorSearchService.SearchResult result) {
        if (result.getFocusedContent() != null && !result.getFocusedContent().isBlank()) {
            return result.getFocusedContent();
        }
        return result.getContent();
    }

    private void appendToolCallLog(String query, VectorSearchService.SearchTrace searchTrace, Exception error) {
        StringBuilder logBuilder = new StringBuilder();
        String status = searchTrace != null ? searchTrace.getRerankStatus() : "error";
        logBuilder.append(System.lineSeparator())
                .append("================================================================================")
                .append(System.lineSeparator())
                .append("InternalDocsTools.queryInternalDocs 调用")
                .append(System.lineSeparator())
                .append("时间: ").append(LocalDateTime.now().format(TOOL_CALL_TIME_FORMATTER))
                .append(System.lineSeparator())
                .append("状态: ").append(status)
                .append(System.lineSeparator())
                .append("candidateTopK: ").append(searchTrace != null ? searchTrace.getCandidateTopK() : "N/A")
                .append(System.lineSeparator())
                .append("finalTopK: ").append(searchTrace != null ? searchTrace.getFinalTopK() : topK)
                .append(System.lineSeparator())
                .append("rerankEnabled: ").append(searchTrace != null ? searchTrace.isRerankEnabled() : "N/A")
                .append(System.lineSeparator())
                .append("rerankModel: ").append(searchTrace != null ? searchTrace.getRerankModel() : "N/A")
                .append(System.lineSeparator())
                .append("hybridEnabled: ").append(searchTrace != null ? searchTrace.isHybridEnabled() : "N/A")
                .append(System.lineSeparator())
                .append("hybridRanker: ").append(searchTrace != null ? searchTrace.getHybridRanker() : "N/A")
                .append(System.lineSeparator())
                .append("query: ").append(query)
                .append(System.lineSeparator());

        if (searchTrace != null) {
            logBuilder.append("rewrittenDenseQuery: ").append(searchTrace.getRewrittenDenseQuery())
                    .append(System.lineSeparator())
                    .append("rewrittenSparseQuery: ").append(searchTrace.getRewrittenSparseQuery())
                    .append(System.lineSeparator())
                    .append("preferredSources: ").append(searchTrace.getPreferredSources())
                    .append(System.lineSeparator());
            if (searchTrace.getFallbackReason() != null) {
                logBuilder.append("fallbackReason: ").append(searchTrace.getFallbackReason())
                        .append(System.lineSeparator());
            }
            appendResultsSection(logBuilder, "BM25 候选结果", searchTrace.getBm25Candidates());
            appendResultsSection(logBuilder, "Milvus 候选结果", searchTrace.getVectorCandidates());
            appendResultsSection(logBuilder, "合并候选结果", searchTrace.getMergedCandidates());
            appendResultsSection(logBuilder, "意图救援结果", searchTrace.getRescueCandidates());
            appendResultsSection(logBuilder, "最终返回结果", searchTrace.getFinalResults());
            appendResultsSection(logBuilder, "阈值过滤后结果", searchTrace.getConfidenceFilteredResults());
            appendResultsSection(logBuilder, "阈值丢弃结果", searchTrace.getConfidenceDiscardedResults());
        } else {
            logBuilder.append("结果数量: N/A").append(System.lineSeparator());
        }

        Exception logException = error != null
                ? error
                : searchTrace != null ? searchTrace.getRerankException() : null;
        if (logException != null) {
            StringWriter stackTrace = new StringWriter();
            logException.printStackTrace(new PrintWriter(stackTrace));
            logBuilder.append(System.lineSeparator())
                    .append("错误: ").append(logException.getMessage())
                    .append(System.lineSeparator())
                    .append(stackTrace);
        }

        logBuilder.append("================================================================================")
                .append(System.lineSeparator());

        try {
            synchronized (TOOL_CALL_LOG_LOCK) {
                Files.createDirectories(TOOL_CALL_LOG_PATH.getParent());
                Files.writeString(TOOL_CALL_LOG_PATH, logBuilder.toString(), StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        } catch (IOException logError) {
            logger.warn("写入 queryInternalDocs 调用日志失败: {}", logError.getMessage(), logError);
        }
    }

    private void appendResultsSection(StringBuilder logBuilder, String title,
                                      List<VectorSearchService.SearchResult> results) {
        logBuilder.append(System.lineSeparator())
                .append("---- ").append(title).append("，数量: ")
                .append(results == null ? 0 : results.size())
                .append(" ----")
                .append(System.lineSeparator());

        if (results == null || results.isEmpty()) {
            return;
        }

        for (int i = 0; i < results.size(); i++) {
            VectorSearchService.SearchResult result = results.get(i);
            logBuilder.append(System.lineSeparator())
                    .append("---- ").append(title).append(" ").append(i + 1).append(" ----")
                    .append(System.lineSeparator())
                    .append("id: ").append(result.getId()).append(System.lineSeparator())
                    .append("score: ").append(result.getScore()).append(System.lineSeparator())
                    .append("rerankScore: ").append(result.getRerankScore()).append(System.lineSeparator())
                    .append("retrievalSources: ").append(result.getRetrievalSources()).append(System.lineSeparator())
                    .append("signalCoverageScore: ").append(result.getSignalCoverageScore()).append(System.lineSeparator())
                    .append("matchedSignals: ").append(result.getMatchedSignals()).append(System.lineSeparator())
                    .append("sectionMatchScore: ").append(result.getSectionMatchScore()).append(System.lineSeparator())
                    .append("matchedSectionSignals: ").append(result.getMatchedSectionSignals()).append(System.lineSeparator())
                    .append("preferredSourceMatched: ").append(result.isPreferredSourceMatched()).append(System.lineSeparator())
                    .append("rescueCandidate: ").append(result.isRescueCandidate()).append(System.lineSeparator())
                    .append("metadata: ").append(result.getMetadata()).append(System.lineSeparator())
                    .append("content:").append(System.lineSeparator())
                    .append(result.getContent()).append(System.lineSeparator());
        }
    }

}
