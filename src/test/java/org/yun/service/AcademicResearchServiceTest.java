package org.yun.service;

import org.junit.jupiter.api.Test;
import org.yun.dto.AcademicResearchRequest;
import org.yun.dto.AcademicResearchResponse;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcademicResearchServiceTest {

    @Test
    void academicResearchRequestCapsMaxPapersAtEight() {
        AcademicResearchRequest request = new AcademicResearchRequest();
        request.setConversationId("conversation-1");
        request.setMessage("帮我做 related work");
        request.setMaxPapers(20);

        assertEquals(8, request.normalizedMaxPapers());
    }

    @Test
    void academicResearchRequestDefaultsMaxPapersToEight() {
        AcademicResearchRequest request = new AcademicResearchRequest();

        assertEquals(8, request.normalizedMaxPapers());
    }

    @Test
    void academicResearchResponseBuildsConfirmationResponse() {
        AcademicResearchResponse response = AcademicResearchResponse.needsConfirmation(
                "conversation-1",
                "请确认要精读哪些编号",
                8,
                List.of("未精读任何论文")
        );

        assertEquals(AcademicResearchResponse.Status.NEEDS_CONFIRMATION, response.getStatus());
        assertEquals("conversation-1", response.getConversationId());
        assertEquals(8, response.getCandidateCount());
        assertTrue(response.getReadPaperIndexes().isEmpty());
        assertEquals(List.of("未精读任何论文"), response.getWarnings());
    }
}
