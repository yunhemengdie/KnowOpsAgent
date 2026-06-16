package org.yun.dto;

import lombok.Getter;
import lombok.Setter;

import java.util.HashMap;
import java.util.Map;

/**
 * 文档分片
 */
@Setter
@Getter
public class DocumentChunk {

    // Getters and Setters
    /**
     * 分片内容
     */
    private String content;
    
    /**
     * 分片在原文档中的起始位置
     */
    private int startIndex;
    
    /**
     * 分片在原文档中的结束位置
     */
    private int endIndex;
    
    /**
     * 分片序号（从0开始）
     */
    private int chunkIndex;
    
    /**
     * 分片标题或上下文信息
     */
    private String title;

    /**
     * 全局唯一 chunk ID
     */
    private String chunkId;

    /**
     * 父 chunk ID。只有超长 section 拆出的子 chunk 才有该字段。
     */
    private String parentChunkId;

    /**
     * 父 chunk 不参与向量化。
     */
    private int skipEmbedding;

    /**
     * 分片元数据。
     */
    private Map<String, Object> metadata = new HashMap<>();

    public DocumentChunk() {
    }

    public DocumentChunk(String content, int startIndex, int endIndex, int chunkIndex) {
        this.content = content;
        this.startIndex = startIndex;
        this.endIndex = endIndex;
        this.chunkIndex = chunkIndex;
    }

    @Override
    public String toString() {
        return "DocumentChunk{" +
                "chunkIndex=" + chunkIndex +
                ", title='" + title + '\'' +
                ", contentLength=" + (content != null ? content.length() : 0) +
                ", startIndex=" + startIndex +
                ", endIndex=" + endIndex +
                '}';
    }
}
