package org.yun.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
@JsonInclude(JsonInclude.Include.NON_NULL)
public class AcademicSearchResultDto {

    private String source;
    private String title;
    private String url;
    private String pdfUrl;
    private String summary;
    private String publishedAt;
    private String updatedAt;
    private String arxivId;
    private List<String> authors;
    private List<String> categories;
    private String doi;
    private Integer year;
    private String venue;
    private String sourceId;
    private Integer citationCount;
    private List<String> concepts;
}
