package org.yun.service;

import org.yun.intent.IntentRecognitionResult;
import org.yun.intent.IntentType;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RagQueryRewriteServiceTest {

    @Test
    void promptContainsFewShotExamplesForContextAndAmbiguity() {
        TestRewriteService service = service("unused");
        String prompt = service.buildRewritePrompt("它的问题怎么处理？", RewriteContext.empty());

        assertTrue(prompt.contains("Service Unavailable 的 P1 响应时限是什么？"));
        assertTrue(prompt.contains("它的问题怎么处理？"));
        assertTrue(prompt.contains("payment-service 和 order-service 都有 ServiceUnavailable"));
        assertTrue(prompt.contains("不要强行选择"));
    }

    @Test
    void llmRewriteIsThenEnhancedByRules() {
        TestRewriteService service = service("payment-service ServiceUnavailable 最近一小时 服务不可用 处置流程");
        RewriteContext context = context("payment-service 最近一小时 ServiceUnavailable", "payment-service", "ServiceUnavailable", "最近一小时");

        RagQueryRewriteService.RewrittenQuery result = service.rewrite("它的问题怎么处理？", context);

        assertEquals("它的问题怎么处理？", result.getOriginalQuery());
        assertTrue(result.getDenseQuery().contains("payment-service ServiceUnavailable 最近一小时"));
        assertTrue(result.getDenseQuery().contains("服务不可用"));
        assertTrue(result.getSparseQuery().contains("ServiceUnavailable"));
        assertTrue(result.getSparseQuery().contains("数据库连接失败"));
        assertTrue(result.getPreferredSources().contains("service_unavailable.md"));
    }

    @Test
    void emptyLlmResponseFallsBackToRules() {
        TestRewriteService service = service("   ");

        RagQueryRewriteService.RewrittenQuery result = service.rewrite("HighMemoryUsage 怎么排查？", RewriteContext.empty());

        assertTrue(result.getDenseQuery().contains("HighMemoryUsage"));
        assertTrue(result.getDenseQuery().contains("内存使用率过高"));
        assertTrue(result.getPreferredSources().contains("memory_high_usage.md"));
    }

    @Test
    void llmExceptionFallsBackToRules() {
        TestRewriteService service = service(null);
        service.throwOnCall = true;

        RagQueryRewriteService.RewrittenQuery result = service.rewrite("SlowResponse 怎么处理？", RewriteContext.empty());

        assertTrue(result.getDenseQuery().contains("SlowResponse"));
        assertTrue(result.getDenseQuery().contains("响应时间"));
        assertTrue(result.getPreferredSources().contains("slow_response.md"));
    }

    @Test
    void tooLongLlmResponseFallsBackToRules() {
        TestRewriteService service = service("x".repeat(301));

        RagQueryRewriteService.RewrittenQuery result = service.rewrite("HighCPUUsage 怎么处理？", RewriteContext.empty());

        assertTrue(result.getDenseQuery().contains("HighCPUUsage"));
        assertTrue(result.getDenseQuery().contains("CPU使用率过高"));
        assertTrue(result.getPreferredSources().contains("cpu_high_usage.md"));
    }

    @Test
    void contextFactoryCopiesIntentEntities() {
        RewriteContext context = context("payment-service 最近一小时 ServiceUnavailable", "payment-service", "ServiceUnavailable", "最近一小时");

        assertEquals(IntentType.INTERNAL_DOCS.name(), context.getIntent());
        assertEquals("payment-service", context.getEntities().getService());
        assertEquals("ServiceUnavailable", context.getEntities().getAlertName());
        assertEquals("最近一小时", context.getEntities().getTimeRange());
    }

    @Test
    void normalizesToolTypoAndAddsLogQueryTerms() {
        TestRewriteService service = service("   ");

        RagQueryRewriteService.RewrittenQuery result = service.rewrite(
                "怎么用 qeury_logs 查询 database-slow-query 日志主题 查询参数？",
                RewriteContext.empty()
        );

        assertTrue(result.getOriginalQuery().contains("query_logs"));
        assertTrue(result.getSparseQuery().contains("query_logs"));
        assertTrue(result.getSparseQuery().contains("database-slow-query"));
        assertTrue(result.getSparseQuery().contains("日志主题"));
        assertTrue(result.getSparseQuery().contains("查询参数"));
    }

    @Test
    void diskAndContactQueriesReceivePreferredSourceAndExactTerms() {
        TestRewriteService service = service("   ");

        RagQueryRewriteService.RewrittenQuery disk = service.rewrite(
                "磁盘满 HighDiskUsage 缓存占用大 LRU Redis 怎么处理？",
                RewriteContext.empty()
        );
        RagQueryRewriteService.RewrittenQuery contact = service.rewrite(
                "HighMemoryUsage 联系方式 ops-team 是哪个？",
                RewriteContext.empty()
        );

        assertTrue(disk.getPreferredSources().contains("disk_high_usage.md"));
        assertTrue(disk.getSparseQuery().contains("LRU"));
        assertTrue(disk.getSparseQuery().contains("Redis"));
        assertTrue(contact.getPreferredSources().contains("memory_high_usage.md"));
        assertTrue(contact.getSparseQuery().contains("ops-team@company.com"));
    }

    private TestRewriteService service(String response) {
        TestRewriteService service = new TestRewriteService(response);
        ReflectionTestUtils.setField(service, "llmRewriteEnabled", true);
        return service;
    }

    private RewriteContext context(String historyText, String service, String alertName, String timeRange) {
        IntentRecognitionResult result = new IntentRecognitionResult();
        result.setReasoning("internal docs");
        result.setRelated(true);
        result.setIntent(IntentType.INTERNAL_DOCS.name());
        result.setSecondaryIntents(List.of());
        result.setConfidence(0.9);
        IntentRecognitionResult.Entities entities = new IntentRecognitionResult.Entities();
        entities.setService(service);
        entities.setAlertName(alertName);
        entities.setTimeRange(timeRange);
        result.setEntities(entities);

        return RewriteContext.from(List.of(
                Map.of("role", "user", "content", historyText),
                Map.of("role", "assistant", "content", "你想查看告警、日志，还是处理流程？")
        ), result);
    }

    private static class TestRewriteService extends RagQueryRewriteService {
        private final String response;
        private boolean throwOnCall;

        private TestRewriteService(String response) {
            this.response = response;
        }

        @Override
        protected String callRewriteModel(String prompt) {
            if (throwOnCall) {
                throw new RuntimeException("model failed");
            }
            return response;
        }
    }
}
