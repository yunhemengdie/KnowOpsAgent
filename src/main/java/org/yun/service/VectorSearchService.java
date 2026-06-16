package org.yun.service;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.common.IndexParam;
import io.milvus.v2.service.vector.request.AnnSearchReq;
import io.milvus.v2.service.vector.request.HybridSearchReq;
import io.milvus.v2.service.vector.request.SearchReq;
import io.milvus.v2.service.vector.request.data.EmbeddedText;
import io.milvus.v2.service.vector.request.data.FloatVec;
import io.milvus.v2.service.vector.request.ranker.RRFRanker;
import io.milvus.v2.service.vector.response.SearchResp;
import lombok.Getter;
import lombok.Setter;
import org.yun.constant.MetadataKeys;
import org.yun.constant.MilvusConstants;
import org.yun.document.service.KnowledgeSegmentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 向量搜索服务
 * 负责从 Milvus 中搜索相似向量
 */
@Service
public class VectorSearchService {

    private static final Logger logger = LoggerFactory.getLogger(VectorSearchService.class);
    private static final Gson GSON = new Gson();
    private static final String NULL_PARENT_TEXT = "";
    private static final Pattern TECH_SIGNAL_PATTERN = Pattern.compile("[A-Za-z0-9_./:@-]{3,}");
    private static final Pattern CJK_SIGNAL_PATTERN = Pattern.compile("[\\p{IsHan}]{2,12}");
    private static final Set<String> GENERIC_SIGNALS = Set.of(
            "怎么", "如何", "处理", "排查", "步骤", "方案", "问题", "告警", "系统", "应用", "服务",
            "原因", "措施", "短期", "长期", "紧急", "配置", "查询", "文档", "内部", "工具",
            "query_logs", "querylogs", "日志主题", "查询参数", "时间范围", "ap-shanghai"
    );
    private static final Map<String, List<String>> SECTION_SIGNAL_GROUPS = Map.of(
            "contact", List.of("联系方式", "联系人", "联系", "团队", "邮箱", "电话", "email", "ops-team", "dev-team"),
            "trigger", List.of("触发", "触发条件", "阈值", "trigger", "condition", "threshold", "持续", "超过"),
            "immediate", List.of("立即", "紧急", "立即操作", "紧急处理", "immediate", "actions", "5分钟", "5 分钟"),
            "tool_params", List.of("工具", "参数", "日志主题", "地域", "查询条件", "查询参数", "query_logs", "querylogs", "logtopic"),
            "config", List.of("配置", "logrotate", "日志轮转", "jvm", "缓存", "lru", "redis", "ttl", "xmx", "xms", "gc")
    );

    @Autowired
    private MilvusClientV2 milvusClient;

    @Autowired
    private VectorEmbeddingService embeddingService;

    @Autowired
    private DashScopeRerankService rerankService;

    @Autowired
    private RagQueryRewriteService queryRewriteService;

    @Autowired
    private KnowledgeSegmentService knowledgeSegmentService;

    @Value("${rag.candidate-top-k:10}")
    private int candidateTopK;

    @Value("${rag.hybrid.enabled:true}")
    private boolean hybridEnabled;

    @Value("${rag.hybrid.dense-top-k:10}")
    private int denseTopK;

    @Value("${rag.hybrid.sparse-top-k:10}")
    private int sparseTopK;

    @Value("${rag.hybrid.rank-strategy:rrf}")
    private String hybridRankStrategy;

    @Value("${rag.session-scoped-search:true}")
    private boolean sessionScopedSearch;

    /**
     * 搜索相似文档
     *
     * @param query 查询文本
     * @param topK 返回最相似的K个结果
     * @return 搜索结果列表
     */
    public List<SearchResult> searchSimilarDocuments(String query, int topK) {
        return searchSimilarDocumentsWithTrace(query, topK).getFinalResults();
    }

    /**
     * 搜索相似文档并返回检索链路详情。
     */
    public SearchTrace searchSimilarDocumentsWithTrace(String query, int topK) {
        return searchSimilarDocumentsWithTrace(query, topK, RewriteContext.empty());
    }

    /**
     * 搜索相似文档并返回检索链路详情（无会话隔离）。
     */
    public SearchTrace searchSimilarDocumentsWithTrace(String query, int topK, RewriteContext rewriteContext) {
        return searchSimilarDocumentsWithTrace(query, topK, rewriteContext, null);
    }

