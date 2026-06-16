package org.yun.service.academic;

import org.yun.dto.AcademicSearchResultDto;

import java.util.List;

public interface AcademicSearchProvider {

    String source();

    List<AcademicSearchResultDto> search(String query, int limit);
}
