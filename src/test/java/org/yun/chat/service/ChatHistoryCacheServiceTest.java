package org.yun.chat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatHistoryCacheServiceTest {

    private static final String CONVERSATION_ID = "conversation-1";
    private static final String CACHE_KEY = "know-ops-agent:chat-history:" + CONVERSATION_ID;

    @Test
    void returnsRedisHit() throws Exception {
        CacheFixture fixture = fixture();
        List<Map<String, String>> history = List.of(
                Map.of("role", "user", "content", "查一下告警"),
                Map.of("role", "assistant", "content", "当前有 HighCPUUsage")
        );
        when(fixture.valueOperations().get(CACHE_KEY)).thenReturn(new ObjectMapper().writeValueAsString(history));

        Optional<List<Map<String, String>>> result = fixture.service().getHistory(CONVERSATION_ID);

        assertTrue(result.isPresent());
        assertEquals(history, result.get());
    }

    @Test
    void returnsEmptyForRedisMiss() {
        CacheFixture fixture = fixture();
        when(fixture.valueOperations().get(CACHE_KEY)).thenReturn(null);

        Optional<List<Map<String, String>>> result = fixture.service().getHistory(CONVERSATION_ID);

        assertTrue(result.isEmpty());
    }

    @Test
    void writesTrimmedHistory() {
        CacheFixture fixture = fixture();
        ObjectMapper objectMapper = new ObjectMapper();
        List<Map<String, String>> history = List.of(
                Map.of("role", "user", "content", "u1"),
                Map.of("role", "assistant", "content", "a1"),
                Map.of("role", "user", "content", "u2"),
                Map.of("role", "assistant", "content", "a2"),
                Map.of("role", "user", "content", "u3"),
                Map.of("role", "assistant", "content", "a3")
        );

        fixture.service().putHistory(CONVERSATION_ID, history, 2);

        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(fixture.valueOperations()).set(eq(CACHE_KEY), jsonCaptor.capture(), eq(Duration.ofHours(1)));
        assertDoesNotThrow(() -> {
            List<Map<String, String>> cached = objectMapper.readValue(jsonCaptor.getValue(),
                    new com.fasterxml.jackson.core.type.TypeReference<>() {
                    });
            assertEquals(List.of(
                    Map.of("role", "user", "content", "u2"),
                    Map.of("role", "assistant", "content", "a2"),
                    Map.of("role", "user", "content", "u3"),
                    Map.of("role", "assistant", "content", "a3")
            ), cached);
        });
    }

    @Test
    void ignoresRedisReadException() {
        CacheFixture fixture = fixture();
        when(fixture.valueOperations().get(CACHE_KEY)).thenThrow(new RuntimeException("redis down"));

        assertDoesNotThrow(() -> assertTrue(fixture.service().getHistory(CONVERSATION_ID).isEmpty()));
    }

    @Test
    void ignoresRedisWriteException() {
        CacheFixture fixture = fixture();
        org.mockito.Mockito.doThrow(new RuntimeException("redis down"))
                .when(fixture.valueOperations()).set(eq(CACHE_KEY), any(String.class), eq(Duration.ofHours(1)));

        assertDoesNotThrow(() -> fixture.service().putHistory(CONVERSATION_ID, List.of(), 6));
    }

    @Test
    void deletesHistory() {
        CacheFixture fixture = fixture();

        fixture.service().deleteHistory(CONVERSATION_ID);

        verify(fixture.redisTemplate()).delete(CACHE_KEY);
    }

    @Test
    void appendTurnTrimsToPairLimit() {
        CacheFixture fixture = fixture();
        List<Map<String, String>> history = List.of(
                Map.of("role", "user", "content", "u1"),
                Map.of("role", "assistant", "content", "a1")
        );

        List<Map<String, String>> updated = fixture.service().appendTurn(history, "u2", "a2", 1);

        assertEquals(2, updated.size());
        assertEquals("u2", updated.get(0).get("content"));
        assertEquals("a2", updated.get(1).get("content"));
        assertFalse(updated.stream().anyMatch(item -> "u1".equals(item.get("content"))));
    }

    @SuppressWarnings("unchecked")
    private CacheFixture fixture() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOperations = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        return new CacheFixture(redisTemplate, valueOperations,
                new ChatHistoryCacheService(redisTemplate, new ObjectMapper()));
    }

    private record CacheFixture(
            StringRedisTemplate redisTemplate,
            ValueOperations<String, String> valueOperations,
            ChatHistoryCacheService service) {
    }
}
