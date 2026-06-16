package org.yun.chat.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
public class ChatMessageResponse {
    private Long id;
    private String messageId;
    private String conversationId;
    private String type;
    private String content;
    private String transformContent;
    private Integer tokenCount;
    private String modelName;
    private List<RagReferenceResponse> ragReferences;
    private Map<String, Object> metadata;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
