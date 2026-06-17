package org.yun.service.academic;

import org.junit.jupiter.api.Test;
import org.yun.dto.AcademicSearchResultDto;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcademicSearchSessionStoreTest {

    @Test
    void savesDefensiveCopyAndSelectsOneBasedIndex() {
        AcademicSearchSessionStore store = new AcademicSearchSessionStore();
        AcademicSearchResultDto first = result("First paper");
        AcademicSearchResultDto second = result("Second paper");
        List<AcademicSearchResultDto> source = new ArrayList<>(List.of(first, second));

        store.save(" conversation-1 ", source);
        source.add(result("Third paper"));

        List<AcademicSearchResultDto> saved = store.get("conversation-1");
        saved.add(result("Local mutation"));

        AcademicSearchResultDto selected = store.select("conversation-1", 2);

        assertEquals(2, store.get("conversation-1").size());
        assertEquals("Second paper", selected.getTitle());
    }

    @Test
    void mutationsToOriginalResultAfterSaveDoNotAlterStoredState() {
        AcademicSearchSessionStore store = new AcademicSearchSessionStore();
        AcademicSearchResultDto original = fullResult("Original title");
        List<String> originalAuthors = original.getAuthors();

        store.save("conversation-1", List.of(original));

        original.setTitle("Mutated title");
        originalAuthors.add("Mutated Author");
        original.getCategories().add("mutated-category");
        original.getConcepts().add("Mutated Concept");

        AcademicSearchResultDto stored = store.select("conversation-1", 1);
        assertEquals("Original title", stored.getTitle());
        assertEquals(List.of("Ada Lovelace", "Grace Hopper"), stored.getAuthors());
        assertEquals(List.of("cs.AI", "cs.CL"), stored.getCategories());
        assertEquals(List.of("Artificial intelligence", "Information retrieval"), stored.getConcepts());
    }

    @Test
    void mutationsToResultReturnedFromGetDoNotAlterStoredState() {
        AcademicSearchSessionStore store = new AcademicSearchSessionStore();
        store.save("conversation-1", List.of(fullResult("Original title")));

        AcademicSearchResultDto returned = store.get("conversation-1").get(0);
        returned.setTitle("Mutated title");
        returned.setAuthors(new ArrayList<>(List.of("Mutated Author")));

        AcademicSearchResultDto stored = store.select("conversation-1", 1);
        assertEquals("Original title", stored.getTitle());
        assertEquals(List.of("Ada Lovelace", "Grace Hopper"), stored.getAuthors());
    }

    @Test
    void mutationsToResultReturnedFromSelectDoNotAlterStoredState() {
        AcademicSearchSessionStore store = new AcademicSearchSessionStore();
        store.save("conversation-1", List.of(fullResult("Original title")));

        AcademicSearchResultDto selected = store.select("conversation-1", 1);
        selected.setTitle("Mutated title");
        selected.setCategories(new ArrayList<>(List.of("mutated-category")));
        selected.setConcepts(new ArrayList<>(List.of("Mutated Concept")));

        AcademicSearchResultDto stored = store.select("conversation-1", 1);
        assertEquals("Original title", stored.getTitle());
        assertEquals(List.of("cs.AI", "cs.CL"), stored.getCategories());
        assertEquals(List.of("Artificial intelligence", "Information retrieval"), stored.getConcepts());
    }

    @Test
    void missingConversationStateThrowsHelpfulError() {
        AcademicSearchSessionStore store = new AcademicSearchSessionStore();

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> store.select("missing", 1));

        assertEquals("请先搜索论文，我会保存最近一次搜索结果，然后你可以选择第 N 篇精读。", error.getMessage());
    }

    @Test
    void outOfRangeIndexThrowsResultCountError() {
        AcademicSearchSessionStore store = new AcademicSearchSessionStore();
        store.save("conversation-1", List.of(result("First paper"), result("Second paper")));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> store.select("conversation-1", 3));

        assertEquals("最近一次搜索只有 2 篇，可选择 1-2。", error.getMessage());
    }

    @Test
    void blankConversationIdAndEmptyResultsAreIgnored() {
        AcademicSearchSessionStore store = new AcademicSearchSessionStore();

        store.save("   ", List.of(result("Ignored paper")));
        store.save("conversation-1", List.of(result("Kept paper")));
        store.save("conversation-1", List.of());
        store.save("conversation-1", null);

        assertTrue(store.get("   ").isEmpty());
        assertEquals("Kept paper", store.select("conversation-1", 1).getTitle());
    }

    private AcademicSearchResultDto result(String title) {
        AcademicSearchResultDto dto = new AcademicSearchResultDto();
        dto.setTitle(title);
        return dto;
    }

    private AcademicSearchResultDto fullResult(String title) {
        AcademicSearchResultDto dto = new AcademicSearchResultDto();
        dto.setSource("arxiv");
        dto.setTitle(title);
        dto.setUrl("https://example.com/paper");
        dto.setPdfUrl("https://example.com/paper.pdf");
        dto.setSummary("Summary");
        dto.setPublishedAt("2024-01-02");
        dto.setUpdatedAt("2024-02-03");
        dto.setArxivId("2401.00001");
        dto.setAuthors(new ArrayList<>(List.of("Ada Lovelace", "Grace Hopper")));
        dto.setCategories(new ArrayList<>(List.of("cs.AI", "cs.CL")));
        dto.setDoi("10.1000/example");
        dto.setYear(2024);
        dto.setVenue("Example Venue");
        dto.setSourceId("source-1");
        dto.setCitationCount(42);
        dto.setConcepts(new ArrayList<>(List.of("Artificial intelligence", "Information retrieval")));
        return dto;
    }
}