    /**
     * 搜索相似文档并返回检索链路详情（支持会话隔离过滤）。
     * @param conversationId 当前会话 ID；非空时仅检索 global + 该会话的文档
     */
    public SearchTrace searchSimilarDocumentsWithTrace(String query, int topK,
                                                       RewriteContext rewriteContext,
                                                       String conversationId) {
        String filterExpr = buildSessionVisibilityFilter(conversationId);
        try {
            int finalTopK = Math.max(topK, 0);
            if (finalTopK == 0) {
                SearchTrace trace = new SearchTrace(query, 0, 0, rerankService.isEnabled(), rerankService.getModel());
                trace.setRerankStatus("no_results");
                return trace;
            }

            int effectiveCandidateTopK = rerankService.isEnabled()
                    ? Math.max(candidateTopK, finalTopK)
                    : finalTopK;

            RagQueryRewriteService.RewrittenQuery rewrittenQuery = queryRewriteService.rewrite(query, rewriteContext);

            logger.info("开始搜索相似文档, 查询: {}, denseQuery: {}, sparseQuery: {}, hybridEnabled: {}, candidateTopK: {}, finalTopK: {}, rerankEnabled: {}, rerankModel: {}, sessionFilter: {}",
                    query, rewrittenQuery.getDenseQuery(), rewrittenQuery.getSparseQuery(), hybridEnabled,
                    effectiveCandidateTopK, finalTopK, rerankService.isEnabled(), rerankService.getModel(),
                    filterExpr != null ? filterExpr : "none");

            // 1. 将查询文本向量化
            List<Float> queryVector = embeddingService.generateQueryVector(rewrittenQuery.getDenseQuery());
            logger.debug("查询向量生成成功, 维度: {}", queryVector.size());

            // 2. 执行 Milvus 检索：hybrid 开启时走 dense + BM25 sparse，否则降级为纯 dense。
            List<SearchResult> bm25Candidates = hybridEnabled
                    ? bm25SearchForTrace(rewrittenQuery.getSparseQuery(), effectiveCandidateTopK, filterExpr)
                    : List.of();
            List<SearchResult> vectorCandidates = hybridEnabled
                    ? hybridSearch(queryVector, rewrittenQuery, effectiveCandidateTopK, filterExpr)
                    : denseSearch(queryVector, effectiveCandidateTopK, filterExpr);
            List<String> querySignals = querySignals(query, rewrittenQuery);
            List<String> sectionSignals = querySectionSignals(query, rewrittenQuery);
            applySignalCoverage(bm25Candidates, querySignals);
            applySignalCoverage(vectorCandidates, querySignals);
            applySectionMatch(bm25Candidates, sectionSignals);
            applySectionMatch(vectorCandidates, sectionSignals);
            List<SearchResult> rescueCandidates = selectSignalRescueCandidates(
                    rewrittenQuery, mergeForSignalRescue(bm25Candidates, vectorCandidates), querySignals);
            List<SearchResult> candidates = prepareCandidates(vectorCandidates, bm25Candidates, rescueCandidates,
                    rewrittenQuery, effectiveCandidateTopK);

            SearchTrace trace = new SearchTrace(query, effectiveCandidateTopK, finalTopK,
                    rerankService.isEnabled(), rerankService.getModel());
            trace.setRewrittenDenseQuery(rewrittenQuery.getDenseQuery());
            trace.setRewrittenSparseQuery(rewrittenQuery.getSparseQuery());
            trace.setQuerySignals(querySignals);
            trace.setSectionSignals(sectionSignals);
            trace.setPreferredSources(rewrittenQuery.getPreferredSources());
            trace.setHybridEnabled(hybridEnabled);
            trace.setHybridRanker(hybridEnabled ? hybridRankStrategy : "disabled");
            trace.setBm25Candidates(bm25Candidates);
            trace.setVectorCandidates(vectorCandidates);
            trace.setMergedCandidates(candidates);
            trace.setRescueCandidates(rescueCandidates);

            if (candidates.isEmpty()) {
                trace.setRerankStatus("no_results");
                trace.setFinalResults(List.of());
                logger.info("搜索完成, 未找到候选文档");
                return trace;
            }

            String rerankQuery = buildRerankQuery(rewrittenQuery);
            List<SearchResult> finalResults = expandParentChunks(
                    rankFinalResults(
                            ensureRescueCoverage(
                            applyRerankOrFallback(rerankQuery, candidates, finalTopK, trace),
                            rescueCandidates,
                            finalTopK
                            ),
                            finalTopK
                    )
            );
            trace.setFinalResults(finalResults);

            logger.info("搜索完成, candidateCount={}, finalCount={}, rerankStatus={}",
                    candidates.size(), finalResults.size(), trace.getRerankStatus());
            return trace;

        } catch (Exception e) {
            logger.error("搜索相似文档失败", e);
            throw new RuntimeException("搜索失败: " + e.getMessage(), e);
        }
    }

