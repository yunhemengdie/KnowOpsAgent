package org.yun.service.academic;

import org.junit.jupiter.api.Test;
import org.yun.dto.AcademicSearchResultDto;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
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

        assertEquals(2, store.get("conversation-1").size());
        assertSame(second, store.select("conversation-1", 2));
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
}
