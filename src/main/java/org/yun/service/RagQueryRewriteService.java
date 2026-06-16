package org.yun.service;

import lombok.Getter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 规则化 RAG 查询改写：保留原始实体，同时补充中文运维领域关键词。
 */
@Service
public class RagQueryRewriteService {

    private static final Logger logger = LoggerFactory.getLogger(RagQueryRewriteService.class);
    private static final int MAX_LLM_REWRITE_LENGTH = 300;

    private static final Pattern SERVICE_NAME_PATTERN =
            Pattern.compile("\\b[a-zA-Z][a-zA-Z0-9_-]*-service\\b");

    @Autowired
    private LlmChatModelFactory llmChatModelFactory;

    @Value("${rag.query-rewrite.llm.enabled:true}")
    private boolean llmRewriteEnabled;

    @Value("${rag.query-rewrite.llm.model}")
    private String llmRewriteModel;

    @Value("${rag.query-rewrite.llm.temperature:0.1}")
    private double llmRewriteTemperature;

    @Value("${rag.query-rewrite.llm.max-token:256}")
    private int llmRewriteMaxToken;

    public RewrittenQuery rewrite(String query) {
        return rewriteByRules(query, query);
    }

    public RewrittenQuery rewrite(String query, RewriteContext context) {
        String original = query == null ? "" : query.trim();
        RewriteContext safeContext = context == null ? RewriteContext.empty() : context;
        String rewrittenByLlm = tryRewriteWithLlm(original, safeContext);
        String baseQuery = rewrittenByLlm == null ? original : rewrittenByLlm;
        return rewriteByRules(original, baseQuery);
    }

    private RewrittenQuery rewriteByRules(String originalQuery, String baseQuery) {
        String original = originalQuery == null ? "" : originalQuery.trim();
        String base = baseQuery == null || baseQuery.isBlank() ? original : baseQuery.trim();
        base = normalizeKnownTerms(base);
        original = normalizeKnownTerms(original);
        Set<String> denseTerms = new LinkedHashSet<>();
        Set<String> sparseTerms = new LinkedHashSet<>();
        Set<String> preferredSources = new LinkedHashSet<>();

        addIfPresent(sparseTerms, base);
        if (!Objects.equals(base, original)) {
            addIfPresent(sparseTerms, original);
        }
        addServiceNames(base, sparseTerms);
        addServiceNames(original, sparseTerms);

        String combined = (base + " " + original).trim();
        String lower = combined.toLowerCase(Locale.ROOT);
        String alertName = detectAlertName(combined, lower, denseTerms, sparseTerms, preferredSources);
        addDomainTerms(lower, denseTerms, sparseTerms);

        String denseQuery = joinTerms(base, denseTerms);
        String sparseQuery = String.join(" ", sparseTerms);
        if (sparseQuery.isBlank()) {
            sparseQuery = base;
        }

        return new RewrittenQuery(
                original,
                denseQuery.isBlank() ? original : denseQuery,
                sparseQuery,
                new ArrayList<>(sparseTerms),
                alertName,
                new ArrayList<>(preferredSources)
        );
    }

    private String tryRewriteWithLlm(String query, RewriteContext context) {
        if (!llmRewriteEnabled || query == null || query.isBlank()) {
            return null;
        }
        try {
            String response = callRewriteModel(buildRewritePrompt(query, context));
            String rewritten = sanitizeLlmOutput(response);
            if (rewritten.isBlank()) {
                logger.warn("LLM 查询改写返回空结果，降级规则改写");
                return null;
            }
            if (rewritten.length() > MAX_LLM_REWRITE_LENGTH) {
                logger.warn("LLM 查询改写结果过长，降级规则改写: length={}", rewritten.length());
                return null;
            }
            return rewritten;
        } catch (Exception e) {
            logger.warn("LLM 查询改写失败，降级规则改写: {}", e.getMessage());
            logger.debug("LLM 查询改写失败详情", e);
            return null;
        }
    }