    private List<SearchResult> bm25SearchForTrace(String sparseQuery, int effectiveCandidateTopK, String filterExpr) {
        try {
            var reqBuilder = SearchReq.builder()
                    .collectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                    .annsField(MilvusConstants.SPARSE_VECTOR_FIELD)
                    .data(List.of(new EmbeddedText(sparseQuery)))
                    .metricType(IndexParam.MetricType.BM25)
                    .topK(Math.max(sparseTopK, effectiveCandidateTopK))
                    .outputFields(List.of(MilvusConstants.CONTENT_FIELD, MilvusConstants.METADATA_FIELD));
            if (filterExpr != null) {
                reqBuilder.filter(filterExpr);
            }
            SearchResp response = milvusClient.search(reqBuilder.build());

            return parseSearchResults(response, "bm25");
        } catch (Exception e) {
            logger.warn("BM25 候选日志检索失败，不影响 hybrid 主检索: {}", e.getMessage(), e);
            return List.of();
        }
    }

    private List<SearchResult> hybridSearch(List<Float> queryVector,
                                            RagQueryRewriteService.RewrittenQuery rewrittenQuery,
                                            int effectiveCandidateTopK,
                                            String filterExpr) {
        var denseBuilder = AnnSearchReq.builder()
                .vectorFieldName(MilvusConstants.DENSE_VECTOR_FIELD)
                .vectors(List.of(new FloatVec(queryVector)))
                .metricType(IndexParam.MetricType.L2)
                .topK(Math.max(denseTopK, effectiveCandidateTopK))
                .params("{\"nprobe\":10}");
        if (filterExpr != null) {
            denseBuilder.filter(filterExpr);
        }

        var sparseBuilder = AnnSearchReq.builder()
                .vectorFieldName(MilvusConstants.SPARSE_VECTOR_FIELD)
                .vectors(List.of(new EmbeddedText(rewrittenQuery.getSparseQuery())))
                .metricType(IndexParam.MetricType.BM25)
                .topK(Math.max(sparseTopK, effectiveCandidateTopK));
        if (filterExpr != null) {
            sparseBuilder.filter(filterExpr);
        }

        SearchResp response = milvusClient.hybridSearch(HybridSearchReq.builder()
                .collectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                .searchRequests(List.of(denseBuilder.build(), sparseBuilder.build()))
                .ranker(RRFRanker.builder().k(60).build())
                .topK(effectiveCandidateTopK)
                .outFields(List.of(MilvusConstants.CONTENT_FIELD, MilvusConstants.METADATA_FIELD))
                .build());

        return parseSearchResults(response, "hybrid");
    }

    private List<SearchResult> denseSearch(List<Float> queryVector, int effectiveCandidateTopK, String filterExpr) {
        var reqBuilder = SearchReq.builder()
                .collectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                .annsField(MilvusConstants.DENSE_VECTOR_FIELD)
                .data(List.of(new FloatVec(queryVector)))
                .metricType(IndexParam.MetricType.L2)
                .topK(effectiveCandidateTopK)
                .searchParams(Collections.singletonMap("nprobe", 10))
                .outputFields(List.of(MilvusConstants.CONTENT_FIELD, MilvusConstants.METADATA_FIELD));
        if (filterExpr != null) {
            reqBuilder.filter(filterExpr);
        }
        SearchResp response = milvusClient.search(reqBuilder.build());

        return parseSearchResults(response, "dense");
    }

    /**
     * 构建会话隔离 Milvus filter 表达式。
     * 仅当 session-scoped-search 开启且 conversationId 非空时返回过滤表达式，否则返回 null（不加过滤）。
     */
    private String buildSessionVisibilityFilter(String conversationId) {
        if (!sessionScopedSearch) {
            return null;
        }
        if (conversationId == null || conversationId.isBlank()) {
            return null;
        }
        // 转义单双引号防止注入
        String escaped = conversationId.replace("\\", "\\\\").replace("\"", "\\\"");
        String expr = "(metadata[\"_kb_scope\"] == \"global\") "
                + "or (metadata[\"_kb_scope\"] == \"session\" and metadata[\"_session_id\"] == \"" + escaped + "\")";
        logger.debug("构建会话隔离过滤: conversationId={}, filterExpr={}", conversationId, expr);
        return expr;
    }

    private List<SearchResult> parseSearchResults(SearchResp response, String source) {
        List<SearchResult> results = new ArrayList<>();
        if (response == null || response.getSearchResults() == null || response.getSearchResults().isEmpty()) {
            return results;
        }

        List<SearchResp.SearchResult> rows = response.getSearchResults().get(0);
        for (int i = 0; i < rows.size(); i++) {
            SearchResp.SearchResult row = rows.get(i);
            SearchResult result = new SearchResult();
            Object id = row.getId() != null ? row.getId() : row.getPrimaryKey();
            result.setId(id == null ? "" : id.toString());
            result.setScore(row.getScore() == null ? 0.0f : row.getScore());
            result.addRetrievalSource(source);

            Map<String, Object> entity = row.getEntity();
            if (entity != null) {
                Object content = entity.get(MilvusConstants.CONTENT_FIELD);
                if (content != null) {
                    result.setContent(content.toString());
                }

                Object metadata = entity.get(MilvusConstants.METADATA_FIELD);
                if (metadata instanceof JsonObject jsonObject) {
                    result.setMetadata(GSON.toJson(jsonObject));
                } else if (metadata != null) {
                    result.setMetadata(metadata.toString());
                }
            }

            results.add(result);
            logger.info("{} 候选结果 {}/{}: id={}, score={}, metadata={}",
                    source, i + 1, rows.size(), result.getId(), result.getScore(), result.getMetadata());
        }

        return results;
    }

