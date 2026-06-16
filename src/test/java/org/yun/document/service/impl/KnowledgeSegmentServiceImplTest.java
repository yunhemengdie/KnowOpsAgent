package org.yun.document.service.impl;

import org.yun.document.entity.KnowledgeSegment;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;

class KnowledgeSegmentServiceImplTest {

    private static final String CHUNK_ID = "parent-1";
    private static final String CACHE_KEY = "knowledge:segment:text:" + CHUNK_ID;

    @Test
    void returnsRedisHitWithoutQueryingMysql() {
        CacheFixture fixture = fixture();
        KnowledgeSegmentServiceImpl service = spy(new KnowledgeSegmentServiceImpl(fixture.redisTemplate()));
        when(fixture.valueOperations().get(CACHE_KEY)).thenReturn("cached parent text");

        String text = service.getTextByChunkId(CHUNK_ID);

        assertEquals("cached parent text", text);
        verify(service, never()).getOne(any());
    }

    @Test
    void returnsNullForRedisNegativeCache() {
        CacheFixture fixture = fixture();
        KnowledgeSegmentServiceImpl service = spy(new KnowledgeSegmentServiceImpl(fixture.redisTemplate()));
        when(fixture.valueOperations().get(CACHE_KEY)).thenReturn("");

        String text = service.getTextByChunkId(CHUNK_ID);

        assertNull(text);
        verify(service, never()).getOne(any());
    }

    @Test
    void writesRedisWhenMysqlHit() {
        CacheFixture fixture = fixture();
        KnowledgeSegmentServiceImpl service = spy(new KnowledgeSegmentServiceImpl(fixture.redisTemplate()));
        KnowledgeSegment segment = new KnowledgeSegment();
        segment.setText("mysql parent text");
        doReturn(segment).when(service).getOne(any());

        String text = service.getTextByChunkId(CHUNK_ID);

        assertEquals("mysql parent text", text);
        verify(fixture.valueOperations()).set(CACHE_KEY, "mysql parent text", 30L, TimeUnit.SECONDS);
    }

    @Test
    void writesNegativeCacheWhenMysqlMiss() {
        CacheFixture fixture = fixture();
        KnowledgeSegmentServiceImpl service = spy(new KnowledgeSegmentServiceImpl(fixture.redisTemplate()));
        doReturn(null).when(service).getOne(any());

        String text = service.getTextByChunkId(CHUNK_ID);

        assertNull(text);
        verify(fixture.valueOperations()).set(CACHE_KEY, "", 30L, TimeUnit.SECONDS);
    }

    @Test
    void fallsBackToMysqlWhenRedisReadFails() {
        CacheFixture fixture = fixture();
        KnowledgeSegmentServiceImpl service = spy(new KnowledgeSegmentServiceImpl(fixture.redisTemplate()));
        KnowledgeSegment segment = new KnowledgeSegment();
        segment.setText("mysql fallback text");
        when(fixture.valueOperations().get(CACHE_KEY)).thenThrow(new RuntimeException("redis down"));
        doReturn(segment).when(service).getOne(any());

        String text = service.getTextByChunkId(CHUNK_ID);

        assertEquals("mysql fallback text", text);
        verify(service).getOne(any());
    }

    @SuppressWarnings("unchecked")
    private CacheFixture fixture() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOperations = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        return new CacheFixture(redisTemplate, valueOperations);
    }

    private record CacheFixture(StringRedisTemplate redisTemplate,
                                ValueOperations<String, String> valueOperations) {
    }
}