    String buildRewritePrompt(String query, RewriteContext context) {
        RewriteContext safeContext = context == null ? RewriteContext.empty() : context;
        return """
                # 角色
                你是内部 AIOps 文档检索 query 改写器。你的任务是把用户问题改写为适合检索内部知识库、故障规范、SLA、应急响应和处置流程的单行查询。
                
                # 输出要求
                - 只输出一行改写后的 query。
                - 不要输出 JSON、Markdown、解释、前缀或引号。
                - 必须保留用户明确提到或上下文实体中的服务名、告警名、时间范围、日志主题、指标名、实例名。
                - 根据历史和实体补全“它”“这个”“刚才那个”等指代。
                - 如果上下文存在多个可能指代对象，不要强行选择其中一个，只保留可确定信息。
                - 面向内部文档检索优化，优先补充故障等级、SLA、处置流程、应急响应、恢复步骤、排查指南、最佳实践等关键词。
                
                # Few-shot 示例
                示例1
                历史：无
                实体：alertName=ServiceUnavailable
                用户问题：Service Unavailable 的 P1 响应时限是什么？
                改写：ServiceUnavailable 服务不可用 P1 响应时限 SLA 故障等级 内部规范
                
                示例2
                历史：
                user: payment-service 最近一小时 ServiceUnavailable
                assistant: 你想查看告警、日志，还是处理流程？
                实体：service=payment-service, alertName=ServiceUnavailable, timeRange=最近一小时
                用户问题：它的问题怎么处理？
                改写：payment-service ServiceUnavailable 最近一小时 服务不可用 处置流程 应急响应 恢复步骤 排查指南
                
                示例3
                历史：
                user: order-service P99 最近升高
                实体：service=order-service, metricName=P99, timeRange=最近
                用户问题：这个告警是什么意思？
                改写：order-service P99 响应时间升高 告警含义 影响范围 处置规范
                
                示例4
                历史：无
                实体：alertName=HighMemoryUsage
                用户问题：内存高了要看哪些东西？
                改写：HighMemoryUsage 内存使用率过高 GC 内存泄漏 堆内存 排查步骤 处置流程
                
                示例5
                历史：
                user: payment-service 和 order-service 都有 ServiceUnavailable
                实体：alertName=ServiceUnavailable
                用户问题：它怎么恢复？
                改写：ServiceUnavailable 服务不可用 恢复流程 应急响应 处置步骤
                
                # 当前上下文
                最近对话历史：
                %s
                
                意图：
                %s
                
                次要意图：
                %s
                
                实体：
                %s
                
                用户问题：
                %s
                
                改写：
                """.formatted(
                formatHistory(safeContext.getHistory()),
                blankToNullText(safeContext.getIntent()),
                safeContext.getSecondaryIntents().isEmpty() ? "无" : String.join(", ", safeContext.getSecondaryIntents()),
                formatEntities(safeContext.getEntities()),
                query
        );
    }

    protected String callRewriteModel(String prompt) {
        ChatModel chatModel = llmChatModelFactory.createChatModel(
                llmRewriteModel,
                llmRewriteTemperature,
                llmRewriteMaxToken,
                0.8
        );
        return chatModel.call(prompt);
    }

    private String sanitizeLlmOutput(String response) {
        if (response == null) {
            return "";
        }
        String cleaned = response
                .replace("\r", "\n")
                .trim();
        if (cleaned.startsWith("```")) {
            cleaned = cleaned.replaceFirst("^```(?:text|markdown)?\\s*", "")
                    .replaceFirst("\\s*```$", "")
                    .trim();
        }
        cleaned = cleaned.lines()
                .map(String::trim)
                .filter(line -> !line.isBlank())
                .findFirst()
                .orElse("");
        cleaned = cleaned.replaceFirst("^改写[:：]\\s*", "")
                .replaceFirst("^Query[:：]\\s*", "")
                .trim();
        if ((cleaned.startsWith("\"") && cleaned.endsWith("\""))
                || (cleaned.startsWith("“") && cleaned.endsWith("”"))) {
            cleaned = cleaned.substring(1, cleaned.length() - 1).trim();
        }
        return cleaned;
    }

    private String normalizeKnownTerms(String query) {
        if (query == null || query.isBlank()) {
            return query;
        }
        return query
                .replace("qeury_logs", "query_logs")
                .replace("queryLogs", "query_logs")
                .replace("短其错施", "短期措施");
    }

