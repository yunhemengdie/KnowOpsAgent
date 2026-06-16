package org.yun.chat.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class ChatHistoryCacheService {

    private static final Logger logger = LoggerFactory.getLogger(ChatHistoryCacheService.class);
    private static final String KEY_PREFIX = "know-ops-agent:chat-history:";
    private static final Duration TTL = Duration.ofHours(1);
    private static final TypeReference<List<Map<String, String>>> HISTORY_TYPE = new TypeReference<>() {
    };

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    public ChatHistoryCacheService(StringRedisTemplate stringRedisTemplate, ObjectMapper objectMapper) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.objectMapper = objectMapper;
    }

    public Optional<List<Map<String, String>>> getHistory(String conversationId) {
        if (isBlank(conversationId)) {
            return Optional.empty();
        }

        String key = buildKey(conversationId);
        try {
            String json = stringRedisTemplate.opsForValue().get(key);
            if (isBlank(json)) {
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(json, HISTORY_TYPE));
        } catch (Exception e) {
            logger.warn("读取对话历史 Redis 缓存失败, conversationId={}", conversationId, e);
            return Optional.empty();
        }
    }

    public void putHistory(String conversationId, List<Map<String, String>> history, int pairLimit) {
        if (isBlank(conversationId)) {
            return;
        }

        List<Map<String, String>> trimmed = trimToPairs(history, pairLimit);
        try {
            String json = objectMapper.writeValueAsString(trimmed);
            stringRedisTemplate.opsForValue().set(buildKey(conversationId), json, TTL);
        } catch (Exception e) {
            logger.warn("写入对话历史 Redis 缓存失败, conversationId={}", conversationId, e);
        }
    }

    public void deleteHistory(String conversationId) {
        if (isBlank(conversationId)) {
            return;
        }

        try {
            stringRedisTemplate.delete(buildKey(conversationId));
        } catch (Exception e) {
            logger.warn("删除对话历史 Redis 缓存失败, conversationId={}", conversationId, e);
        }
    }

    public List<Map<String, String>> appendTurn(
            List<Map<String, String>> history,
            String userContent,
            String assistantContent,
            int pairLimit) {

        List<Map<String, String>> updated = new ArrayList<>();
        if (history != null) {
            updated.addAll(history);
        }
        if (!isBlank(userContent)) {
            updated.add(Map.of("role", "user", "content", userContent));
        }
        if (!isBlank(assistantContent)) {
            updated.add(Map.of("role", "assistant", "content", assistantContent));
        }
        return trimToPairs(updated, pairLimit);
    }

    List<Map<String, String>> trimToPairs(List<Map<String, String>> history, int pairLimit) {
        if (history == null || history.isEmpty()) {
            return List.of();
        }

        int maxMessages = Math.max(pairLimit, 0) * 2;
        if (maxMessages == 0) {
            return List.of();
        }
        if (history.size() <= maxMessages) {
            return new ArrayList<>(history);
        }
        return new ArrayList<>(history.subList(history.size() - maxMessages, history.size()));
    }

    private String buildKey(String conversationId) {
        return KEY_PREFIX + conversationId;
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
