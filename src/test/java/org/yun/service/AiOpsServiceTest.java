package org.yun.service;

import org.yun.dto.AIOpsRequest;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertTrue;

class AiOpsServiceTest {

    @Test
    void buildTaskPromptIncludesStructuredAiOpsRequest() {
        AiOpsService service = new AiOpsService();
        ReflectionTestUtils.setField(service, "defaultClsTopicId", "topic-id-1");
        ReflectionTestUtils.setField(service, "defaultClsTopicName", "topic-name-1");

        AIOpsRequest request = new AIOpsRequest();
        request.setAlertName("HighErrorRate");
        request.setService("payment-service");
        request.setMode("deep");
        request.setTraceId("trace-1");
        request.setRequestId("request-1");
        request.setUserRequest("请定位 5xx 激增原因");
        AIOpsRequest.TimeRange timeRange = new AIOpsRequest.TimeRange();
        timeRange.setRelativeMinutes(30);
        request.setTimeRange(timeRange);

        String prompt = service.buildTaskPrompt(request);

        assertTrue(prompt.contains("HighErrorRate"));
        assertTrue(prompt.contains("payment-service"));
        assertTrue(prompt.contains("近 30 分钟"));
        assertTrue(prompt.contains("deep"));
        assertTrue(prompt.contains("trace-1"));
        assertTrue(prompt.contains("request-1"));
        assertTrue(prompt.contains("请定位 5xx 激增原因"));
        assertTrue(prompt.contains("topic-id-1"));
        assertTrue(prompt.contains("topic-name-1"));
    }
}
