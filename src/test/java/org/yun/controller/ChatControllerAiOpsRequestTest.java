package org.yun.controller;

import org.yun.dto.AIOpsRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class ChatControllerAiOpsRequestTest {

    @Test
    void normalizeAiOpsRequestFillsDefaults() {
        ChatController controller = new ChatController();

        AIOpsRequest request = controller.normalizeAIOpsRequest(null);

        assertEquals("user_001", request.getUserId());
        assertEquals("standard", request.getMode());
        assertNotNull(request.getTraceId());
        assertFalse(request.getTraceId().isBlank());
        assertNotNull(request.getRequestId());
        assertFalse(request.getRequestId().isBlank());
        assertNotNull(request.getTimeRange());
        assertEquals(15, request.getTimeRange().getRelativeMinutes());
        assertNull(request.getConversationId());
    }

    @Test
    void normalizeAiOpsRequestKeepsExplicitRangeAndMode() {
        ChatController controller = new ChatController();
        AIOpsRequest request = new AIOpsRequest();
        request.setUserId(" sre ");
        request.setConversationId(" conversation-1 ");
        request.setMode("DEEP");
        AIOpsRequest.TimeRange timeRange = new AIOpsRequest.TimeRange();
        timeRange.setStartTime(" 2026-06-07T10:00:00+08:00 ");
        timeRange.setEndTime(" 2026-06-07T10:15:00+08:00 ");
        request.setTimeRange(timeRange);

        AIOpsRequest normalized = controller.normalizeAIOpsRequest(request);

        assertEquals("sre", normalized.getUserId());
        assertEquals("conversation-1", normalized.getConversationId());
        assertEquals("deep", normalized.getMode());
        assertEquals("2026-06-07T10:00:00+08:00", normalized.getTimeRange().getStartTime());
        assertEquals("2026-06-07T10:15:00+08:00", normalized.getTimeRange().getEndTime());
        assertNull(normalized.getTimeRange().getRelativeMinutes());
    }
}
