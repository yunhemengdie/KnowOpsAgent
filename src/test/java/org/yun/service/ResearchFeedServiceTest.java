package org.yun.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.yun.config.ResearchFeedProperties;
import org.yun.dto.ResearchFeedItemDto;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResearchFeedServiceTest {

    private static final String FEED_CACHE_KEY = "research-feed:feed-cache";
    private static final String ARXIV_CACHE_KEY = "research-feed:arxiv-cache";

    @Test
    @SuppressWarnings("unchecked")
    void cachedFeedServesRedisFeedCacheAndCreatesSession() throws Exception {
        CacheFixture fixture = fixture();
        ResearchFeedService.CachedFeedData cached = new ResearchFeedService.CachedFeedData();
        cached.setPool(List.of(item("arXiv", "Smart poultry monitoring", "https://arxiv.org/abs/2601.00001")));
        cached.setWeekStart("2026-05-16T00:00:00Z");
        cached.setWeekEnd("2026-06-15T00:00:00Z");
        when(fixture.valueOperations().get(FEED_CACHE_KEY))
                .thenReturn(new ObjectMapper().writeValueAsString(cached));

        Map<String, Object> result = fixture.service().cachedFeed();

        assertTrue((Boolean) result.get("ok"));
        assertTrue((Boolean) result.get("cached"));
        assertEquals("2026-05-16T00:00:00Z", result.get("weekStart"));
        List<ResearchFeedItemDto> items = (List<ResearchFeedItemDto>) result.get("items");
        assertEquals(1, items.size());
        assertEquals("Smart poultry monitoring", items.get(0).getTitle());
        assertFalse((Boolean) result.get("hasMore"));
        assertNotNull(result.get("sessionId"));

        ArgumentCaptor<String> sessionJson = ArgumentCaptor.forClass(String.class);
        verify(fixture.valueOperations()).set(
                eq("research-feed:session:" + result.get("sessionId")),
                sessionJson.capture(),
                eq(86400L),
                eq(TimeUnit.SECONDS)
        );
        assertTrue(sessionJson.getValue().contains("Smart poultry monitoring"));
    }

    @Test
    void cachedFeedReturnsFalseWhenRedisCacheMissing() {
        CacheFixture fixture = fixture();
        when(fixture.valueOperations().get(anyString())).thenReturn(null);

        Map<String, Object> result = fixture.service().cachedFeed();

        assertEquals(false, result.get("ok"));
        assertEquals("暂无缓存，请点击获取最新。", result.get("error"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void cachedFeedFallsBackToExistingArxivCache() throws Exception {
        CacheFixture fixture = fixture();
        when(fixture.valueOperations().get(FEED_CACHE_KEY)).thenReturn(null);
        when(fixture.valueOperations().get(ARXIV_CACHE_KEY))
                .thenReturn(new ObjectMapper().writeValueAsString(List.of(
                        item("arXiv", "Smart poultry monitoring", "https://arxiv.org/abs/2601.00002")
                )));

        Map<String, Object> result = fixture.service().cachedFeed();

        assertTrue((Boolean) result.get("ok"));
        assertTrue((Boolean) result.get("cached"));
        List<ResearchFeedItemDto> items = (List<ResearchFeedItemDto>) result.get("items");
        assertEquals(1, items.size());
        assertEquals("Smart poultry monitoring", items.get(0).getTitle());
        assertNotNull(result.get("sessionId"));
    }

    @SuppressWarnings("unchecked")
    private CacheFixture fixture() {
        ResearchFeedProperties properties = new ResearchFeedProperties();
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOperations = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        return new CacheFixture(valueOperations, new ResearchFeedService(properties, redisTemplate));
    }

    private ResearchFeedItemDto item(String source, String title, String url) {
        ResearchFeedItemDto item = new ResearchFeedItemDto();
        item.setSource(source);
        item.setTitle(title);
        item.setUrl(url);
        item.setSummary("poultry iot farming");
        item.setPublishedAt("2026-06-10T00:00:00Z");
        return item;
    }

    private record CacheFixture(
            ValueOperations<String, String> valueOperations,
            ResearchFeedService service) {
    }
}
