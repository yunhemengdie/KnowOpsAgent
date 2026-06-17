package org.yun.controller;

import org.junit.jupiter.api.Test;
import org.yun.dto.AcademicPaperReadingRequest;
import org.yun.dto.AcademicPaperReadingResultDto;
import org.yun.service.academic.AcademicPaperReadingService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AcademicPaperReadingControllerTest {

    @Test
    void readFromLastSearchDelegatesConversationAndIndex() {
        AcademicPaperReadingService service = mock(AcademicPaperReadingService.class);
        AcademicPaperReadingController controller = new AcademicPaperReadingController(service);
        AcademicPaperReadingResultDto result = new AcademicPaperReadingResultDto();
        result.setStatus("READY");
        when(service.readFromLastSearch("conversation-1", 2)).thenReturn(result);

        AcademicPaperReadingRequest request = new AcademicPaperReadingRequest();
        request.setConversationId("conversation-1");
        request.setIndex(2);

        var response = controller.readFromLastSearch(request);

        assertEquals(200, response.getBody().getCode());
        assertEquals("READY", response.getBody().getData().getStatus());
        verify(service).readFromLastSearch("conversation-1", 2);
    }
}
