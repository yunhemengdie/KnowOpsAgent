package org.yun.document.service;

import com.baomidou.mybatisplus.extension.service.IService;
import org.yun.document.entity.KnowledgeSegment;

public interface KnowledgeSegmentService extends IService<KnowledgeSegment> {

    String getTextByChunkId(String chunkId);

    void evictTextCacheByDocumentId(Long documentId);
}
