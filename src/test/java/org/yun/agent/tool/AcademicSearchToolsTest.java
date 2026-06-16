package org.yun.agent.tool;

import org.yun.service.AcademicSearchService;
import org.junit.jupiter.api.Test;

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
}
