package org.yun.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.yun.config.ResearchFeedProperties;
import org.yun.dto.ResearchFeedItemDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 聚合 arXiv 与 GitHub，按最近一周 + 养殖智能化关键词过滤。
 * 会话池存储在 Redis，支持再来10篇不重复直至池耗尽。
 */
@Service
public class ResearchFeedService {

    private static final Logger logger = LoggerFactory.getLogger(ResearchFeedService.class);
    private static final String ATOM_NS = "http://www.w3.org/2005/Atom";
    private static final Pattern WS = Pattern.compile("\\s+");
    private static final String REDIS_KEY_PREFIX = "research-feed:session:";
    private static final String FEED_CACHE_KEY = "research-feed:feed-cache";
    private static final String ARXIV_CACHE_KEY = "research-feed:arxiv-cache";
    private static final long FEED_CACHE_TTL_HOURS = 24;
    private static final long ARXIV_CACHE_TTL_HOURS = 24;

    private final ResearchFeedProperties properties;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient;

    public ResearchFeedService(ResearchFeedProperties properties, StringRedisTemplate redisTemplate) {
        this.properties = properties;
        this.redisTemplate = redisTemplate;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getConnectTimeoutMs()))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public Map<String, Object> startFeed() throws Exception {
        Instant weekEnd = Instant.now();
        Instant weekStart = weekEnd.minus(30, ChronoUnit.DAYS);

        List<String> errors = new ArrayList<>();
        List<ResearchFeedItemDto> pool = new ArrayList<>();

        try {
            pool.addAll(fetchArxiv());
        } catch (Exception e) {
            String msg = "arXiv 获取失败: " + e.getMessage();
            logger.warn(msg, e);
            errors.add(msg);
        }

        try {
            pool.addAll(fetchGithub(weekStart));
        } catch (Exception e) {
            String msg = "GitHub 获取失败: " + e.getMessage();
            logger.warn(msg, e);
            errors.add(msg);
        }

        pool = dedupeAndFilter(pool, weekStart, weekEnd);
        Collections.shuffle(pool, ThreadLocalRandom.current());

        if (pool.isEmpty()) {
            String reason = errors.isEmpty()
                    ? "最近30天内未检索到符合条件的论文/仓库，请稍后重试。"
                    : "获取失败: " + String.join("; ", errors);
            return Map.of("ok", false, "error", reason);
        }

        saveFeedCache(pool, weekStart.toString(), weekEnd.toString());
        return servePool(pool, weekStart.toString(), weekEnd.toString(), false);
    }

    public Map<String, Object> cachedFeed() {
        CachedFeedData cached = loadFeedCache();
        if (cached != null && cached.getPool() != null && !cached.getPool().isEmpty()) {
            return servePool(cached.getPool(), cached.getWeekStart(), cached.getWeekEnd(), true);
        }

        List<ResearchFeedItemDto> arxivCached = loadArxivCache();
        if (arxivCached == null || arxivCached.isEmpty()) {
            return Map.of("ok", false, "error", "暂无缓存，请点击获取最新。");
        }

        Instant weekEnd = Instant.now();
        Instant weekStart = weekEnd.minus(30, ChronoUnit.DAYS);
        return servePool(arxivCached, weekStart.toString(), weekEnd.toString(), true);
    }

    private Map<String, Object> servePool(List<ResearchFeedItemDto> pool,
                                         String weekStart,
                                         String weekEnd,
                                         boolean cached) {
        String sessionId = UUID.randomUUID().toString();
        SessionData session = new SessionData();
        session.setPool(new ArrayList<>(pool));
        session.setServedUrls(new LinkedHashSet<>());
        session.setWeekStart(weekStart);
        session.setWeekEnd(weekEnd);

        List<ResearchFeedItemDto> firstBatch = takeBatch(session, properties.getBatchSize());
        saveSession(sessionId, session);
        return buildResponse(sessionId, session, firstBatch, cached);
    }

    public Map<String, Object> more(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Map.of("ok", false, "error", "缺少 sessionId");
        }
        SessionData session = loadSession(sessionId.trim());
        if (session == null) {
            return Map.of("ok", false, "error", "会话已过期，请重新点击获取最近论文。");
        }
        List<ResearchFeedItemDto> batch = takeBatch(session, properties.getBatchSize());
        if (batch.isEmpty()) {
            return Map.of("ok", true, "sessionId", sessionId, "items", List.of(),
                    "hasMore", false, "remaining", 0,
                    "weekStart", session.getWeekStart(), "weekEnd", session.getWeekEnd(),
                    "message", "本周池内已无未展示条目，可重新获取以拉取最新数据。");
        }
        saveSession(sessionId, session);
        return buildResponse(sessionId, session, batch, false);
    }

    // ==================== Redis ====================

    private void saveFeedCache(List<ResearchFeedItemDto> items, String weekStart, String weekEnd) {
        try {
            CachedFeedData data = new CachedFeedData();
            data.setPool(items);
            data.setWeekStart(weekStart);
            data.setWeekEnd(weekEnd);
            String json = objectMapper.writeValueAsString(data);
            redisTemplate.opsForValue().set(FEED_CACHE_KEY, json,
                    FEED_CACHE_TTL_HOURS, TimeUnit.HOURS);
            logger.info("research-feed 聚合结果已缓存，共 {} 条，TTL {} 小时", items.size(), FEED_CACHE_TTL_HOURS);
        } catch (Exception e) {
            logger.warn("Redis save research-feed cache failed: {}", e.getMessage());
        }
    }

    private CachedFeedData loadFeedCache() {
        try {
            String json = redisTemplate.opsForValue().get(FEED_CACHE_KEY);
            if (json == null || json.isBlank()) {
                return null;
            }
            return objectMapper.readValue(json, CachedFeedData.class);
        } catch (Exception e) {
            logger.warn("Redis load research-feed cache failed: {}", e.getMessage());
            return null;
        }
    }

    private void saveArxivCache(List<ResearchFeedItemDto> items) {
        try {
            String json = objectMapper.writeValueAsString(items);
            redisTemplate.opsForValue().set(ARXIV_CACHE_KEY, json,
                    ARXIV_CACHE_TTL_HOURS, TimeUnit.HOURS);
            logger.info("arXiv 结果已缓存，共 {} 条，TTL {} 小时", items.size(), ARXIV_CACHE_TTL_HOURS);
        } catch (Exception e) {
            logger.warn("Redis save arXiv cache failed: {}", e.getMessage());
        }
    }

    private List<ResearchFeedItemDto> loadArxivCache() {
        try {
            String json = redisTemplate.opsForValue().get(ARXIV_CACHE_KEY);
            if (json == null || json.isBlank()) {
                return null;
            }
            return objectMapper.readValue(json,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, ResearchFeedItemDto.class));
        } catch (Exception e) {
            logger.warn("Redis load arXiv cache failed: {}", e.getMessage());
            return null;
        }
    }

    private void saveSession(String sessionId, SessionData session) {
        try {
            String json = objectMapper.writeValueAsString(session);
            redisTemplate.opsForValue().set(REDIS_KEY_PREFIX + sessionId, json,
                    properties.getSessionTtlSeconds(), TimeUnit.SECONDS);
        } catch (Exception e) {
            logger.error("Redis save research-feed session failed: {}", e.getMessage());
        }
    }

    private SessionData loadSession(String sessionId) {
        try {
            String json = redisTemplate.opsForValue().get(REDIS_KEY_PREFIX + sessionId);
            if (json == null || json.isBlank()) {
                return null;
            }
            return objectMapper.readValue(json, SessionData.class);
        } catch (Exception e) {
            logger.warn("Redis load research-feed session failed: {}", e.getMessage());
            return null;
        }
    }

    // ==================== fetch ====================

    private List<ResearchFeedItemDto> fetchArxiv() throws Exception {
        // 先尝试从 Redis 缓存读取
        List<ResearchFeedItemDto> cached = loadArxivCache();
        if (cached != null) {
            logger.info("arXiv 结果命中缓存，共 {} 条", cached.size());
            return cached;
        }

        List<ResearchFeedItemDto> list = new ArrayList<>();
        StringBuilder q = new StringBuilder();
        q.append("(cat:cs.AI OR cat:cs.CV OR cat:cs.SY OR cat:cs.RO) AND ");
        q.append("(all:\"poultry\" OR all:\"broiler\" OR all:\"chicken\" ");
        q.append("OR all:\"goose\" OR all:\"duck\" OR all:\"laying hen\" ");
        q.append("OR all:\"poultry farming\" OR all:\"poultry monitoring\" ");
        q.append("OR all:\"poultry disease\" OR all:\"egg production\" ");
        q.append("OR all:\"poultry behavior\" OR all:\"smart poultry\" ");
        q.append("OR all:\"avian\" OR all:\"flock management\")");
        String encoded = URLEncoder.encode(q.toString(), StandardCharsets.UTF_8);
        String url = "https://export.arxiv.org/api/query?search_query=" + encoded
                + "&start=0&max_results=" + properties.getArxivMaxResults()
                + "&sortBy=submittedDate&sortOrder=descending";
        String body = httpGet(url);
        list.addAll(parseArxivAtom(body));

        // 写入缓存
        saveArxivCache(list);
        return list;
    }

    private List<ResearchFeedItemDto> fetchGithub(Instant weekStart) {
        List<ResearchFeedItemDto> list = new ArrayList<>();
        String day = DateTimeFormatter.ISO_LOCAL_DATE.withZone(ZoneOffset.UTC).format(weekStart);
        String q = "poultry OR broiler OR chicken OR smart+farming OR livestock+monitoring pushed:>" + day;
        String urlStr = "https://api.github.com/search/repositories?q="
                + URLEncoder.encode(q, StandardCharsets.UTF_8)
                + "&sort=updated&order=desc&per_page=" + properties.getGithubPerPage();

        HttpRequest.Builder rb = HttpRequest.newBuilder()
                .uri(URI.create(urlStr))
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "KnowOpsAgent/1.0")
                .timeout(Duration.ofMillis(properties.getReadTimeoutMs()));
        String tok = properties.getGithubToken();
        if (tok != null && !tok.isBlank()) {
            rb.header("Authorization", "token " + tok.trim());
        }
        try {
            HttpResponse<String> resp = httpClient.send(rb.GET().build(), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) {
                logger.warn("GitHub Search HTTP {}, body: {}", resp.statusCode(),
                        resp.body() != null && resp.body().length() > 500 ? resp.body().substring(0, 500) : resp.body());
                return list;
            }
            JsonNode root = objectMapper.readTree(resp.body());
            JsonNode items = root.path("items");
            if (!items.isArray()) return list;
            for (JsonNode it : items) {
                String htmlUrl = it.path("html_url").asText("");
                String fullName = it.path("full_name").asText("");
                String desc = it.path("description").asText("");
                String pushed = it.path("pushed_at").asText("");
                if (htmlUrl.isBlank()) continue;
                ResearchFeedItemDto dto = new ResearchFeedItemDto();
                dto.setSource("GitHub");
                dto.setTitle(fullName.isBlank() ? htmlUrl : fullName);
                dto.setUrl(htmlUrl);
                dto.setSummary(trimSummary(desc, 280));
                try {
                    dto.setPublishedAt(Instant.parse(pushed).toString());
                } catch (Exception ignored) {
                    dto.setPublishedAt(null);
                }
                list.add(dto);
            }
        } catch (Exception e) {
            logger.warn("GitHub fetch failed: {}", e.getMessage());
        }
        return list;
    }

    // ==================== parse ====================

    private static final String ARXIV_PDF_KEY_PREFIX = "arxiv-pdf:";

    private List<ResearchFeedItemDto> parseArxivAtom(String xml) throws Exception {
        List<ResearchFeedItemDto> out = new ArrayList<>();
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        Document doc = f.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        NodeList entries = doc.getElementsByTagNameNS(ATOM_NS, "entry");
        for (int i = 0; i < entries.getLength(); i++) {
            Node n = entries.item(i);
            if (!(n instanceof Element el)) continue;
            String id = textChild(el, "id");
            String title = collapseWs(textChild(el, "title"));
            String summary = collapseWs(textChild(el, "summary"));
            String published = textChild(el, "published");
            if (id == null || id.isBlank()) continue;
            String absUrl = id.replace("http://arxiv.org/abs/", "https://arxiv.org/abs/");
            String pdfUrl = derivePdfUrl(absUrl);
            ResearchFeedItemDto dto = new ResearchFeedItemDto();
            dto.setSource("arXiv");
            dto.setTitle(title != null && !title.isEmpty() ? title : absUrl);
            dto.setUrl(absUrl);
            dto.setPdfUrl(pdfUrl);
            dto.setSummary(trimSummary(summary, 320));
            dto.setPublishedAt(published != null && !published.isBlank() ? Instant.parse(published).toString() : null);
            out.add(dto);

            // 存储 PDF URL 到 Redis
            storeArxivPdfUrl(absUrl, pdfUrl);
        }
        return out;
    }

    private String derivePdfUrl(String absUrl) {
        // https://arxiv.org/abs/2401.12345 -> https://arxiv.org/pdf/2401.12345.pdf
        return absUrl.replace("/abs/", "/pdf/") + ".pdf";
    }

    private void storeArxivPdfUrl(String absUrl, String pdfUrl) {
        try {
            String arxivId = extractArxivId(absUrl);
            if (arxivId != null) {
                redisTemplate.opsForValue().set(ARXIV_PDF_KEY_PREFIX + arxivId, pdfUrl,
                        30, TimeUnit.DAYS);
            }
        } catch (Exception e) {
            logger.debug("Failed to store arxiv PDF URL in Redis: {}", e.getMessage());
        }
    }

    public String getArxivPdfUrl(String absUrl) {
        String arxivId = extractArxivId(absUrl);
        if (arxivId == null) return null;
        String cached = redisTemplate.opsForValue().get(ARXIV_PDF_KEY_PREFIX + arxivId);
        if (cached != null) return cached;
        return derivePdfUrl(absUrl);
    }

    private String extractArxivId(String absUrl) {
        if (absUrl == null) return null;
        // https://arxiv.org/abs/2401.12345v2 -> 2401.12345v2
        int idx = absUrl.lastIndexOf("/abs/");
        if (idx < 0) return null;
        return absUrl.substring(idx + 5);
    }

    // ==================== filter ====================

    private List<ResearchFeedItemDto> dedupeAndFilter(List<ResearchFeedItemDto> raw, Instant weekStart, Instant weekEnd) {
        Set<String> seen = new LinkedHashSet<>();
        List<ResearchFeedItemDto> out = new ArrayList<>();
        for (ResearchFeedItemDto it : raw) {
            if (it.getUrl() == null || it.getUrl().isBlank()) continue;
            if (!seen.add(it.getUrl())) continue;
            Instant pub = parseInstantLenient(it.getPublishedAt());
            if (pub != null && (pub.isBefore(weekStart) || pub.isAfter(weekEnd))) continue;
            if (!matchesKeywords(it)) continue;
            out.add(it);
        }
        out.sort(Comparator.comparing(ResearchFeedItemDto::getPublishedAt, Comparator.nullsLast(Comparator.reverseOrder())));
        return out;
    }

    private boolean matchesKeywords(ResearchFeedItemDto it) {
        String blob = ((it.getTitle() != null ? it.getTitle() : "") + " "
                + (it.getSummary() != null ? it.getSummary() : "")).toLowerCase(Locale.ROOT);
        return blob.contains("livestock") || blob.contains("aquaculture")
                || blob.contains("poultry") || blob.contains("farming")
                || blob.contains("husbandry") || blob.contains("fish")
                || blob.contains("feeding") || blob.contains("养殖")
                || blob.contains("畜牧") || blob.contains("水产")
                || blob.contains("禽") || blob.contains("iot")
                || blob.contains("chicken") || blob.contains("broiler")
                || blob.contains("duck") || blob.contains("goose")
                || blob.contains("avian") || blob.contains("flock")
                || blob.contains("laying hen") || blob.contains("egg production");
    }

    // ==================== batch ====================

    private List<ResearchFeedItemDto> takeBatch(SessionData session, int n) {
        if (session.getPool() == null) {
            session.setPool(List.of());
        }
        if (session.getServedUrls() == null) {
            session.setServedUrls(new LinkedHashSet<>());
        }
        List<ResearchFeedItemDto> candidates = session.getPool().stream()
                .filter(it -> !session.getServedUrls().contains(it.getUrl()))
                .collect(Collectors.toList());
        Collections.shuffle(candidates, ThreadLocalRandom.current());
        List<ResearchFeedItemDto> out = new ArrayList<>();
        for (ResearchFeedItemDto it : candidates) {
            if (out.size() >= n) break;
            session.getServedUrls().add(it.getUrl());
            out.add(it);
        }
        return out;
    }

    private Map<String, Object> buildResponse(String sessionId, SessionData session, List<ResearchFeedItemDto> batch, boolean cached) {
        int remaining = (int) session.getPool().stream()
                .filter(it -> !session.getServedUrls().contains(it.getUrl())).count();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("ok", true);
        response.put("sessionId", sessionId);
        response.put("items", batch);
        response.put("hasMore", remaining > 0);
        response.put("remaining", remaining);
        response.put("weekStart", session.getWeekStart());
        response.put("weekEnd", session.getWeekEnd());
        response.put("cached", cached);
        return response;
    }

    // ==================== util ====================

    private static final int MAX_RETRIES = 3;
    private static final long INITIAL_BACKOFF_MS = 5000;

    private String httpGet(String url) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("User-Agent", "KnowOpsAgent/1.0")
                .timeout(Duration.ofMillis(properties.getReadTimeoutMs()))
                .GET().build();

        Exception lastException = null;
        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            if (attempt > 0) {
                long backoff = INITIAL_BACKOFF_MS * (1L << (attempt - 1));
                logger.info("arXiv 请求重试，{}ms 后第 {} 次重试", backoff, attempt);
                Thread.sleep(backoff);
            }
            try {
                HttpResponse<String> resp = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() == 200) {
                    return resp.body();
                }
                if (resp.statusCode() == 429 || resp.statusCode() >= 500) {
                    lastException = new RuntimeException("HTTP " + resp.statusCode());
                } else {
                    throw new RuntimeException("HTTP " + resp.statusCode());
                }
            } catch (java.net.http.HttpTimeoutException e) {
                lastException = e;
                logger.warn("arXiv 请求超时 (attempt {}): {}", attempt + 1, e.getMessage());
            }
        }
        throw lastException != null ? lastException : new RuntimeException("httpGet failed");
    }

    private Instant parseInstantLenient(String iso) {
        if (iso == null || iso.isBlank()) return null;
        try {
            return Instant.parse(iso);
        } catch (Exception e) {
            try { return ZonedDateTime.parse(iso).toInstant(); } catch (Exception e2) { return null; }
        }
    }

    private static String textChild(Element entry, String local) {
        NodeList nl = entry.getElementsByTagNameNS(ATOM_NS, local);
        if (nl.getLength() == 0) return "";
        return nl.item(0).getTextContent();
    }

    private static String collapseWs(String s) {
        if (s == null) return "";
        return WS.matcher(s.trim()).replaceAll(" ");
    }

    private static String trimSummary(String s, int max) {
        if (s == null) return "";
        String t = collapseWs(s);
        return t.length() <= max ? t : t.substring(0, max) + "...";
    }

    // ==================== session data ====================

    @lombok.Getter
    @lombok.Setter
    public static class SessionData {
        private List<ResearchFeedItemDto> pool;
        private Set<String> servedUrls;
        private String weekStart;
        private String weekEnd;
    }

    @lombok.Getter
    @lombok.Setter
    public static class CachedFeedData {
        private List<ResearchFeedItemDto> pool;
        private String weekStart;
        private String weekEnd;
    }
}
