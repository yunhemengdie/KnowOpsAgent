package org.yun.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatControllerRequestTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void chatRequestDefaultsEvaluationModeToFalse() throws Exception {
        ChatController.ChatRequest request = objectMapper.readValue(
                "{\"userId\":\"u1\",\"Question\":\"hello\"}",
                ChatController.ChatRequest.class
        );

        assertFalse(request.isEvaluationModeEnabled());
    }

    @Test
    void chatRequestAcceptsEvaluationModeFlag() throws Exception {
        ChatController.ChatRequest request = objectMapper.readValue(
                "{\"userId\":\"ragas_eval\",\"Question\":\"hello\",\"evaluationMode\":true}",
                ChatController.ChatRequest.class
        );

        assertTrue(request.isEvaluationModeEnabled());
    }
}
