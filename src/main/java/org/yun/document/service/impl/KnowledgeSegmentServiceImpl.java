package org.yun.document.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.yun.document.entity.KnowledgeSegment;
import org.yun.document.mapper.KnowledgeSegmentMapper;
import org.yun.document.service.KnowledgeSegmentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
public class KnowledgeSegmentServiceImpl
        extends ServiceImpl<KnowledgeSegmentMapper, KnowledgeSegment>
        implements KnowledgeSegmentService {

    private static final Logger logger = LoggerFactory.getLogger(KnowledgeSegmentServiceImpl.class);
    private static final String CACHE_KEY_PREFIX = "knowledge:segment:text:";
    private static final long CACHE_TTL_SECONDS = 30L;
    private static final String NULL_CACHE_VALUE = "";

    private final StringRedisTemplate stringRedisTemplate;

    public KnowledgeSegmentServiceImpl(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    @Override
    public String getTextByChunkId(String chunkId) {
        if (chunkId == null || chunkId.isBlank()) {
            return null;
        }

        String cacheKey = buildCacheKey(chunkId);
        String cachedText = getCachedText(cacheKey, chunkId);
        if (cachedText != null) {
            return cachedText.isEmpty() ? null : cachedText;
        }

        KnowledgeSegment segment = getOne(new LambdaQueryWrapper<KnowledgeSegment>()
                .eq(KnowledgeSegment::getChunkId, chunkId)
                .last("LIMIT 1"));
        if (segment == null) {
            setCachedText(cacheKey, NULL_CACHE_VALUE, chunkId);
            return null;
        }

        String text = segment.getText();
        setCachedText(cacheKey, text == null ? NULL_CACHE_VALUE : text, chunkId);
        return text;
    }

    @Override
    public void evictTextCacheByDocumentId(Long documentId) {
        if (documentId == null) {
            return;
        }

        List<KnowledgeSegment> segments = list(new LambdaQueryWrapper<KnowledgeSegment>()
                .select(KnowledgeSegment::getChunkId)
                .eq(KnowledgeSegment::getDocumentId, documentId));
        if (segments == null || segments.isEmpty()) {
            return;
        }

        List<String> cacheKeys = segments.stream()
                .map(KnowledgeSegment::getChunkId)
                .filter(chunkId -> chunkId != null && !chunkId.isBlank())
                .map(this::buildCacheKey)
                .toList();
        if (cacheKeys.isEmpty()) {
            return;
        }

        try {
            stringRedisTemplate.delete(cacheKeys);
        } catch (Exception e) {
            logger.warn("删除知识片段 Redis 缓存失败, documentId={}: {}", documentId, e.getMessage(), e);
        }
    }

    private String getCachedText(String cacheKey, String chunkId) {
        try {
            return stringRedisTemplate.opsForValue().get(cacheKey);
        } catch (Exception e) {
            logger.warn("读取知识片段 Redis 缓存失败, chunkId={}: {}", chunkId, e.getMessage(), e);
            return null;
        }
    }

    private void setCachedText(String cacheKey, String text, String chunkId) {
        try {
            stringRedisTemplate.opsForValue().set(cacheKey, text, CACHE_TTL_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            logger.warn("写入知识片段 Redis 缓存失败, chunkId={}: {}", chunkId, e.getMessage(), e);
        }
    }

    private String buildCacheKey(String chunkId) {
        return CACHE_KEY_PREFIX + chunkId;
    }
}
