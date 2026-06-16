package org.yun.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;
import lombok.Setter;

/**
 * 单条 arXiv 论文或 GitHub 仓库摘要。
 */
@Getter
@Setter
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ResearchFeedItemDto {

    private String source;
    private String title;
    private String url;
    private String pdfUrl;
    private String summary;
    private String publishedAt;
}