    private String formatHistory(List<Map<String, String>> history) {
        if (history == null || history.isEmpty()) {
            return "无";
        }
        StringBuilder builder = new StringBuilder();
        int start = Math.max(0, history.size() - 6);
        for (int i = start; i < history.size(); i++) {
            Map<String, String> message = history.get(i);
            if (message == null) {
                continue;
            }
            String role = message.getOrDefault("role", "unknown");
            String content = message.getOrDefault("content", "");
            if (!content.isBlank()) {
                builder.append(role).append(": ").append(content).append('\n');
            }
        }
        return builder.isEmpty() ? "无" : builder.toString().trim();
    }

    private String formatEntities(RewriteContext.Entities entities) {
        if (entities == null || entities.isEmpty()) {
            return "无";
        }
        List<String> values = new ArrayList<>();
        addEntity(values, "service", entities.getService());
        addEntity(values, "alertName", entities.getAlertName());
        addEntity(values, "logTopic", entities.getLogTopic());
        addEntity(values, "timeRange", entities.getTimeRange());
        addEntity(values, "metricName", entities.getMetricName());
        addEntity(values, "namespace", entities.getNamespace());
        addEntity(values, "instance", entities.getInstance());
        if (entities.getExtra() != null && !entities.getExtra().isEmpty()) {
            entities.getExtra().forEach((key, value) -> addEntity(values, key, value == null ? null : value.toString()));
        }
        return String.join(", ", values);
    }

    private void addEntity(List<String> values, String key, String value) {
        if (value != null && !value.isBlank()) {
            values.add(key + "=" + value);
        }
    }

    private String blankToNullText(String value) {
        return value == null || value.isBlank() ? "无" : value;
    }

    private String detectAlertName(String original, String lower, Set<String> denseTerms,
                                   Set<String> sparseTerms, Set<String> preferredSources) {
        if (containsIgnoreCase(original, "SlowResponse") || containsAny(lower, "slow response", "slowresponse")
                || containsAny(original, "响应时间过长", "响应慢", "慢响应")) {
            addAll(denseTerms, "服务响应时间过长", "响应时间", "P99", "超时", "数据库慢查询", "慢SQL", "SQL优化", "query_logs", "日志主题", "查询参数");
            addAll(sparseTerms, "SlowResponse", "服务响应时间过长", "响应时间", "P99", "超时", "数据库慢查询", "慢SQL", "SQL优化", "索引", "database-slow-query", "query_logs", "日志主题", "查询参数");
            preferredSources.add("slow_response.md");
            return "SlowResponse";
        }
        if (containsIgnoreCase(original, "HighCPUUsage") || containsAny(lower, "high cpu", "cpu high", "highcpuusage")
                || containsAny(original, "CPU使用率过高", "CPU 过高", "CPU高")) {
            addAll(denseTerms, "CPU使用率过高", "CPU", "系统负载", "进程占用", "响应时间");
            addAll(sparseTerms, "HighCPUUsage", "CPU使用率过高", "CPU", "系统负载", "进程占用");
            preferredSources.add("cpu_high_usage.md");
            return "HighCPUUsage";
        }
        if (containsIgnoreCase(original, "HighMemoryUsage") || containsAny(lower, "high memory", "memory high", "highmemoryusage")
                || containsAny(original, "内存使用率过高", "内存高", "内存过高")) {
            addAll(denseTerms, "内存使用率过高", "内存", "GC", "内存泄漏", "堆内存");
            addAll(sparseTerms, "HighMemoryUsage", "内存使用率过高", "内存", "GC", "内存泄漏", "堆内存");
            preferredSources.add("memory_high_usage.md");
            return "HighMemoryUsage";
        }
        if (containsIgnoreCase(original, "ServiceUnavailable") || containsAny(lower, "service unavailable", "unavailable")
                || containsAny(original, "服务不可用", "服务无法访问", "HTTP 503")) {
            addAll(denseTerms, "服务不可用", "连接失败", "健康检查失败", "重启应用", "数据库连接失败");
            addAll(sparseTerms, "ServiceUnavailable", "服务不可用", "连接失败", "健康检查失败", "数据库连接失败");
            preferredSources.add("service_unavailable.md");
            return "ServiceUnavailable";
        }
        if (containsIgnoreCase(original, "HighDiskUsage") || containsAny(lower, "high disk", "disk high", "highdiskusage")
                || containsAny(original, "磁盘使用率过高", "磁盘高", "磁盘空间不足", "磁盘满", "磁盘占用大")) {
            addAll(denseTerms, "磁盘使用率过高", "磁盘", "日志清理", "磁盘空间", "日志轮转", "logrotate", "缓存", "LRU", "Redis");
            addAll(sparseTerms, "HighDiskUsage", "磁盘使用率过高", "磁盘", "日志清理", "磁盘空间", "日志轮转", "logrotate", "缓存", "LRU", "Redis", "外部缓存");
            preferredSources.add("disk_high_usage.md");
            return "HighDiskUsage";
        }
        return null;
    }

