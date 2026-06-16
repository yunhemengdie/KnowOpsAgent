package org.yun.chat.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.yun.document.entity.BaseEntity;

import java.util.List;
import java.util.Map;

@Getter
@Setter
@TableName(value = "chat_message", autoResultMap = true)
public class ChatMessage extends BaseEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String messageId;

    private String conversationId;

    private String type;

    private String content;

    private String transformContent;

    private Integer tokenCount;

    private String modelName;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<RagReference> ragReferences;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> metadata;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RagReference {
        private String documentId;
        private String documentTitle;
        private String url;
        private String source;
        private String chunkId;
        private String chunkContent;
        private Double similarityScore;
        private Double rerankScore;
        private String retrievalSource;
        private Map<String, Object> metadata;
    }
}
