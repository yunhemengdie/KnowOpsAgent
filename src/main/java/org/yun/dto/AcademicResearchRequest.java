package org.yun.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class AcademicResearchRequest {

    @JsonAlias({"ConversationId", "conversation_id", "sessionId"})
    private String conversationId;

    @JsonAlias({"question", "Question", "user_request"})
    private String message;

    private Integer maxPapers;

    @JsonAlias({"research_topic", "topic", "Topic"})
    private String researchTopic;

    private List<Integer> confirmedPaperIndexes = new ArrayList<>();

    private OutputType outputType;

    public int normalizedMaxPapers() {
        if (maxPapers == null || maxPapers < 1) {
            return 8;
        }
        return Math.min(maxPapers, 8);
    }

    public List<Integer> normalizedConfirmedPaperIndexes() {
        if (confirmedPaperIndexes == null || confirmedPaperIndexes.isEmpty()) {
            return List.of();
        }
        return confirmedPaperIndexes.stream()
                .filter(index -> index != null && index > 0)
                .distinct()
                .toList();
    }

    public enum OutputType {
        RELATED_WORK,
        METHOD_TABLE,
        EVIDENCE_TABLE,
        SURVEY_OUTLINE
    }
}