    private List<SearchResult> prepareCandidates(List<SearchResult> vectorCandidates,
                                                 List<SearchResult> bm25Candidates,
                                                 List<SearchResult> rescueCandidates,
                                                 RagQueryRewriteService.RewrittenQuery rewrittenQuery,
                                                 int effectiveCandidateTopK) {
        Map<String, SearchResult> merged = new LinkedHashMap<>();
        mergeCandidates(merged, rescueCandidates);
        mergeCandidates(merged, bm25Candidates);
        mergeCandidates(merged, vectorCandidates);

        List<String> preferredSources = rewrittenQuery.getPreferredSources();
        merged.values().forEach(candidate ->
                candidate.setPreferredSourceMatched(matchesPreferredSource(candidate, preferredSources)));

        int limit = Math.max(effectiveCandidateTopK, 1);
        return merged.values().stream()
                .sorted(Comparator
                        .comparing(SearchResult::isRescueCandidate, Comparator.reverseOrder())
                        .thenComparing(SearchResult::isPreferredSourceMatched, Comparator.reverseOrder())
                        .thenComparing(Comparator.comparingInt(SearchResult::getSectionMatchScore).reversed())
                        .thenComparing(Comparator.comparingInt(SearchResult::getSignalCoverageScore).reversed())
                        .thenComparing(SearchResult::bestScore, Comparator.reverseOrder()))
                .limit(limit)
                .toList();
    }

