package org.yun.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 养殖智能化论文/仓库聚合推送配置。
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "research-feed")
public class ResearchFeedProperties {

    private boolean enabled = true;

    /** 可选 GitHub PAT，提高 Search API 限额（未配置时 60 次/小时/IP） */
    private String githubToken = "";

    private int connectTimeoutMs = 15000;

    private int readTimeoutMs = 30000;

    /** Redis 会话池 TTL（秒），默认 1 天 */
    private long sessionTtlSeconds = 86400;

    /** arXiv 检索分类 */
    private String arxivCategories = "cs.AI,cs.CV,cs.SY,cs.RO";

    /** arXiv 最大返回数 */
    private int arxivMaxResults = 50;

    /** GitHub 每页数量 */
    private int githubPerPage = 30;

    /** 每批返回条目数 */
    private int batchSize = 10;
}
