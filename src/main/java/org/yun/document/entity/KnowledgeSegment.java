package org.yun.document.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Getter;
import lombok.Setter;
import org.yun.document.constant.SegmentStatus;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

@Getter
@Setter
@TableName("knowledge_segment")
public class KnowledgeSegment extends BaseEntity {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @TableId(type = IdType.AUTO)
    private Long id;

    private String text;

    private String chunkId;

    private String metadata;

    private Long documentId;

    private Integer chunkOrder;

    private String embeddingId;

    private SegmentStatus status;

    private Integer skipEmbedding;

    public Map<String, Object> getMetadataMap() {
        if (metadata == null || metadata.isBlank()) {
            return new HashMap<>();
        }
        try {
            return OBJECT_MAPPER.readValue(metadata, new TypeReference<>() {
            });
        } catch (IOException e) {
            return new HashMap<>();
        }
    }
}