    private void addDomainTerms(String lower, Set<String> denseTerms, Set<String> sparseTerms) {
        if (containsAny(lower, "database", "db", "sql", "slow query", "slowquery", "query optimization")) {
            addAll(denseTerms, "数据库慢查询", "慢SQL", "SQL优化", "索引", "执行计划", "连接池", "query_logs", "日志主题", "查询参数");
            addAll(sparseTerms, "数据库慢查询", "慢SQL", "SQL优化", "索引", "执行计划", "连接池", "database-slow-query", "query_logs", "日志主题", "查询参数");
        }
        if (containsAny(lower, "timeout", "latency", "response time", "p99")) {
            addAll(denseTerms, "响应时间", "P99", "超时", "请求堆积");
            addAll(sparseTerms, "响应时间", "P99", "超时", "请求堆积");
        }
        if (containsAny(lower, "cache", "redis")) {
            addAll(denseTerms, "缓存", "Redis", "缓存命中率", "限制缓存大小", "LRU", "外部缓存");
            addAll(sparseTerms, "缓存", "Redis", "缓存命中率", "限制缓存大小", "LRU", "外部缓存");
        }
        if (containsAny(lower, "query_logs", "log topic", "logtopic", "日志主题", "查询参数")) {
            addAll(denseTerms, "query_logs", "日志主题", "查询参数", "地域", "时间范围", "查询条件");
            addAll(sparseTerms, "query_logs", "日志主题", "查询参数", "地域", "时间范围", "查询条件");
        }
        if (containsAny(lower, "logrotate") || containsAny(lower, "日志轮转")) {
            addAll(denseTerms, "日志文件过大", "logrotate", "日志轮转", "保留天数", "日志压缩", "单个日志文件大小");
            addAll(sparseTerms, "日志文件过大", "logrotate", "日志轮转", "保留天数", "日志压缩", "单个日志文件大小");
        }
        if (containsAny(lower, "ops-team", "contact") || containsAny(lower, "联系方式", "联系人", "运维团队")) {
            addAll(denseTerms, "联系方式", "联系人", "运维团队", "紧急电话", "ops-team@company.com");
            addAll(sparseTerms, "联系方式", "联系人", "运维团队", "紧急电话", "ops-team@company.com");
        }
    }

    private void addServiceNames(String query, Set<String> sparseTerms) {
        Matcher matcher = SERVICE_NAME_PATTERN.matcher(query);
        while (matcher.find()) {
            sparseTerms.add(matcher.group());
        }
    }

    private String joinTerms(String original, Set<String> terms) {
        List<String> values = new ArrayList<>();
        if (original != null && !original.isBlank()) {
            values.add(original);
        }
        values.addAll(terms);
        return String.join(" ", values);
    }

    private boolean containsIgnoreCase(String text, String term) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(term.toLowerCase(Locale.ROOT));
    }

    private boolean containsAny(String text, String... terms) {
        for (String term : terms) {
            if (text.contains(term)) {
                return true;
            }
        }
        return false;
    }

    private void addIfPresent(Set<String> terms, String value) {
        if (value != null && !value.isBlank()) {
            terms.add(value);
        }
    }

    private void addAll(Set<String> terms, String... values) {
        for (String value : values) {
            addIfPresent(terms, value);
        }
    }

    @Getter
    public static class RewrittenQuery {
        private final String originalQuery;
        private final String denseQuery;
        private final String sparseQuery;
        private final List<String> keywordTerms;
        private final String alertName;
        private final List<String> preferredSources;

        public RewrittenQuery(String originalQuery, String denseQuery, String sparseQuery,
                              List<String> keywordTerms, String alertName, List<String> preferredSources) {
            this.originalQuery = originalQuery;
            this.denseQuery = denseQuery;
            this.sparseQuery = sparseQuery;
            this.keywordTerms = keywordTerms;
            this.alertName = alertName;
            this.preferredSources = preferredSources;
        }
    }
}