    private void mergeCandidates(Map<String, SearchResult> merged, List<SearchResult> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return;
        }
        for (SearchResult candidate : candidates) {
            if (candidate == null) {
                continue;
            }
            String key = dedupKey(candidate);
            if (key.isBlank()) {
                continue;
            }
            SearchResult existing = merged.get(key);
            if (existing == null) {
                merged.put(key, candidate);
                continue;
            }
            existing.setScore(Math.max(existing.getScore(), candidate.getScore()));
            existing.setRescueCandidate(existing.isRescueCandidate() || candidate.isRescueCandidate());
            existing.setPreferredSourceMatched(existing.isPreferredSourceMatched() || candidate.isPreferredSourceMatched());
            if (candidate.getSignalCoverageScore() > existing.getSignalCoverageScore()) {
                existing.setSignalCoverageScore(candidate.getSignalCoverageScore());
                existing.setMatchedSignals(candidate.getMatchedSignals());
            }
            if (candidate.getSectionMatchScore() > existing.getSectionMatchScore()) {
                existing.setSectionMatchScore(candidate.getSectionMatchScore());
                existing.setMatchedSectionSignals(candidate.getMatchedSectionSignals());
            }
            candidate.getRetrievalSources().forEach(existing::addRetrievalSource);
        }
    }

    private String dedupKey(SearchResult result) {
        String chunkId = extractMetadataText(result.getMetadata(), MetadataKeys.CHUNK_ID);
        if (chunkId != null && !chunkId.isBlank()) {
            return chunkId;
        }
        return result.getId() == null ? "" : result.getId();
    }

    private boolean matchesPreferredSource(SearchResult result, List<String> preferredSources) {
        if (preferredSources == null || preferredSources.isEmpty()) {
            return false;
        }
        String fileName = extractMetadataText(result.getMetadata(), MetadataKeys.FILE_NAME);
        String source = extractMetadataText(result.getMetadata(), MetadataKeys.SOURCE);
        for (String preferredSource : preferredSources) {
            if (preferredSource == null || preferredSource.isBlank()) {
                continue;
            }
            if (preferredSource.equalsIgnoreCase(fileName) || source.toLowerCase(Locale.ROOT)
                    .endsWith(preferredSource.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private List<SearchResult> mergeForSignalRescue(List<SearchResult> first, List<SearchResult> second) {
        Map<String, SearchResult> merged = new LinkedHashMap<>();
        mergeCandidates(merged, first);
        mergeCandidates(merged, second);
        return new ArrayList<>(merged.values());
    }

    private List<SearchResult> selectSignalRescueCandidates(RagQueryRewriteService.RewrittenQuery rewrittenQuery,
                                                            List<SearchResult> candidates,
                                                            List<String> querySignals) {
        if (candidates == null || candidates.isEmpty() || querySignals == null || querySignals.isEmpty()) {
            return List.of();
        }
        List<String> preferredSources = rewrittenQuery.getPreferredSources();
        List<SearchResult> rescued = new ArrayList<>();
        for (SearchResult candidate : candidates) {
            if (candidate == null) {
                continue;
            }
            boolean preferredMatched = matchesPreferredSource(candidate, preferredSources);
            boolean hasPreferredSources = preferredSources != null && !preferredSources.isEmpty();
            boolean hasSpecificCoverage = candidate.getSignalCoverageScore() > 0 || candidate.getSectionMatchScore() > 0;
            if ((hasPreferredSources && preferredMatched && hasSpecificCoverage)
                    || (!hasPreferredSources && isStrongSignalCovered(candidate))) {
                candidate.setRescueCandidate(true);
                candidate.setPreferredSourceMatched(preferredMatched);
                rescued.add(candidate);
            }
        }
        return rescued.stream()
                .sorted(Comparator
                        .comparingInt(SearchResult::getSectionMatchScore).reversed()
                        .thenComparing(Comparator.comparingInt(SearchResult::getSignalCoverageScore).reversed())
                        .thenComparing(SearchResult::bestScore, Comparator.reverseOrder()))
                .limit(3)
                .toList();
    }

    private boolean isStrongSignalCovered(SearchResult candidate) {
        if (candidate.getSignalCoverageScore() >= 2) {
            return true;
        }
        if (candidate.getSectionMatchScore() > 0 && candidate.getSignalCoverageScore() > 0) {
            return true;
        }
        return candidate.getMatchedSignals().stream().anyMatch(this::isStrongSignal);
    }

    private List<String> querySignals(String query, RagQueryRewriteService.RewrittenQuery rewrittenQuery) {
        LinkedHashSet<String> signals = new LinkedHashSet<>();
        addSignals(signals, query);
        if (rewrittenQuery != null) {
            addSignals(signals, rewrittenQuery.getOriginalQuery());
            addSignals(signals, rewrittenQuery.getDenseQuery());
            addSignals(signals, rewrittenQuery.getSparseQuery());
            if (rewrittenQuery.getKeywordTerms() != null) {
                rewrittenQuery.getKeywordTerms().forEach(term -> addSignal(signals, term));
            }
        }
        return new ArrayList<>(signals);
    }

    private void addSignals(Set<String> signals, String text) {
        if (text == null || text.isBlank()) {
            return;
        }

        Matcher techMatcher = TECH_SIGNAL_PATTERN.matcher(text);
        while (techMatcher.find()) {
            addSignal(signals, techMatcher.group());
        }

        Matcher cjkMatcher = CJK_SIGNAL_PATTERN.matcher(text);
        while (cjkMatcher.find()) {
            addSignal(signals, cjkMatcher.group());
        }
    }

    private void addSignal(Set<String> signals, String rawSignal) {
        String signal = normalizeSignal(rawSignal);
        if (signal.isBlank() || GENERIC_SIGNALS.contains(signal)) {
            return;
        }
        if (signal.length() < 2) {
            return;
        }
        signals.add(signal);
    }

    private String normalizeSignal(String rawSignal) {
        if (rawSignal == null) {
            return "";
        }
        String signal = rawSignal.trim()
                .replaceAll("^[`\"'“”‘’\\[\\]{}()（）<>《》,，。.:：;；!?！？]+", "")
                .replaceAll("[`\"'“”‘’\\[\\]{}()（）<>《》,，。.:：;；!?！？]+$", "");
        if (signal.chars().anyMatch(ch -> ch < 128)) {
            signal = signal.toLowerCase(Locale.ROOT);
        }
        return signal.trim();
    }

    private void applySignalCoverage(List<SearchResult> candidates, List<String> querySignals) {
        if (candidates == null || candidates.isEmpty() || querySignals == null || querySignals.isEmpty()) {
            return;
        }
        for (SearchResult candidate : candidates) {
            if (candidate == null) {
                continue;
            }
            String haystack = candidateTextForIntent(candidate);
            List<String> matchedSignals = new ArrayList<>();
            int coverageScore = 0;
            for (String signal : querySignals) {
                String normalized = normalizeSignal(signal);
                if (normalized.isBlank() || !matchesSignal(haystack, normalized)) {
                    continue;
                }
                matchedSignals.add(normalized);
                coverageScore += isStrongSignal(normalized) ? 2 : 1;
            }
            candidate.setMatchedSignals(matchedSignals);
            candidate.setSignalCoverageScore(coverageScore);
        }
    }

    private boolean matchesSignal(String haystack, String normalizedSignal) {
        if (haystack.contains(normalizedSignal)) {
            return true;
        }
        if (!shouldTryCompactAsciiMatch(normalizedSignal)) {
            return false;
        }
        String compactSignal = compactAsciiAlnum(normalizedSignal);
        if (compactSignal.length() < 4) {
            return false;
        }
        return compactAsciiAlnum(haystack).contains(compactSignal);
    }

    private boolean shouldTryCompactAsciiMatch(String signal) {
        boolean hasAscii = signal.chars().anyMatch(ch -> ch < 128);
        boolean hasDigit = signal.chars().anyMatch(Character::isDigit);
        boolean hasTechnicalSeparator = signal.contains("_") || signal.contains("-") || signal.contains("/")
                || signal.contains(".") || signal.contains("@") || signal.contains(":");
        return hasAscii && (hasDigit || hasTechnicalSeparator);
    }

    private String compactAsciiAlnum(String text) {
        StringBuilder builder = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch < 128 && Character.isLetterOrDigit(ch)) {
                builder.append(Character.toLowerCase(ch));
            }
        }
        return builder.toString();
    }

    private List<String> querySectionSignals(String query, RagQueryRewriteService.RewrittenQuery rewrittenQuery) {
        StringBuilder builder = new StringBuilder();
        builder.append(nullToBlank(query)).append(' ');
        if (rewrittenQuery != null) {
            builder.append(nullToBlank(rewrittenQuery.getOriginalQuery())).append(' ');
            builder.append(nullToBlank(rewrittenQuery.getDenseQuery())).append(' ');
            builder.append(nullToBlank(rewrittenQuery.getSparseQuery())).append(' ');
            if (rewrittenQuery.getKeywordTerms() != null) {
                rewrittenQuery.getKeywordTerms().forEach(term -> builder.append(nullToBlank(term)).append(' '));
            }
        }
        String queryText = builder.toString().toLowerCase(Locale.ROOT);
        LinkedHashSet<String> sectionSignals = new LinkedHashSet<>();
        for (List<String> groupSignals : SECTION_SIGNAL_GROUPS.values()) {
            List<String> matchedInQuery = groupSignals.stream()
                    .map(signal -> signal.toLowerCase(Locale.ROOT))
                    .filter(queryText::contains)
                    .toList();
            if (matchedInQuery.isEmpty()) {
                continue;
            }
            boolean configGroup = groupSignals.contains("logrotate");
            if (configGroup) {
                matchedInQuery.stream()
                        .filter(signal -> !"配置".equals(signal))
                        .forEach(sectionSignals::add);
            } else {
                groupSignals.forEach(signal -> sectionSignals.add(signal.toLowerCase(Locale.ROOT)));
            }
        }
        return new ArrayList<>(sectionSignals);
    }

    private void applySectionMatch(List<SearchResult> candidates, List<String> sectionSignals) {
        if (candidates == null || candidates.isEmpty() || sectionSignals == null || sectionSignals.isEmpty()) {
            return;
        }
        for (SearchResult candidate : candidates) {
            if (candidate == null) {
                continue;
            }
            String headingHaystack = candidateHeadingText(candidate);
            String fullHaystack = candidateTextForIntent(candidate);
            List<String> matched = new ArrayList<>();
            int score = 0;
            for (String sectionSignal : sectionSignals) {
                String normalized = normalizeSignal(sectionSignal);
                if (normalized.isBlank()) {
                    continue;
                }
                if (headingHaystack.contains(normalized)) {
                    matched.add(normalized);
                    score += 3;
                } else if (fullHaystack.contains(normalized)) {
                    matched.add(normalized);
                    score += 1;
                }
            }
            candidate.setMatchedSectionSignals(matched);
            candidate.setSectionMatchScore(score);
        }
    }

    private String candidateHeadingText(SearchResult candidate) {
        StringBuilder builder = new StringBuilder();
        builder.append(nullToBlank(extractMetadataText(candidate.getMetadata(), MetadataKeys.TITLE))).append(' ');
        builder.append(nullToBlank(extractMetadataText(candidate.getMetadata(), MetadataKeys.SUBTITLE))).append(' ');
        builder.append(nullToBlank(extractMetadataText(candidate.getMetadata(), MetadataKeys.SUBSUBTITLE))).append(' ');
        String content = candidate.getContent();
        if (content != null && !content.isBlank()) {
            for (String line : content.split("\\R")) {
                String trimmed = line.trim();
                if (trimmed.startsWith("#")) {
                    builder.append(trimmed).append(' ');
                }
            }
        }
        return builder.toString().toLowerCase(Locale.ROOT);
    }

    private boolean isStrongSignal(String signal) {
        if (signal == null || signal.isBlank() || GENERIC_SIGNALS.contains(signal)) {
            return false;
        }
        boolean hasAscii = signal.chars().anyMatch(ch -> ch < 128);
        boolean hasDigit = signal.chars().anyMatch(Character::isDigit);
        boolean hasTechnicalSeparator = signal.contains("_") || signal.contains("-") || signal.contains("/")
                || signal.contains(".") || signal.contains("@") || signal.contains(":");
        return hasTechnicalSeparator || hasDigit || (hasAscii && signal.length() >= 4);
    }

    private String candidateTextForIntent(SearchResult candidate) {
        StringBuilder builder = new StringBuilder();
        builder.append(nullToBlank(candidate.getContent())).append(' ');
        builder.append(nullToBlank(extractMetadataText(candidate.getMetadata(), MetadataKeys.TITLE))).append(' ');
        builder.append(nullToBlank(extractMetadataText(candidate.getMetadata(), MetadataKeys.SUBTITLE))).append(' ');
        builder.append(nullToBlank(extractMetadataText(candidate.getMetadata(), MetadataKeys.SUBSUBTITLE)));
        return builder.toString().toLowerCase(Locale.ROOT);
    }

    private List<SearchResult> ensureRescueCoverage(List<SearchResult> rankedResults,
                                                    List<SearchResult> rescueCandidates,
                                                    int finalTopK) {
        if (rescueCandidates == null || rescueCandidates.isEmpty() || finalTopK <= 0) {
            return rankedResults;
        }
        Map<String, SearchResult> merged = new LinkedHashMap<>();
        mergeCandidates(merged, rescueCandidates);
        mergeCandidates(merged, rankedResults);
        return firstN(new ArrayList<>(merged.values()), finalTopK);
    }

    private List<SearchResult> rankFinalResults(List<SearchResult> results, int finalTopK) {
        if (results == null || results.isEmpty()) {
            return List.of();
        }
        return results.stream()
                .sorted(Comparator
                        .comparing(SearchResult::isRescueCandidate, Comparator.reverseOrder())
                        .thenComparing(SearchResult::isPreferredSourceMatched, Comparator.reverseOrder())
                        .thenComparing(Comparator.comparingInt(SearchResult::getSectionMatchScore).reversed())
                        .thenComparing(Comparator.comparingInt(SearchResult::getSignalCoverageScore).reversed())
                        .thenComparing(SearchResult::rerankScoreOrZero, Comparator.reverseOrder())
                        .thenComparing(SearchResult::bestScore, Comparator.reverseOrder()))
                .limit(Math.max(finalTopK, 0))
                .toList();
    }

    private String buildRerankQuery(RagQueryRewriteService.RewrittenQuery rewrittenQuery) {
        String denseQuery = rewrittenQuery.getDenseQuery();
        String sparseQuery = rewrittenQuery.getSparseQuery();
        if (denseQuery == null || denseQuery.isBlank()) {
            return sparseQuery == null ? rewrittenQuery.getOriginalQuery() : sparseQuery;
        }
        if (sparseQuery == null || sparseQuery.isBlank() || denseQuery.contains(sparseQuery)) {
            return denseQuery;
        }
        return denseQuery + " " + sparseQuery;
    }

    private boolean containsAny(String text, String... terms) {
        if (text == null) {
            return false;
        }
        for (String term : terms) {
            if (text.contains(term.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private String extractMetadataText(String metadata, String fieldName) {
        if (metadata == null || metadata.isBlank()) {
            return "";
        }
        try {
            JsonObject object = JsonParser.parseString(metadata).getAsJsonObject();
            if (!object.has(fieldName) || object.get(fieldName).isJsonNull()) {
                return "";
            }
            return object.get(fieldName).getAsString();
        } catch (Exception e) {
            logger.warn("解析搜索结果 metadata.{} 失败: {}", fieldName, e.getMessage());
            return "";
        }
    }

    private String nullToBlank(String value) {
        return value == null ? "" : value;
    }

    private List<SearchResult> applyRerankOrFallback(String query, List<SearchResult> candidates,
                                                      int finalTopK, SearchTrace trace) {
        if (!rerankService.isEnabled()) {
            trace.setRerankStatus("disabled");
            return firstN(candidates, finalTopK);
        }

        try {
            List<String> documents = candidates.stream()
                    .map(SearchResult::getContent)
                    .toList();

            List<DashScopeRerankService.RerankResult> rerankResults =
                    rerankService.rerank(query, documents, finalTopK);

            List<SearchResult> reranked = new ArrayList<>();
            for (DashScopeRerankService.RerankResult rerankResult : rerankResults) {
                int index = rerankResult.getIndex();
                if (index < 0 || index >= candidates.size()) {
                    logger.warn("跳过越界 rerank index: {}, candidateCount={}", index, candidates.size());
                    continue;
                }
                SearchResult result = candidates.get(index);
                result.setRerankScore(rerankResult.getRelevanceScore());
                reranked.add(result);
            }

            if (reranked.isEmpty()) {
                trace.setRerankStatus("fallback_vector");
                trace.setFallbackReason("rerank 返回空结果或无有效 index");
                logger.warn("rerank 返回空结果或无有效 index，降级返回向量检索前 {} 条", finalTopK);
                return firstN(candidates, finalTopK);
            }

            trace.setRerankStatus("success");
            for (int i = 0; i < reranked.size(); i++) {
                SearchResult result = reranked.get(i);
                logger.info("rerank 最终结果 {}/{}: id={}, score={}, rerankScore={}, metadata={}",
                        i + 1, reranked.size(), result.getId(), result.getScore(),
                        result.getRerankScore(), result.getMetadata());
            }
            return firstN(reranked, finalTopK);
        } catch (Exception e) {
            trace.setRerankStatus("fallback_vector");
            trace.setFallbackReason(e.getMessage());
            trace.setRerankException(e);
            logger.warn("rerank 调用失败，降级返回向量检索前 {} 条: {}", finalTopK, e.getMessage(), e);
            return firstN(candidates, finalTopK);
        }
    }

    private List<SearchResult> firstN(List<SearchResult> results, int limit) {
        if (results == null || results.isEmpty() || limit <= 0) {
            return List.of();
        }
        return new ArrayList<>(results.subList(0, Math.min(limit, results.size())));
    }

    private List<SearchResult> expandParentChunks(List<SearchResult> results) {
        if (results == null || results.isEmpty()) {
            return List.of();
        }

        Map<String, String> parentTextCache = new HashMap<>();
        for (SearchResult result : results) {
            if (result.getFocusedContent() == null || result.getFocusedContent().isBlank()) {
                result.setFocusedContent(result.getContent());
            }
            String parentChunkId = extractParentChunkId(result.getMetadata());
            if (parentChunkId == null || parentChunkId.isBlank()) {
                continue;
            }

            String parentText = parentTextCache.computeIfAbsent(parentChunkId, chunkId -> {
                String text = knowledgeSegmentService.getTextByChunkId(chunkId);
                return text == null ? NULL_PARENT_TEXT : text;
            });
            if (parentText == null || parentText.isBlank()) {
                logger.warn("未找到父分段文本, parentChunkId={}, resultId={}", parentChunkId, result.getId());
                continue;
            }
            result.setContent(parentText);
            result.setExpandedParentChunkId(parentChunkId);
        }
        return results;
    }

    private String extractParentChunkId(String metadata) {
        if (metadata == null || metadata.isBlank()) {
            return null;
        }
        try {
            JsonObject object = JsonParser.parseString(metadata).getAsJsonObject();
            if (!object.has(MetadataKeys.PARENT_CHUNK_ID) || object.get(MetadataKeys.PARENT_CHUNK_ID).isJsonNull()) {
                return null;
            }
            return object.get(MetadataKeys.PARENT_CHUNK_ID).getAsString();
        } catch (Exception e) {
            logger.warn("解析搜索结果 parentChunkId 失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 搜索结果类
     */
    @Setter
    @Getter
    public static class SearchResult {
        private String id;
        private String content;
        private float score;
        private Double rerankScore;
        private String metadata;
        private String focusedContent;
        private String expandedParentChunkId;
        private List<String> retrievalSources = new ArrayList<>();
        private int signalCoverageScore;
        private List<String> matchedSignals = new ArrayList<>();
        private int sectionMatchScore;
        private List<String> matchedSectionSignals = new ArrayList<>();
        private boolean rescueCandidate;
        private boolean preferredSourceMatched;

        private void addRetrievalSource(String retrievalSource) {
            if (retrievalSource == null || retrievalSource.isBlank()) {
                return;
            }
            if (!retrievalSources.contains(retrievalSource)) {
                retrievalSources.add(retrievalSource);
            }
        }

        private float bestScore() {
            return score;
        }

        private double rerankScoreOrZero() {
            return rerankScore == null ? 0.0 : rerankScore;
        }

    }

    /**
     * 搜索链路详情，用于日志记录。
     */
    @Setter
    @Getter
    public static class SearchTrace {
        private String query;
        private int candidateTopK;
        private int finalTopK;
        private boolean rerankEnabled;
        private String rerankModel;
        private String rerankStatus;
        private String fallbackReason;
        private Exception rerankException;
        private String rewrittenDenseQuery;
        private String rewrittenSparseQuery;
        private List<String> querySignals = List.of();
        private List<String> sectionSignals = List.of();
        private List<String> preferredSources = List.of();
        private boolean hybridEnabled;
        private String hybridRanker;
        private List<SearchResult> bm25Candidates = List.of();
        private List<SearchResult> vectorCandidates = List.of();
        private List<SearchResult> mergedCandidates = List.of();
        private List<SearchResult> rescueCandidates = List.of();
        private List<SearchResult> confidenceFilteredResults = List.of();
        private List<SearchResult> confidenceDiscardedResults = List.of();
        private List<SearchResult> finalResults = List.of();

        public SearchTrace(String query, int candidateTopK, int finalTopK,
                           boolean rerankEnabled, String rerankModel) {
            this.query = query;
            this.candidateTopK = candidateTopK;
            this.finalTopK = finalTopK;
            this.rerankEnabled = rerankEnabled;
            this.rerankModel = rerankModel;
        }
    }
}
