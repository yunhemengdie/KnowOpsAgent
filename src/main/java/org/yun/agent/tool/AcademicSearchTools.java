package org.yun.agent.tool;

import org.yun.dto.AcademicSearchResultDto;
import org.yun.service.AcademicSearchService;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class AcademicSearchTools {

    private final AcademicSearchService academicSearchService;

    public AcademicSearchTools(AcademicSearchService academicSearchService) {
        this.academicSearchService = academicSearchService;
    }

    @Tool(description = "Search external academic papers via configured academic metadata sources such as arXiv and optional OpenAlex. Use concise English academic keywords for Chinese or conversational input. Returns up to 8 abstract-level paper metadata results and prefers recent relevant papers.")
    public List<AcademicSearchResultDto> searchAcademicPapers(
            @ToolParam(description = "Research topic, paper title, or concise English academic search query") String query) {
        return academicSearchService.search(query, 8);
    }
}
