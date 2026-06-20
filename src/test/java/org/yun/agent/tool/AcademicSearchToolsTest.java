package org.yun.agent.tool;

import org.yun.service.AcademicSearchService;
import org.junit.jupiter.api.Test;
import org.yun.service.academic.AcademicSearchSessionStore;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
        AcademicSearchTools tools = new AcademicSearchTools(service, store)
                .scopedToConversation("conversation-1");
        String query = "smart livestock behavior recognition";
        org.yun.dto.AcademicSearchResultDto paper = new org.yun.dto.AcademicSearchResultDto();
        when(service.search(query, 8)).thenReturn(List.of(paper));

        assertEquals(List.of(paper), tools.searchAcademicPapers(query));

        verify(store).save("conversation-1", List.of(paper));
    }

    @Test
    void scopedSearchCanUseCustomResultLimit() {
        AcademicSearchService service = mock(AcademicSearchService.class);
        AcademicSearchSessionStore store = mock(AcademicSearchSessionStore.class);
        AcademicSearchTools tools = new AcademicSearchTools(service, store)
                .scopedToConversation("conversation-1", 2);
        String query = "LLM agents for AIOps";

        when(service.search(query, 2)).thenReturn(List.of());

        assertEquals(List.of(), tools.searchAcademicPapers(query));
        verify(service).search(query, 2);
        verify(store).save("conversation-1", List.of());
    }

    @Test
    void searchCanHonorRequestedSinglePaperLimit() {
        AcademicSearchService service = mock(AcademicSearchService.class);
        AcademicSearchSessionStore store = mock(AcademicSearchSessionStore.class);
        AcademicSearchTools tools = new AcademicSearchTools(service, store)
                .scopedToConversation("conversation-1");
        String query = "GraphRAG representative paper";
        org.yun.dto.AcademicSearchResultDto paper = new org.yun.dto.AcademicSearchResultDto();

        when(service.search(query, 1)).thenReturn(List.of(paper));

        assertEquals(List.of(paper), tools.searchAcademicPapers(query, 1));
        verify(service).search(query, 1);
        verify(store).save("conversation-1", List.of(paper));
    }

    @Test
    void academicSearchToolsDoesNotExposePaperReadingTool() {
        assertThrows(NoSuchMethodException.class,
                () -> AcademicSearchTools.class.getMethod("readAcademicPaperFromLastSearch", Integer.class));
    }
}
