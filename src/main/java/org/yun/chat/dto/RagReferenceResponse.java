package org.yun.chat.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RagReferenceResponse {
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
