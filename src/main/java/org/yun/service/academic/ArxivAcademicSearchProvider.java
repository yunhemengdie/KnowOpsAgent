package org.yun.service.academic;

import org.springframework.context.annotation.Lazy;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.yun.dto.AcademicSearchResultDto;
import org.yun.service.AcademicSearchService;

import java.util.List;

@Component
@Order(0)
public class ArxivAcademicSearchProvider implements AcademicSearchProvider {

    private final AcademicSearchService academicSearchService;

    public ArxivAcademicSearchProvider(@Lazy AcademicSearchService academicSearchService) {
        this.academicSearchService = academicSearchService;
    }

    @Override
    public String source() {
        return "arXiv";
    }

    @Override
    public List<AcademicSearchResultDto> search(String query, int limit) {
        return academicSearchService.searchArxiv(query, limit);
    }
}
