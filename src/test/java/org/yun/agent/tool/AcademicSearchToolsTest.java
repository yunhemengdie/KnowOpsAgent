package org.yun.agent.tool;

import org.yun.service.AcademicSearchService;
import org.junit.jupiter.api.Test;
import org.yun.service.academic.AcademicPaperReadingService;
import org.yun.service.academic.AcademicSearchSessionStore;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AcademicSearchToolsTest {

    @Test
    void delegatesToUnifiedSearchEntryPointWithDemoLimit() {
        AcademicSearchService service = mock(AcademicSearchService.class);
        AcademicSearchTools tools = new AcademicSearchTools(service);
        String query = "smart livestock behavior recognition";

        when(service.search(query, 8)).thenReturn(List.of());

        assertEquals(List.of(), tools.searchAcademicPapers(query));
        verify(service).search(query, 8);
    }

    @Test
    void savesSearchResultsWhenScopedToConversation() {
        AcademicSearchService service = mock(AcademicSearchService.class);
        AcademicSearchSessionStore store = mock(AcademicSearchSessionStore.class);
        AcademicPaperReadingService readingService = mock(AcademicPaperReadingService.class);
        AcademicSearchTools tools = new AcademicSearchTools(service, store, readingService)
                .scopedToConversation("conversation-1");
        String query = "smart livestock behavior recognition";
        org.yun.dto.AcademicSearchResultDto paper = new org.yun.dto.AcademicSearchResultDto();
        when(service.search(query, 8)).thenReturn(List.of(paper));

        assertEquals(List.of(paper), tools.searchAcademicPapers(query));

        verify(store).save("conversation-1", List.of(paper));
    }

    @Test
    void readToolDelegatesToReadingServiceWithBoundConversation() {
        AcademicSearchService service = mock(AcademicSearchService.class);
        AcademicSearchSessionStore store = mock(AcademicSearchSessionStore.class);
        AcademicPaperReadingService readingService = mock(AcademicPaperReadingService.class);
        org.yun.dto.AcademicPaperReadingResultDto expected = new org.yun.dto.AcademicPaperReadingResultDto();
        when(readingService.readFromLastSearch("conversation-1", 2)).thenReturn(expected);

        AcademicSearchTools tools = new AcademicSearchTools(service, store, readingService)
                .scopedToConversation("conversation-1");

        assertEquals(expected, tools.readAcademicPaperFromLastSearch(2));
        verify(readingService).readFromLastSearch("conversation-1", 2);
    }
}
