package org.yun.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class AcademicResearchResponse {

    private Status status;
    private String conversationId;
    private String message;
    private int candidateCount;
    private List<Integer> readPaperIndexes = new ArrayList<>();
    private List<String> warnings = new ArrayList<>();

    public static AcademicResearchResponse needsConfirmation(String conversationId,
                                                             String message,
                                                             int candidateCount,
                                                             List<String> warnings) {
        AcademicResearchResponse response = new AcademicResearchResponse();
        response.setStatus(Status.NEEDS_CONFIRMATION);
        response.setConversationId(conversationId);
        response.setMessage(message);
        response.setCandidateCount(candidateCount);
        response.setWarnings(safeList(warnings));
        return response;
    }

    public static AcademicResearchResponse completed(String conversationId,
                                                     String message,
                                                     int candidateCount,
                                                     List<Integer> readPaperIndexes,
                                                     List<String> warnings) {
        AcademicResearchResponse response = new AcademicResearchResponse();
        response.setStatus(Status.COMPLETED);
        response.setConversationId(conversationId);
        response.setMessage(message);
        response.setCandidateCount(candidateCount);
        response.setReadPaperIndexes(safeList(readPaperIndexes));
        response.setWarnings(safeList(warnings));
        return response;
    }

    public static AcademicResearchResponse failed(String conversationId, String message, List<String> warnings) {
        AcademicResearchResponse response = new AcademicResearchResponse();
        response.setStatus(Status.FAILED);
        response.setConversationId(conversationId);
        response.setMessage(message);
        response.setWarnings(safeList(warnings));
        return response;
    }

    private static <T> List<T> safeList(List<T> values) {
        return values == null ? List.of() : List.copyOf(values);
    }

    public enum Status {
        NEEDS_CONFIRMATION,
        COMPLETED,
        FAILED
    }
}
