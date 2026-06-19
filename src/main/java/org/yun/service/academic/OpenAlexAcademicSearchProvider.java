package org.yun.service.academic;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.yun.dto.AcademicSearchResultDto;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

@Component
@Order(1)
public class OpenAlexAcademicSearchProvider implements AcademicSearchProvider {

    private static final Logger logger = LoggerFactory.getLogger(OpenAlexAcademicSearchProvider.class);
    private static final Pattern WS = Pattern.compile("\\s+");
    private static final String SOURCE = "OpenAlex";

    @Value("${academic-search.openalex.enabled:true}")
    private boolean enabled = true;

    @Value("${academic-search.openalex.api-key:}")
    private String apiKey = "";

    @Value("${academic-search.openalex.base-url:https://api.openalex.org}")
    private String baseUrl = "https://api.openalex.org";

    @Value("${academic-search.openalex.max-results:20}")
    private int maxResults = 20;

    @Value("${academic-search.read-timeout-ms:20000}")
    private int readTimeoutMs = 20000;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpClient httpClient;
    private boolean missingApiKeyWarned;

    @Override
    public String source() {
        return SOURCE;
    }

    @Override
    public List<AcademicSearchResultDto> search(String query, int limit) {
        String normalizedQuery = collapseWs(query);
        if (!enabled || normalizedQuery.isBlank()) {
            return List.of();
        }
        if (apiKey == null || apiKey.isBlank()) {
            warnMissingApiKeyOnce();
            return List.of();
        }

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(buildWorksUrl(normalizedQuery)))
                    .header("User-Agent", "KnowOpsAgent/1.0")
                    .timeout(Duration.ofMillis(readTimeoutMs))
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient().send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                logger.warn("OpenAlex search failed: status={}", response.statusCode());
                return List.of();
            }
            return parseResults(response.body());
        } catch (Exception e) {
            logger.warn("OpenAlex search error: {}", e.getMessage());
            return List.of();
        }
    }

    private List<AcademicSearchResultDto> parseResults(String body) throws Exception {
        JsonNode results = objectMapper.readTree(body).path("results");
        if (!results.isArray()) {
            return List.of();
        }

        List<AcademicSearchResultDto> out = new ArrayList<>();
        for (JsonNode work : results) {
            AcademicSearchResultDto dto = mapWork(work);
            if (dto != null) {
                out.add(dto);
            }
        }
        return out;
    }

    private AcademicSearchResultDto mapWork(JsonNode work) {
        String title = collapseWs(text(work, "display_name"));
        if (title.isBlank()) {
            return null;
        }

        String id = text(work, "id");
        String doi = normalizeDoi(text(work, "doi"));
        JsonNode primaryLocation = work.path("primary_location");
        String landingPageUrl = text(primaryLocation, "landing_page_url");
        String pdfUrl = openAccessPdfUrl(work);

        AcademicSearchResultDto dto = new AcademicSearchResultDto();
        dto.setSource(SOURCE);
        dto.setSourceId(blankToNull(id));
        dto.setDoi(blankToNull(doi));
        dto.setTitle(title);
        dto.setUrl(firstNonBlank(landingPageUrl, doiUrl(doi), id));
        dto.setPdfUrl(blankToNull(pdfUrl));
        dto.setPublishedAt(blankToNull(text(work, "publication_date")));
        dto.setYear(integer(work, "publication_year"));
        dto.setCitationCount(integer(work, "cited_by_count"));
        dto.setVenue(blankToNull(text(primaryLocation.path("source"), "display_name")));
        dto.setAuthors(authorNames(work.path("authorships")));
        dto.setConcepts(conceptNames(work.path("concepts")));
        dto.setSummary(blankToNull(reconstructAbstract(work.path("abstract_inverted_index"))));
        return dto;
    }

    private static String openAccessPdfUrl(JsonNode work) {
        String bestOpenAccessPdf = openAccessPdfUrlFromLocation(work.path("best_oa_location"));
        if (!bestOpenAccessPdf.isBlank()) {
            return bestOpenAccessPdf;
        }

        String primaryOpenAccessPdf = openAccessPdfUrlFromLocation(work.path("primary_location"));
        if (!primaryOpenAccessPdf.isBlank()) {
            return primaryOpenAccessPdf;
        }

        JsonNode locations = work.path("locations");
        if (locations.isArray()) {
            for (JsonNode location : locations) {
                String pdfUrl = openAccessPdfUrlFromLocation(location);
                if (!pdfUrl.isBlank()) {
                    return pdfUrl;
                }
            }
        }
        return "";
    }

    private static String openAccessPdfUrlFromLocation(JsonNode location) {
        if (!location.path("is_oa").asBoolean(false)) {
            return "";
        }
        String pdfUrl = text(location, "pdf_url");
        if (!isHttpUrl(pdfUrl)) {
            return "";
        }
        return pdfUrl;
    }

    private static boolean isHttpUrl(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        String normalized = value.toLowerCase(Locale.ROOT);
        return normalized.startsWith("https://") || normalized.startsWith("http://");
    }

    private String buildWorksUrl(String query) {
        String root = baseUrl == null || baseUrl.isBlank() ? "https://api.openalex.org" : baseUrl.trim();
        while (root.endsWith("/")) {
            root = root.substring(0, root.length() - 1);
        }
        int perPage = Math.max(1, Math.min(maxResults, 20));
        return root + "/works?search=" + encode(query)
                + "&per_page=" + perPage
                + "&api_key=" + encode(apiKey);
    }

    private void warnMissingApiKeyOnce() {
        if (!missingApiKeyWarned) {
            logger.warn("OpenAlex search is enabled but academic-search.openalex.api-key is blank");
            missingApiKeyWarned = true;
        }
    }

    private HttpClient httpClient() {
        if (httpClient == null) {
            httpClient = HttpClient.newHttpClient();
        }
        return httpClient;
    }

    private static List<String> authorNames(JsonNode authorships) {
        if (!authorships.isArray()) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        for (JsonNode authorship : authorships) {
            String name = collapseWs(text(authorship.path("author"), "display_name"));
            if (!name.isBlank()) {
                names.add(name);
            }
        }
        return names;
    }

    private static List<String> conceptNames(JsonNode concepts) {
        if (!concepts.isArray()) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        for (JsonNode concept : concepts) {
            String name = collapseWs(text(concept, "display_name"));
            if (!name.isBlank()) {
                names.add(name);
            }
            if (names.size() >= 8) {
                break;
            }
        }
        return names;
    }

    private static String reconstructAbstract(JsonNode invertedIndex) {
        if (!invertedIndex.isObject()) {
            return "";
        }
        Map<Integer, String> byPosition = new TreeMap<>();
        Iterator<Map.Entry<String, JsonNode>> fields = invertedIndex.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            if (!field.getValue().isArray()) {
                continue;
            }
            for (JsonNode position : field.getValue()) {
                if (position.canConvertToInt()) {
                    byPosition.put(position.asInt(), field.getKey());
                }
            }
        }
        return String.join(" ", byPosition.values());
    }

    private static String normalizeDoi(String doi) {
        String normalized = collapseWs(doi).toLowerCase(Locale.ROOT);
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

    private static String doiUrl(String doi) {
        if (doi == null || doi.isBlank()) {
            return "";
        }
        return "https://doi.org/" + doi;
    }

    private static Integer integer(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.canConvertToInt() ? value.asInt() : null;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() ? value.asText() : "";
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String collapseWs(String value) {
        if (value == null) {
            return "";
        }
        return WS.matcher(value.trim()).replaceAll(" ");
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
