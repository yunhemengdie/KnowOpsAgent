package org.yun.intent;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 意图识别 live 测试。
 *
 * 运行时会直接调用 application.yml 中配置的 intent-recognition.model。
 * 当前默认模型为 deepseek-v4-flash，也可以通过 INTENT_RECOGNITION_MODEL 覆盖。
 *
 * 手动运行方式：
 * 1. 设置 DASHSCOPE_API_KEY
 * 2. 在 IDE 中单独运行本测试类，或执行：mvn -Dtest=IntentRecognitionLiveTest test
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "RUN_LIVE_LLM_TESTS", matches = "true")
class IntentRecognitionLiveTest {

    private static final Logger logger = LoggerFactory.getLogger(IntentRecognitionLiveTest.class);

    @Autowired
    private IntentRecognitionService intentRecognitionService;

    @Test
    void recognizesTypicalIntentScenarios() {
        assertIntent("Service Unavailable 的 P1 响应时限是什么？", IntentType.INTERNAL_DOCS);
        assertIntent("现在有哪些 Prometheus 告警？", IntentType.METRICS_ALERTS);
        assertIntent("查一下 order-service 最近 10 分钟 ERROR 日志", IntentType.LOG_QUERY);
        assertIntent("帮我分析当前服务不可用告警根因并给处置建议", IntentType.AIOPS_DIAGNOSIS);
        assertIntent("最近一小时 payment-service CPU 告警情况？", IntentType.METRICS_ALERTS);
        assertIntent("最近一小时 payment-service 为什么不可用？", IntentType.AIOPS_DIAGNOSIS);
        assertIntentWithSecondary("现在有哪些 Prometheus 告警？是什么意思？",
                IntentType.METRICS_ALERTS, IntentType.INTERNAL_DOCS);
        assertIntent("现在几点？", IntentType.TIME_QUERY);
        assertIntent("帮我写一段会议通知", IntentType.GENERAL_CHAT);
    }

    @Test
    void recognizesWithHistoryContext() {
        List<Map<String, String>> history = List.of(
                Map.of("role", "user", "content", "payment-service 最近不稳定"),
                Map.of("role", "assistant", "content", "你想查看告警、日志，还是做根因分析？")
        );

        IntentRecognitionResult result = intentRecognitionService.recognize("帮我分析一下原因", history);

        logger.info("history intent result: intent={}, related={}, confidence={}, reasoning={}, entities={}",
                result.getIntent(), result.isRelated(), result.getConfidence(), result.getReasoning(), result.getEntities());
        assertNotNull(result);
        assertEquals(IntentType.AIOPS_DIAGNOSIS.name(), result.getIntent());
    }

    private void assertIntent(String question, IntentType expectedIntent) {
        IntentRecognitionResult result = intentRecognitionService.recognize(question, List.of());

        logger.info("question={}, intent={}, related={}, confidence={}, reasoning={}, entities={}",
                question, result.getIntent(), result.isRelated(), result.getConfidence(),
                result.getReasoning(), result.getEntities());

        assertNotNull(result);
        assertEquals(expectedIntent.name(), result.getIntent(), result.getReasoning());
        assertNotNull(result.getEntities());
    }

    private void assertIntentWithSecondary(String question, IntentType expectedIntent, IntentType expectedSecondaryIntent) {
        IntentRecognitionResult result = intentRecognitionService.recognize(question, List.of());

        logger.info("question={}, intent={}, secondaryIntents={}, related={}, confidence={}, reasoning={}, entities={}",
                question, result.getIntent(), result.getSecondaryIntents(), result.isRelated(),
                result.getConfidence(), result.getReasoning(), result.getEntities());

        assertNotNull(result);
        assertEquals(expectedIntent.name(), result.getIntent(), result.getReasoning());
        assertEquals(List.of(expectedSecondaryIntent.name()), result.getSecondaryIntents(), result.getReasoning());
        assertNotNull(result.getEntities());
    }
}
