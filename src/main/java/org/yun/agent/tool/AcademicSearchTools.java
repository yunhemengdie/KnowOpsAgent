package org.yun.agent.tool;

import org.springframework.beans.factory.annotation.Autowired;
import org.yun.dto.AcademicSearchResultDto;
import org.yun.service.AcademicSearchService;
import org.yun.service.academic.AcademicSearchSessionStore;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class AcademicSearchTools {

    private static final int DEFAULT_MAX_RESULTS = 8;

    private final AcademicSearchService academicSearchService;
    private final AcademicSearchSessionStore sessionStore;
    private final String conversationId;
    private final int maxResults;

    public AcademicSearchTools(AcademicSearchService academicSearchService) {
        this(academicSearchService, null, null, DEFAULT_MAX_RESULTS);
    }

    @Autowired
    public AcademicSearchTools(AcademicSearchService academicSearchService,
                               AcademicSearchSessionStore sessionStore) {
        this(academicSearchService, sessionStore, null, DEFAULT_MAX_RESULTS);
    }

    private AcademicSearchTools(AcademicSearchService academicSearchService,
                                AcademicSearchSessionStore sessionStore,
                                String conversationId,
                                int maxResults) {
        this.academicSearchService = academicSearchService;
        this.sessionStore = sessionStore;
        this.conversationId = conversationId;
        this.maxResults = normalizeMaxResults(maxResults);
    }

    public AcademicSearchTools scopedToConversation(String conversationId) {
        return scopedToConversation(conversationId, DEFAULT_MAX_RESULTS);
    }

    public AcademicSearchTools scopedToConversation(String conversationId, int maxResults) {
        return new AcademicSearchTools(academicSearchService, sessionStore, conversationId, maxResults);
    }

    public List<AcademicSearchResultDto> searchAcademicPapers(
            String query) {
        return searchAcademicPapers(query, null);
    }

    @Tool(description = "Search external academic papers via configured academic metadata sources such as arXiv and optional OpenAlex. Use concise English academic keywords for Chinese or conversational input. Pass maxResults when the user requests a specific count, for example maxResults=1 for one representative paper. Returns numbered abstract-level paper metadata results and saves them as the latest academic-search results for this conversation.")
    public List<AcademicSearchResultDto> searchAcademicPapers(
            @ToolParam(description = "Research topic, paper title, or concise English academic search query") String query,
            @ToolParam(description = "Optional requested result count. Use 1 when the user asks for one representative paper. Capped by the current conversation scope and never above 8.") Integer maxResults) {
        int effectiveMaxResults = effectiveMaxResults(maxResults);
        List<AcademicSearchResultDto> results = academicSearchService.search(query, effectiveMaxResults);
        if (sessionStore != null && conversationId != null && !conversationId.isBlank()) {
            sessionStore.save(conversationId, results);
        }
        return results;
    }

    private int effectiveMaxResults(Integer requestedMaxResults) {
        if (requestedMaxResults == null || requestedMaxResults < 1) {
            return maxResults;
        }
        return Math.min(normalizeMaxResults(requestedMaxResults), maxResults);
    }

    private int normalizeMaxResults(int maxResults) {
        if (maxResults < 1) {
            return DEFAULT_MAX_RESULTS;
        }
        return Math.min(maxResults, DEFAULT_MAX_RESULTS);
    }
}
