package org.yun.service;

import org.yun.dto.AcademicSearchResultDto;
import org.yun.service.academic.AcademicSearchProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class AcademicSearchService {

    private static final Logger logger = LoggerFactory.getLogger(AcademicSearchService.class);
    private static final String ATOM_NS = "http://www.w3.org/2005/Atom";
    private static final Pattern WS = Pattern.compile("\\s+");
    private static final int DEFAULT_DEMO_LIMIT = 8;
    private static final int MAX_DEMO_LIMIT = 8;
    private static final int DEFAULT_YEAR_WINDOW = 5;

    @Value("${academic-search.arxiv.max-results:20}")
    private int arxivMaxResults = 20;

    @Value("${academic-search.connect-timeout-ms:10000}")
    private int connectTimeoutMs = 10000;

    @Value("${academic-search.read-timeout-ms:20000}")
    private int readTimeoutMs = 20000;

    private HttpClient httpClient;
    private final List<AcademicSearchProvider> providers;

    public AcademicSearchService() {
        this.providers = Collections.emptyList();
    }

    AcademicSearchService(Object ignored1, Object ignored2, Object ignored3) {
        this.providers = Collections.emptyList();
    }

    @Autowired
    public AcademicSearchService(List<AcademicSearchProvider> providers) {
        this.providers = providers == null ? Collections.emptyList() : providers;
    }

    public List<AcademicSearchResultDto> search(String query, int limit) {
        String normalized = query == null ? "" : query.trim();
        if (normalized.isBlank()) {
            return List.of();
        }

        int requestedLimit = normalizeLimit(limit);
        if (providers.isEmpty()) {
            return shapeResults(searchArxiv(normalized, requestedLimit), normalized, requestedLimit);
        }
        List<AcademicSearchResultDto> all = new ArrayList<>();
        for (AcademicSearchProvider provider : providers) {
            if (provider == null) {
                continue;
            }
            try {
                List<AcademicSearchResultDto> results = provider.search(normalized, requestedLimit);
                if (results != null && !results.isEmpty()) {
                    all.addAll(results);
                }
            } catch (Exception e) {
                logger.warn("Academic search provider {} failed: {}",
                        provider.getClass().getName(), e.getMessage());
            }
        }
        return shapeResults(all, normalized, requestedLimit);
    }

    public List<AcademicSearchResultDto> searchArxiv(String query, int limit) {
        String normalized = query == null ? "" : query.trim();
        if (normalized.isBlank()) {
            return List.of();
        }

        int requestedLimit = normalizeLimit(limit);
        int fetchLimit = Math.min(Math.max(arxivMaxResults, requestedLimit), 20);
        try {
            String url = "https://export.arxiv.org/api/query?search_query="
                    + URLEncoder.encode(buildArxivQuery(normalized), StandardCharsets.UTF_8)
                    + "&start=0&max_results=" + fetchLimit
                    + "&sortBy=submittedDate&sortOrder=descending";
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("User-Agent", "KnowOpsAgent/1.0")
                    .timeout(Duration.ofMillis(readTimeoutMs))
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient().send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                logger.warn("arXiv search failed: status={}", response.statusCode());
                return List.of();
            }
            return shapeResults(parseArxivAtomEntries(response.body()), normalized, requestedLimit);
        } catch (Exception e) {
            logger.warn("arXiv search error: {}", e.getMessage());
            return List.of();
        }
    }

    public List<AcademicSearchResultDto> parseArxivAtom(String xml) {
        return shapeResults(parseArxivAtomEntries(xml), "", DEFAULT_DEMO_LIMIT);
    }

    private List<AcademicSearchResultDto> parseArxivAtomEntries(String xml) {
        try {
            List<AcademicSearchResultDto> out = new ArrayList<>();
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            hardenXmlFactory(factory);
            Document doc = factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            NodeList entries = doc.getElementsByTagNameNS(ATOM_NS, "entry");
            for (int i = 0; i < entries.getLength(); i++) {
                Node node = entries.item(i);
                if (!(node instanceof Element entry)) {
                    continue;
                }
                String id = textChild(entry, "id");
                if (id.isBlank()) {
                    continue;
                }
                String absUrl = id.replace("http://arxiv.org/abs/", "https://arxiv.org/abs/");
                AcademicSearchResultDto dto = new AcademicSearchResultDto();
                dto.setSource("arXiv");
                dto.setTitle(collapseWs(textChild(entry, "title")));
                dto.setUrl(absUrl);
                dto.setPdfUrl(absUrl.replace("/abs/", "/pdf/") + ".pdf");
                dto.setSummary(collapseWs(textChild(entry, "summary")));
                dto.setPublishedAt(textChild(entry, "published"));
                dto.setUpdatedAt(textChild(entry, "updated"));
                dto.setArxivId(extractArxivId(absUrl));
                dto.setAuthors(textChildren(entry, "author", "name"));
                dto.setCategories(categoryTerms(entry));
                out.add(dto);
            }
            return out;
        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to parse arXiv response", e);
        }
    }

    public List<AcademicSearchResultDto> shapeResults(List<AcademicSearchResultDto> input, String query, int limit) {
        if (input == null || input.isEmpty()) {
            return List.of();
        }

        int requestedLimit = normalizeLimit(limit);
        LocalDate cutoff = LocalDate.now(ZoneOffset.UTC).minusYears(DEFAULT_YEAR_WINDOW);
        Set<String> dedupeKeys = new HashSet<>();
        List<AcademicSearchResultDto> shaped = new ArrayList<>();

        for (AcademicSearchResultDto dto : input) {
            if (dto == null) {
                continue;
            }
            LocalDate date = resultDate(dto);
            if (!LocalDate.MIN.equals(date) && date.isBefore(cutoff)) continue;

            String dedupeKey = dedupeKey(dto);
            if (!dedupeKey.isBlank() && dedupeKeys.contains(dedupeKey)) {
                continue;
            }
            if (!dedupeKey.isBlank()) {
                dedupeKeys.add(dedupeKey);
            }
            shaped.add(dto);
        }

        shaped.sort(Comparator
                .comparingInt((AcademicSearchResultDto result) -> relevanceScore(result, query)).reversed()
                .thenComparing((AcademicSearchResultDto result) -> resultDate(result),
                        Comparator.reverseOrder())
                .thenComparingInt(AcademicSearchService::sourcePriority));

        if (shaped.size() <= requestedLimit) {
            return shaped;
        }
        return new ArrayList<>(shaped.subList(0, requestedLimit));
    }

    private String buildArxivQuery(String query) {
        String lowered = query.toLowerCase(Locale.ROOT);
        String keywordQuery = buildKeywordQuery(query);
        if (lowered.contains("poultry") || lowered.contains("livestock") || lowered.contains("aquaculture")
                || lowered.contains("smart farming") || lowered.contains("animal")) {
            return "(cat:cs.AI OR cat:cs.CV OR cat:cs.SY OR cat:cs.RO) AND (" + keywordQuery + ")";
        }
        return keywordQuery;
    }

    private static String buildKeywordQuery(String query) {
        String normalized = collapseWs(query);
        if (normalized.isBlank()) {
            return "";
        }

        List<String> terms = new ArrayList<>();
        String lowered = normalized.toLowerCase(Locale.ROOT);
        addIfPresent(terms, lowered, "smart farming");
        addIfPresent(terms, lowered, "precision livestock");
        addIfPresent(terms, lowered, "computer vision");
        addIfPresent(terms, lowered, "deep learning");
        addIfPresent(terms, lowered, "behavior recognition");
        addIfPresent(terms, lowered, "animal behavior");
        addIfPresent(terms, lowered, "livestock");
        addIfPresent(terms, lowered, "poultry");
        addIfPresent(terms, lowered, "aquaculture");
        addIfPresent(terms, lowered, "cattle");
        addIfPresent(terms, lowered, "pig");
        addIfPresent(terms, lowered, "fish");
        addIfPresent(terms, lowered, "monitoring");

        if (terms.isEmpty()) {
            String[] tokens = lowered.split("[^\\p{IsAlphabetic}\\p{IsDigit}]+");
            if (tokens.length <= 3) {
                terms.add(normalized);
            } else {
                for (String token : tokens) {
                    if (token.length() >= 4) {
                        terms.add(token);
                    }
                    if (terms.size() >= 8) {
                        break;
                    }
                }
            }
        }

        if (terms.isEmpty()) {
            terms.add(normalized);
        }
        return terms.stream()
                .distinct()
                .map(term -> "all:\"" + term.replace("\"", "") + "\"")
                .reduce((left, right) -> left + " OR " + right)
                .orElse("all:\"" + normalized.replace("\"", "") + "\"");
    }

    private static void addIfPresent(List<String> terms, String haystack, String term) {
        if (haystack.contains(term)) {
            terms.add(term);
        }
    }

    private static int normalizeLimit(int limit) {
        int requested = limit > 0 ? limit : DEFAULT_DEMO_LIMIT;
        return Math.max(1, Math.min(requested, MAX_DEMO_LIMIT));
    }

    private static LocalDate parsePublishedDate(String publishedAt) {
        if (publishedAt == null || publishedAt.isBlank()) {
            return null;
        }
        String trimmed = publishedAt.trim();
        try {
            return Instant.parse(trimmed).atZone(ZoneOffset.UTC).toLocalDate();
        } catch (Exception ignored) {
            try {
                return LocalDate.parse(trimmed);
            } catch (Exception ignoredAgain) {
                return null;
            }
        }
    }

    private static LocalDate resultDate(AcademicSearchResultDto dto) {
        LocalDate published = parsePublishedDate(dto.getPublishedAt());
        if (published != null) {
            return published;
        }
        if (dto.getYear() != null) {
            try {
                return LocalDate.of(dto.getYear(), 1, 1);
            } catch (Exception ignored) {
                return LocalDate.MIN;
            }
        }
        return LocalDate.MIN;
    }

    private static int sourcePriority(AcademicSearchResultDto dto) {
        String source = normalizeKey(dto.getSource());
        if ("arxiv".equals(source)) {
            return 0;
        }
        if ("openalex".equals(source)) {
            return 1;
        }
        return 50;
    }

    private static int relevanceScore(AcademicSearchResultDto dto, String query) {
        if (dto == null || query == null || query.isBlank()) {
            return 0;
        }
        String searchable = String.join(" ",
                nullToEmpty(dto.getTitle()),
                nullToEmpty(dto.getSummary()),
                nullToEmpty(dto.getVenue()),
                String.join(" ", dto.getConcepts() == null ? List.of() : dto.getConcepts()),
                String.join(" ", dto.getCategories() == null ? List.of() : dto.getCategories()))
                .toLowerCase(Locale.ROOT);
        Set<String> tokens = new LinkedHashSet<>();
        for (String token : query.toLowerCase(Locale.ROOT).split("[^\\p{IsAlphabetic}\\p{IsDigit}]+")) {
            if (token.length() >= 3) {
                tokens.add(token);
            }
        }

        int score = 0;
        for (String token : tokens) {
            if (searchable.contains(token)) {
                score++;
            }
        }
        return score;
    }

    private static String normalizeKey(String value) {
        return collapseWs(value).toLowerCase(Locale.ROOT);
    }

    private static String normalizeDoi(String value) {
        String normalized = normalizeKey(value);
        if (normalized.startsWith("https://doi.org/")) {
            return normalized.substring("https://doi.org/".length());
        }
        if (normalized.startsWith("http://doi.org/")) {
            return normalized.substring("http://doi.org/".length());
        }
        if (normalized.startsWith("doi:")) {
            return normalized.substring("doi:".length()).trim();
        }
        return normalized;
    }

    private static String dedupeKey(AcademicSearchResultDto dto) {
        String doi = normalizeDoi(dto.getDoi());
        if (!doi.isBlank()) {
            return "doi:" + doi;
        }
        String arxivId = normalizeKey(dto.getArxivId());
        if (!arxivId.isBlank()) {
            return "arxiv:" + arxivId;
        }
        String title = normalizeKey(dto.getTitle());
        if (!title.isBlank()) {
            return "title:" + title;
        }
        String url = normalizeKey(dto.getUrl());
        if (!url.isBlank()) {
            return "url:" + url;
        }
        return "";
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private HttpClient httpClient() {
        if (httpClient == null) {
            httpClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                    .build();
        }
        return httpClient;
    }

    private static void hardenXmlFactory(DocumentBuilderFactory factory) {
        setXmlFeature(factory, "http://apache.org/xml/features/disallow-doctype-decl", true);
        setXmlFeature(factory, "http://xml.org/sax/features/external-general-entities", false);
        setXmlFeature(factory, "http://xml.org/sax/features/external-parameter-entities", false);
        setXmlFeature(factory, "http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        setXIncludeAware(factory, false);
        setExpandEntityReferences(factory, false);
    }

    private static void setXmlFeature(DocumentBuilderFactory factory, String feature, boolean enabled) {
        try {
            factory.setFeature(feature, enabled);
        } catch (ParserConfigurationException e) {
            logger.debug("XML parser feature unsupported: {}", feature, e);
        }
    }

    private static void setXIncludeAware(DocumentBuilderFactory factory, boolean enabled) {
        try {
            factory.setXIncludeAware(enabled);
        } catch (UnsupportedOperationException e) {
            logger.debug("XML parser XInclude setting unsupported", e);
        }
    }

    private static void setExpandEntityReferences(DocumentBuilderFactory factory, boolean enabled) {
        try {
            factory.setExpandEntityReferences(enabled);
        } catch (UnsupportedOperationException e) {
            logger.debug("XML parser entity reference expansion setting unsupported", e);
        }
    }

    private static String textChild(Element entry, String localName) {
        NodeList nodes = entry.getElementsByTagNameNS(ATOM_NS, localName);
        if (nodes.getLength() == 0 || nodes.item(0) == null) {
            return "";
        }
        return nodes.item(0).getTextContent();
    }

    private static List<String> textChildren(Element entry, String parentLocalName, String childLocalName) {
        List<String> values = new ArrayList<>();
        NodeList parents = entry.getElementsByTagNameNS(ATOM_NS, parentLocalName);
        for (int i = 0; i < parents.getLength(); i++) {
            Node parentNode = parents.item(i);
            if (!(parentNode instanceof Element parent)) {
                continue;
            }
            NodeList children = parent.getElementsByTagNameNS(ATOM_NS, childLocalName);
            for (int j = 0; j < children.getLength(); j++) {
                Node childNode = children.item(j);
                if (childNode == null) {
                    continue;
                }
                String value = collapseWs(childNode.getTextContent());
                if (!value.isBlank()) {
                    values.add(value);
                }
            }
        }
        return values;
    }

    private static List<String> categoryTerms(Element entry) {
        Set<String> terms = new LinkedHashSet<>();
        NodeList categories = entry.getElementsByTagNameNS(ATOM_NS, "category");
        for (int i = 0; i < categories.getLength(); i++) {
            Node node = categories.item(i);
            if (!(node instanceof Element category)) {
                continue;
            }
            String term = collapseWs(category.getAttribute("term"));
            if (!term.isBlank()) {
                terms.add(term);
            }
        }
        return new ArrayList<>(terms);
    }

    private static String extractArxivId(String absUrl) {
        if (absUrl == null || absUrl.isBlank()) {
            return "";
        }
        int slash = absUrl.lastIndexOf('/');
        if (slash < 0 || slash == absUrl.length() - 1) {
            return absUrl;
        }
        return absUrl.substring(slash + 1);
    }

    private static String collapseWs(String value) {
        if (value == null) {
            return "";
        }
        return WS.matcher(value.trim()).replaceAll(" ");
    }
}
