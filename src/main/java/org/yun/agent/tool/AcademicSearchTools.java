package org.yun.agent.tool;

import org.springframework.beans.factory.annotation.Autowired;
import org.yun.dto.AcademicSearchResultDto;
import org.yun.dto.AcademicPaperReadingResultDto;
import org.yun.service.AcademicSearchService;
import org.yun.service.academic.AcademicPaperReadingService;
import org.yun.service.academic.AcademicSearchSessionStore;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class AcademicSearchTools {

    private final AcademicSearchService academicSearchService;
    private final AcademicSearchSessionStore sessionStore;
    private final AcademicPaperReadingService readingService;
    private final String conversationId;

    public AcademicSearchTools(AcademicSearchService academicSearchService) {
        this(academicSearchService, null, null, null);
    }

    @Autowired
    public AcademicSearchTools(AcademicSearchService academicSearchService,
                               AcademicSearchSessionStore sessionStore,
                               AcademicPaperReadingService readingService) {
        this(academicSearchService, sessionStore, readingService, null);
    }

    private AcademicSearchTools(AcademicSearchService academicSearchService,
                                AcademicSearchSessionStore sessionStore,
                                AcademicPaperReadingService readingService,
                                String conversationId) {
        this.academicSearchService = academicSearchService;
        this.sessionStore = sessionStore;
        this.readingService = readingService;
        this.conversationId = conversationId;
    }

    public AcademicSearchTools scopedToConversation(String conversationId) {
        return new AcademicSearchTools(academicSearchService, sessionStore, readingService, conversationId);
    }

    @Tool(description = "Search external academic papers via configured academic metadata sources such as arXiv and optional OpenAlex. Use concise English academic keywords for Chinese or conversational input. Returns up to 8 numbered abstract-level paper metadata results and saves them as the latest academic-search results for this conversation.")
    public List<AcademicSearchResultDto> searchAcademicPapers(
            @ToolParam(description = "Research topic, paper title, or concise English academic search query") String query) {
        List<AcademicSearchResultDto> results = academicSearchService.search(query, 8);
        if (sessionStore != null && conversationId != null && !conversationId.isBlank()) {
            sessionStore.save(conversationId, results);
        }
        return results;
    }

    @Tool(description = "Read a paper selected from the latest academic-search results in this conversation. The index is one-based, for example 2 means the second listed paper. V1.3 supports full reading only for arXiv PDF results; if parsing fails, returns a retryable failure and abstract-level downgrade note.")
    public AcademicPaperReadingResultDto readAcademicPaperFromLastSearch(
            @ToolParam(description = "One-based paper number from the latest academic-search result list") Integer index) {
        if (readingService == null) {
            throw new IllegalStateException("academic paper reading service is unavailable");
        }
        if (conversationId == null || conversationId.isBlank()) {
            throw new IllegalStateException("当前会话未绑定，无法从最近一次论文搜索结果中选择。");
        }
        int selectedIndex = index == null ? 0 : index;
        return readingService.readFromLastSearch(conversationId, selectedIndex);
    }
}
