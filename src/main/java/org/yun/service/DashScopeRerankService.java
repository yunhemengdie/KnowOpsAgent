package org.yun.service;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * DashScope qwen3-rerank HTTP client.
 */
@Service
public class DashScopeRerankService {

    private static final Logger logger = LoggerFactory.getLogger(DashScopeRerankService.class);

    @Value("${dashscope.api.key}")
    private String apiKey;

    @Value("${rag.rerank.enabled:true}")
    private boolean enabled;

    @Value("${rag.rerank.model}")
    private String model;

    @Value("${rag.rerank.endpoint:https://dashscope.aliyuncs.com/compatible-api/v1/reranks}")
    private String endpoint;

    @Value("${rag.rerank.instruct-resource:classpath:prompts/rag-rerank-instruct.txt}")
    private Resource instructResource;

    private String instruct;

    private final RestClient restClient = RestClient.builder().build();

    @PostConstruct
    void loadInstruct() {
        try {
            this.instruct = instructResource.getContentAsString(StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            throw new UncheckedIOException("读取 rerank instruct 文件失败", e);
        }
    }

    public List<RerankResult> rerank(String query, List<String> documents, int topN) {
        if (!enabled) {
            return List.of();
        }
        if (documents == null || documents.isEmpty() || topN <= 0) {
            return List.of();
        }

        int effectiveTopN = Math.min(topN, documents.size());
        Map<String, Object> requestBody = new LinkedHashMap<>();
        requestBody.put("model", model);
        requestBody.put("query", query);
        requestBody.put("documents", documents);
        requestBody.put("top_n", effectiveTopN);
        requestBody.put("instruct", instruct);

        logger.info("开始调用 rerank: model={}, documents={}, topN={}",
                model, documents.size(), effectiveTopN);

        JsonNode response = restClient.post()
                .uri(endpoint)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(requestBody)
                .retrieve()
                .body(JsonNode.class);

        List<RerankResult> results = parseResults(response);
        logger.info("rerank 调用完成: model={}, results={}", model, results.size());
        return results;
    }

    private List<RerankResult> parseResults(JsonNode response) {
        if (response == null) {
            throw new RuntimeException("rerank API 返回空响应");
        }

        JsonNode resultsNode = response.path("output").path("results");
        if (!resultsNode.isArray()) {
            resultsNode = response.path("results");
        }
        if (!resultsNode.isArray()) {
            throw new RuntimeException("rerank API 响应缺少 results: " + response);
        }

        List<RerankResult> results = new ArrayList<>();
        for (JsonNode item : resultsNode) {
            int index = item.path("index").asInt(-1);
            JsonNode scoreNode = item.path("relevance_score");
            if (scoreNode.isMissingNode()) {
                scoreNode = item.path("relevanceScore");
            }
            if (index < 0 || !scoreNode.isNumber()) {
                logger.warn("跳过无效 rerank 结果: {}", item);
                continue;
            }
            results.add(new RerankResult(index, scoreNode.asDouble()));
        }

        return results;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String getModel() {
        return model;
    }

    public static class RerankResult {
        private final int index;
        private final double relevanceScore;

        public RerankResult(int index, double relevanceScore) {
            this.index = index;
            this.relevanceScore = relevanceScore;
        }

        public int getIndex() {
            return index;
        }

        public double getRelevanceScore() {
            return relevanceScore;
        }
    }
}
