# Academic Search v1.2 OpenAlex Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add optional OpenAlex metadata search to the existing Skills-based academic search flow, aggregate it with arXiv, and return one de-duplicated abstract-level paper list.

**Architecture:** Keep the main chat path unchanged: `ReactAgent -> SkillsAgentHook -> academic-search skill -> searchAcademicPapers -> AcademicSearchService`. Add an `OpenAlexAcademicSearchProvider` behind the existing `AcademicSearchProvider` interface, then make `AcademicSearchService.search()` aggregate provider results instead of returning the first non-empty provider result. OpenAlex is enabled only when configured with an API key; missing key or provider failure falls back to arXiv.

**Tech Stack:** Java 21, Spring Boot 3.2, Spring AI Alibaba Agent Framework, JDK `HttpClient`, Jackson `ObjectMapper`, JUnit 5, Mockito.

---

## Repository Instruction Note

`AGENTS.md` currently says not to run `mvn test`. This conflicts with the existing `src/test` tree and this plan's TDD-oriented test additions.

Default verification for this plan is:

```bash
mvn -DskipTests compile
```

Expected: `BUILD SUCCESS`.

Optional targeted test command, only after the repository instruction is corrected or the user explicitly allows test execution:

```bash
mvn "-Dtest=OpenAlexAcademicSearchProviderTest,AcademicSearchServiceTest,AcademicSearchSkillWiringTest" test
```

Expected: `BUILD SUCCESS`.

---

## File Structure

- Modify: `src/main/java/org/yun/dto/AcademicSearchResultDto.java`
  - Adds OpenAlex-compatible metadata: DOI, year, venue, source ID, citation count, concepts.
- Create: `src/main/java/org/yun/service/academic/OpenAlexAcademicSearchProvider.java`
  - Owns OpenAlex configuration, request building, response parsing, and provider-local failure fallback.
- Modify: `src/main/java/org/yun/service/AcademicSearchService.java`
  - Aggregates providers, falls back to built-in arXiv, de-duplicates by DOI/arXiv ID/title, ranks by relevance/date/source.
- Modify: `src/main/resources/application.example.yml`
  - Adds `academic-search.openalex` example configuration.
- Modify: `src/main/resources/skills/academic-search/SKILL.md`
  - Updates user-facing skill contract from arXiv-only wording to configured-source wording.
- Modify: `src/test/java/org/yun/service/AcademicSearchServiceTest.java`
  - Adds aggregation, DOI de-duplication, year fallback, concepts relevance, and provider failure tests.
- Create: `src/test/java/org/yun/service/academic/OpenAlexAcademicSearchProviderTest.java`
  - Tests OpenAlex skip, failure fallback, request shape, and JSON mapping.
- Modify: `src/test/java/org/yun/service/AcademicSearchSkillWiringTest.java`
  - Locks multi-source v1.2 skill wording.

---

## Task 1: DTO Metadata Fields

**Files:**
- Modify: `src/main/java/org/yun/dto/AcademicSearchResultDto.java`
- Modify: `src/test/java/org/yun/service/AcademicSearchServiceTest.java`

- [ ] **Step 1: Add failing DTO metadata assertion test**

Append this test method to `AcademicSearchServiceTest`:

```java
@Test
void academicResultDtoCarriesOpenAlexMetadata() {
    AcademicSearchResultDto dto = new AcademicSearchResultDto();

    dto.setDoi("10.1145/example");
    dto.setYear(2026);
    dto.setVenue("OpenAlex Test Venue");
    dto.setSourceId("https://openalex.org/W123");
    dto.setCitationCount(42);
    dto.setConcepts(List.of("Computer vision", "Precision livestock farming"));

    assertEquals("10.1145/example", dto.getDoi());
    assertEquals(2026, dto.getYear());
    assertEquals("OpenAlex Test Venue", dto.getVenue());
    assertEquals("https://openalex.org/W123", dto.getSourceId());
    assertEquals(42, dto.getCitationCount());
    assertEquals(List.of("Computer vision", "Precision livestock farming"), dto.getConcepts());
}
```

- [ ] **Step 2: Do not run tests yet under current repository instruction**

Do not run `mvn test` while `AGENTS.md` still says not to run it.

Use compile-only after implementation:

```bash
mvn -DskipTests compile
```

Expected before Step 3: compilation fails if the new test is compiled, because DTO accessors do not exist yet.

- [ ] **Step 3: Add DTO fields**

In `AcademicSearchResultDto`, add `java.util.List` is already imported. Add these fields after `categories`:

```java
    private String doi;
    private Integer year;
    private String venue;
    private String sourceId;
    private Integer citationCount;
    private List<String> concepts;
```

- [ ] **Step 4: Compile**

Run:

```bash
mvn -DskipTests compile
```

Expected: `BUILD SUCCESS`.

- [ ] **Step 5: Commit**

```bash
git add src/main/java/org/yun/dto/AcademicSearchResultDto.java src/test/java/org/yun/service/AcademicSearchServiceTest.java
git commit -m "feat: add academic search metadata fields"
```

---

## Task 2: OpenAlex Provider Tests

**Files:**
- Create: `src/test/java/org/yun/service/academic/OpenAlexAcademicSearchProviderTest.java`
- Create: `src/main/java/org/yun/service/academic/OpenAlexAcademicSearchProvider.java`

- [ ] **Step 1: Add provider test class**

Create `OpenAlexAcademicSearchProviderTest.java` with:

```java
package org.yun.service.academic;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.yun.dto.AcademicSearchResultDto;

import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentCaptor.forClass;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OpenAlexAcademicSearchProviderTest {

    @Test
    void skipsWhenEnabledButApiKeyBlank() throws Exception {
        HttpClient client = mock(HttpClient.class);
        OpenAlexAcademicSearchProvider provider = provider(client, true, "   ");

        List<AcademicSearchResultDto> results = provider.search("livestock behavior recognition", 8);

        assertTrue(results.isEmpty());
        verify(client, never()).send(any(), any());
    }

    @Test
    void skipsWhenDisabledEvenWithApiKey() throws Exception {
        HttpClient client = mock(HttpClient.class);
        OpenAlexAcademicSearchProvider provider = provider(client, false, "key-123");

        List<AcademicSearchResultDto> results = provider.search("livestock behavior recognition", 8);

        assertTrue(results.isEmpty());
        verify(client, never()).send(any(), any());
    }

    @Test
    void mapsOpenAlexWorksJsonToAcademicResults() throws Exception {
        HttpClient client = mockClient(200, """
                {
                  "results": [
                    {
                      "id": "https://openalex.org/W123",
                      "doi": "https://doi.org/10.1145/example",
                      "display_name": "Smart Livestock Behavior Recognition",
                      "publication_year": 2026,
                      "publication_date": "2026-04-10",
                      "cited_by_count": 17,
                      "primary_location": {
                        "landing_page_url": "https://example.org/paper",
                        "source": {
                          "display_name": "Journal of Smart Farming"
                        }
                      },
                      "authorships": [
                        {"author": {"display_name": "Alice Zhang"}},
                        {"author": {"display_name": "Bob Li"}}
                      ],
                      "concepts": [
                        {"display_name": "Computer vision"},
                        {"display_name": "Animal behavior"}
                      ],
                      "abstract_inverted_index": {
                        "This": [0],
                        "paper": [1],
                        "studies": [2],
                        "livestock": [3],
                        "behavior": [4]
                      }
                    }
                  ]
                }
                """);
        OpenAlexAcademicSearchProvider provider = provider(client, true, "key-123");

        List<AcademicSearchResultDto> results = provider.search("livestock behavior recognition", 8);

        assertEquals(1, results.size());
        AcademicSearchResultDto result = results.get(0);
        assertEquals("OpenAlex", result.getSource());
        assertEquals("https://openalex.org/W123", result.getSourceId());
        assertEquals("10.1145/example", result.getDoi());
        assertEquals("Smart Livestock Behavior Recognition", result.getTitle());
        assertEquals("https://example.org/paper", result.getUrl());
        assertEquals("2026-04-10", result.getPublishedAt());
        assertEquals(2026, result.getYear());
        assertEquals(17, result.getCitationCount());
        assertEquals("Journal of Smart Farming", result.getVenue());
        assertEquals(List.of("Alice Zhang", "Bob Li"), result.getAuthors());
        assertEquals(List.of("Computer vision", "Animal behavior"), result.getConcepts());
        assertEquals("This paper studies livestock behavior", result.getSummary());
    }

    @Test
    void sendsApiKeyAndQueryToOpenAlex() throws Exception {
        HttpClient client = mockClient(200, "{\"results\":[]}");
        OpenAlexAcademicSearchProvider provider = provider(client, true, "key-123");

        provider.search("smart livestock behavior recognition", 8);

        var captor = forClass(HttpRequest.class);
        verify(client).send(captor.capture(), any());
        String decodedUrl = URLDecoder.decode(captor.getValue().uri().toString(), StandardCharsets.UTF_8);
        assertTrue(decodedUrl.startsWith("https://api.openalex.org/works?"));
        assertTrue(decodedUrl.contains("search=smart livestock behavior recognition"));
        assertTrue(decodedUrl.contains("api_key=key-123"));
        assertTrue(decodedUrl.contains("per-page=20"));
    }

    @Test
    void returnsEmptyListOnNonSuccessStatus() throws Exception {
        OpenAlexAcademicSearchProvider provider = provider(mockClient(429, "{\"error\":\"rate limited\"}"), true, "key-123");

        List<AcademicSearchResultDto> results = provider.search("livestock", 8);

        assertTrue(results.isEmpty());
    }

    @Test
    void returnsEmptyListOnMalformedJson() throws Exception {
        OpenAlexAcademicSearchProvider provider = provider(mockClient(200, "{not-json"), true, "key-123");

        List<AcademicSearchResultDto> results = provider.search("livestock", 8);

        assertTrue(results.isEmpty());
    }

    @Test
    void returnsEmptyListOnNetworkException() throws Exception {
        HttpClient client = mock(HttpClient.class);
        doThrow(new RuntimeException("boom")).when(client).send(any(), any());
        OpenAlexAcademicSearchProvider provider = provider(client, true, "key-123");

        List<AcademicSearchResultDto> results = provider.search("livestock", 8);

        assertTrue(results.isEmpty());
    }

    private OpenAlexAcademicSearchProvider provider(HttpClient client, boolean enabled, String apiKey) {
        OpenAlexAcademicSearchProvider provider = new OpenAlexAcademicSearchProvider();
        ReflectionTestUtils.setField(provider, "httpClient", client);
        ReflectionTestUtils.setField(provider, "enabled", enabled);
        ReflectionTestUtils.setField(provider, "apiKey", apiKey);
        ReflectionTestUtils.setField(provider, "baseUrl", "https://api.openalex.org");
        ReflectionTestUtils.setField(provider, "maxResults", 20);
        ReflectionTestUtils.setField(provider, "readTimeoutMs", 20000);
        return provider;
    }

    private HttpClient mockClient(int status, String body) throws Exception {
        HttpClient client = mock(HttpClient.class);
        @SuppressWarnings("unchecked")
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        doReturn(response).when(client).send(any(), any());
        return client;
    }
}
```

- [ ] **Step 2: Add compiling provider shell**

Create `OpenAlexAcademicSearchProvider.java` with this initial shell so compilation can locate the type:

```java
package org.yun.service.academic;

import org.yun.dto.AcademicSearchResultDto;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.http.HttpClient;
import java.util.List;

@Component
public class OpenAlexAcademicSearchProvider implements AcademicSearchProvider {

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

    private HttpClient httpClient;

    @Override
    public String source() {
        return "OpenAlex";
    }

    @Override
    public List<AcademicSearchResultDto> search(String query, int limit) {
        return List.of();
    }
}
```

- [ ] **Step 3: Compile**

Run:

```bash
mvn -DskipTests compile
```

Expected: `BUILD SUCCESS`.

Optional if tests are allowed:

```bash
mvn "-Dtest=OpenAlexAcademicSearchProviderTest" test
```

Expected before Task 3 implementation: test failures for JSON mapping and request shape.

- [ ] **Step 4: Commit**

```bash
git add src/test/java/org/yun/service/academic/OpenAlexAcademicSearchProviderTest.java src/main/java/org/yun/service/academic/OpenAlexAcademicSearchProvider.java
git commit -m "test: define openalex academic provider behavior"
```

---

## Task 3: OpenAlex Provider Implementation

**Files:**
- Modify: `src/main/java/org/yun/service/academic/OpenAlexAcademicSearchProvider.java`

- [ ] **Step 1: Replace provider shell with implementation**

Replace `OpenAlexAcademicSearchProvider.java` with:

```java
package org.yun.service.academic;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

@Component
public class OpenAlexAcademicSearchProvider implements AcademicSearchProvider {

    private static final Logger logger = LoggerFactory.getLogger(OpenAlexAcademicSearchProvider.class);
    private static final int DEFAULT_FETCH_LIMIT = 20;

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

    @Override
    public String source() {
        return "OpenAlex";
    }

    @Override
    public List<AcademicSearchResultDto> search(String query, int limit) {
        String normalized = query == null ? "" : query.trim();
        if (!enabled || normalized.isBlank() || apiKey == null || apiKey.trim().isBlank()) {
            if (enabled && (apiKey == null || apiKey.trim().isBlank())) {
                logger.warn("OpenAlex academic search skipped because api key is missing");
            }
            return List.of();
        }

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(buildUrl(normalized)))
                    .header("User-Agent", "KnowOpsAgent/1.0")
                    .timeout(Duration.ofMillis(readTimeoutMs))
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient().send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                logger.warn("OpenAlex academic search failed: status={}", response.statusCode());
                return List.of();
            }
            return parseWorks(response.body());
        } catch (Exception e) {
            logger.warn("OpenAlex academic search error: {}", e.getMessage());
            return List.of();
        }
    }

    private String buildUrl(String query) {
        int perPage = Math.max(1, Math.min(maxResults > 0 ? maxResults : DEFAULT_FETCH_LIMIT, DEFAULT_FETCH_LIMIT));
        String separator = baseUrl.endsWith("/") ? "" : "/";
        return baseUrl + separator + "works"
                + "?search=" + URLEncoder.encode(query, StandardCharsets.UTF_8)
                + "&per-page=" + perPage
                + "&api_key=" + URLEncoder.encode(apiKey.trim(), StandardCharsets.UTF_8);
    }

    List<AcademicSearchResultDto> parseWorks(String json) throws Exception {
        JsonNode root = objectMapper.readTree(json);
        JsonNode results = root.path("results");
        if (!results.isArray()) {
            return List.of();
        }
        List<AcademicSearchResultDto> out = new ArrayList<>();
        for (JsonNode work : results) {
            String title = text(work.path("display_name"));
            if (title.isBlank()) {
                continue;
            }
            AcademicSearchResultDto dto = new AcademicSearchResultDto();
            dto.setSource(source());
            dto.setSourceId(text(work.path("id")));
            dto.setTitle(title);
            dto.setDoi(normalizeDoi(text(work.path("doi"))));
            dto.setPublishedAt(text(work.path("publication_date")));
            if (work.path("publication_year").canConvertToInt()) {
                dto.setYear(work.path("publication_year").asInt());
            }
            if (work.path("cited_by_count").canConvertToInt()) {
                dto.setCitationCount(work.path("cited_by_count").asInt());
            }
            dto.setUrl(resolveUrl(work));
            dto.setVenue(text(work.path("primary_location").path("source").path("display_name")));
            dto.setAuthors(authors(work.path("authorships")));
            dto.setConcepts(concepts(work.path("concepts")));
            dto.setSummary(abstractText(work.path("abstract_inverted_index")));
            out.add(dto);
        }
        return out;
    }

    private static String resolveUrl(JsonNode work) {
        String landingPage = text(work.path("primary_location").path("landing_page_url"));
        if (!landingPage.isBlank()) {
            return landingPage;
        }
        String doi = text(work.path("doi"));
        if (!doi.isBlank()) {
            return doi;
        }
        return text(work.path("id"));
    }

    private static List<String> authors(JsonNode authorships) {
        List<String> values = new ArrayList<>();
        if (!authorships.isArray()) {
            return values;
        }
        for (JsonNode authorship : authorships) {
            String name = text(authorship.path("author").path("display_name"));
            if (!name.isBlank()) {
                values.add(name);
            }
        }
        return values;
    }

    private static List<String> concepts(JsonNode concepts) {
        List<String> values = new ArrayList<>();
        if (!concepts.isArray()) {
            return values;
        }
        for (JsonNode concept : concepts) {
            String name = text(concept.path("display_name"));
            if (!name.isBlank()) {
                values.add(name);
            }
            if (values.size() >= 8) {
                break;
            }
        }
        return values;
    }

    private static String abstractText(JsonNode invertedIndex) {
        if (!invertedIndex.isObject()) {
            return "";
        }
        Map<Integer, String> ordered = new TreeMap<>();
        invertedIndex.fields().forEachRemaining(entry -> {
            String word = entry.getKey();
            JsonNode positions = entry.getValue();
            if (!positions.isArray()) {
                return;
            }
            for (JsonNode position : positions) {
                if (position.canConvertToInt()) {
                    ordered.put(position.asInt(), word);
                }
            }
        });
        return ordered.entrySet().stream()
                .sorted(Comparator.comparingInt(Map.Entry::getKey))
                .map(Map.Entry::getValue)
                .reduce((left, right) -> left + " " + right)
                .orElse("");
    }

    private static String normalizeDoi(String doi) {
        if (doi == null || doi.isBlank()) {
            return "";
        }
        String value = doi.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith("https://doi.org/")) {
            return value.substring("https://doi.org/".length());
        }
        if (value.startsWith("http://doi.org/")) {
            return value.substring("http://doi.org/".length());
        }
        if (value.startsWith("doi:")) {
            return value.substring("doi:".length());
        }
        return value;
    }

    private static String text(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return "";
        }
        return node.asText("").trim();
    }

    private HttpClient httpClient() {
        if (httpClient == null) {
            httpClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofMillis(Math.max(1000, readTimeoutMs)))
                    .build();
        }
        return httpClient;
    }
}
```

- [ ] **Step 2: Compile**

Run:

```bash
mvn -DskipTests compile
```

Expected: `BUILD SUCCESS`.

Optional if tests are allowed:

```bash
mvn "-Dtest=OpenAlexAcademicSearchProviderTest" test
```

Expected: `BUILD SUCCESS`.

- [ ] **Step 3: Commit**

```bash
git add src/main/java/org/yun/service/academic/OpenAlexAcademicSearchProvider.java
git commit -m "feat: add openalex academic search provider"
```

---

## Task 4: Aggregation, De-Duplication, And Ranking

**Files:**
- Modify: `src/main/java/org/yun/service/AcademicSearchService.java`
- Modify: `src/test/java/org/yun/service/AcademicSearchServiceTest.java`

- [ ] **Step 1: Add aggregation and de-duplication tests**

Append these imports to `AcademicSearchServiceTest` if missing:

```java
import org.yun.service.academic.AcademicSearchProvider;
import static org.mockito.Mockito.times;
```

Append these test methods:

```java
@Test
void searchAggregatesAllProvidersAndShapesCombinedResults() {
    AcademicSearchProvider arxiv = mock(AcademicSearchProvider.class);
    AcademicSearchProvider openAlex = mock(AcademicSearchProvider.class);
    when(arxiv.source()).thenReturn("arXiv");
    when(openAlex.source()).thenReturn("OpenAlex");
    when(arxiv.search("livestock behavior recognition", 8)).thenReturn(List.of(
            result("2601.00001v1", "Livestock behavior recognition", "Computer vision for livestock", "2026-01-01T00:00:00Z")
    ));
    AcademicSearchResultDto openAlexResult = result("", "OpenAlex animal monitoring", "Animal behavior recognition concepts", "2026-02-01");
    openAlexResult.setSource("OpenAlex");
    openAlexResult.setYear(2026);
    openAlexResult.setConcepts(List.of("Animal behavior", "Computer vision"));
    when(openAlex.search("livestock behavior recognition", 8)).thenReturn(List.of(openAlexResult));
    AcademicSearchService service = new AcademicSearchService(List.of(arxiv, openAlex));

    List<AcademicSearchResultDto> results = service.search("livestock behavior recognition", 8);

    assertEquals(2, results.size());
    verify(arxiv, times(1)).search("livestock behavior recognition", 8);
    verify(openAlex, times(1)).search("livestock behavior recognition", 8);
}

@Test
void searchContinuesWhenProviderThrows() {
    AcademicSearchProvider failing = mock(AcademicSearchProvider.class);
    AcademicSearchProvider working = mock(AcademicSearchProvider.class);
    when(failing.source()).thenReturn("Failing");
    when(working.source()).thenReturn("OpenAlex");
    when(failing.search("livestock", 8)).thenThrow(new RuntimeException("boom"));
    when(working.search("livestock", 8)).thenReturn(List.of(
            result("", "Livestock behavior recognition", "Animal monitoring", "2026-01-01")
    ));
    AcademicSearchService service = new AcademicSearchService(List.of(failing, working));

    List<AcademicSearchResultDto> results = service.search("livestock", 8);

    assertEquals(1, results.size());
    assertEquals("Livestock behavior recognition", results.get(0).getTitle());
}

@Test
void shapeResultsDeduplicatesByDoiBeforeTitle() {
    AcademicSearchService service = new AcademicSearchService(null, null, null);
    AcademicSearchResultDto arxiv = result("2601.00001v1", "Smart livestock behavior recognition",
            "Computer vision for livestock", "2026-01-01T00:00:00Z");
    arxiv.setSource("arXiv");
    arxiv.setDoi("10.1145/example");
    AcademicSearchResultDto openAlex = result("", "Different title for same DOI",
            "OpenAlex duplicate", "2026-02-01");
    openAlex.setSource("OpenAlex");
    openAlex.setDoi("https://doi.org/10.1145/example");

    List<AcademicSearchResultDto> results = service.shapeResults(List.of(arxiv, openAlex), "livestock behavior", 8);

    assertEquals(1, results.size());
    assertEquals("arXiv", results.get(0).getSource());
}

@Test
void shapeResultsUsesYearWhenPublishedAtMissing() {
    AcademicSearchService service = new AcademicSearchService(null, null, null);
    AcademicSearchResultDto older = result("", "Livestock behavior recognition older",
            "Animal monitoring", "");
    older.setYear(2025);
    AcademicSearchResultDto newer = result("", "Livestock behavior recognition newer",
            "Animal monitoring", "");
    newer.setYear(2026);

    List<AcademicSearchResultDto> results = service.shapeResults(List.of(older, newer), "livestock behavior", 8);

    assertEquals("Livestock behavior recognition newer", results.get(0).getTitle());
}

@Test
void shapeResultsUsesConceptsAndVenueForRelevance() {
    AcademicSearchService service = new AcademicSearchService(null, null, null);
    AcademicSearchResultDto generic = result("", "General farming systems",
            "Broad agriculture paper", "2026-02-01");
    AcademicSearchResultDto conceptMatch = result("", "Monitoring paper",
            "Sensor deployment", "2026-01-01");
    conceptMatch.setConcepts(List.of("Livestock behavior recognition", "Computer vision"));
    conceptMatch.setVenue("Precision livestock farming venue");

    List<AcademicSearchResultDto> results = service.shapeResults(List.of(generic, conceptMatch),
            "livestock behavior recognition", 8);

    assertEquals("Monitoring paper", results.get(0).getTitle());
}
```

- [ ] **Step 2: Update `search()` aggregation**

Replace `AcademicSearchService.search` with:

```java
    public List<AcademicSearchResultDto> search(String query, int limit) {
        String normalized = query == null ? "" : query.trim();
        if (normalized.isBlank()) {
            return List.of();
        }

        int requestedLimit = normalizeLimit(limit);
        List<AcademicSearchResultDto> all = new ArrayList<>();
        if (providers.isEmpty()) {
            all.addAll(searchArxiv(normalized, requestedLimit));
            return shapeResults(all, normalized, requestedLimit);
        }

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
                logger.warn("Academic search provider failed: source={}, error={}",
                        provider.source(), e.getMessage());
            }
        }
        return shapeResults(all, normalized, requestedLimit);
    }
```

- [ ] **Step 3: Extend de-duplication in `shapeResults`**

Inside `shapeResults`, add a DOI set:

```java
        Set<String> dois = new HashSet<>();
```

Before arXiv ID duplicate checks, add:

```java
            String doi = normalizeDoi(dto.getDoi());
            if (!doi.isBlank() && dois.contains(doi)) {
                continue;
            }
```

When accepting the DTO, add:

```java
            if (!doi.isBlank()) {
                dois.add(doi);
            }
```

- [ ] **Step 4: Extend sorting date and relevance helpers**

Replace the `shaped.sort(...)` block with:

```java
        shaped.sort(Comparator
                .comparingInt((AcademicSearchResultDto result) -> relevanceScore(result, query)).reversed()
                .thenComparing(AcademicSearchService::resultDate, Comparator.reverseOrder())
                .thenComparingInt(AcademicSearchService::sourcePriority));
```

Add helpers near existing date helpers:

```java
    private static LocalDate resultDate(AcademicSearchResultDto result) {
        if (result == null) {
            return LocalDate.MIN;
        }
        LocalDate published = parsePublishedDate(result.getPublishedAt());
        if (published != null) {
            return published;
        }
        Integer year = result.getYear();
        if (year == null || year <= 0) {
            return LocalDate.MIN;
        }
        return LocalDate.of(year, 1, 1);
    }

    private static int sourcePriority(AcademicSearchResultDto result) {
        if (result == null || result.getSource() == null) {
            return 99;
        }
        return switch (result.getSource()) {
            case "arXiv" -> 0;
            case "OpenAlex" -> 1;
            default -> 50;
        };
    }
```

Update `isOlderThan` call in `shapeResults` from:

```java
            if (dto == null || isOlderThan(dto.getPublishedAt(), cutoff)) {
```

to:

```java
            if (dto == null || resultDate(dto).isBefore(cutoff)) {
```

Then avoid filtering unknown dates by changing to:

```java
            LocalDate date = resultDate(dto);
            if (!LocalDate.MIN.equals(date) && date.isBefore(cutoff)) {
                continue;
            }
```

Replace `relevanceScore` searchable string construction with:

```java
        String searchable = String.join(" ",
                nullToEmpty(dto.getTitle()),
                nullToEmpty(dto.getSummary()),
                nullToEmpty(dto.getVenue()),
                String.join(" ", dto.getCategories() == null ? List.of() : dto.getCategories()),
                String.join(" ", dto.getConcepts() == null ? List.of() : dto.getConcepts()))
                .toLowerCase(Locale.ROOT);
```

Add DOI normalizer:

```java
    private static String normalizeDoi(String value) {
        String normalized = normalizeKey(value);
        if (normalized.startsWith("https://doi.org/")) {
            return normalized.substring("https://doi.org/".length());
        }
        if (normalized.startsWith("http://doi.org/")) {
            return normalized.substring("http://doi.org/".length());
        }
        if (normalized.startsWith("doi:")) {
            return normalized.substring("doi:".length());
        }
        return normalized;
    }
```

- [ ] **Step 5: Compile**

Run:

```bash
mvn -DskipTests compile
```

Expected: `BUILD SUCCESS`.

Optional if tests are allowed:

```bash
mvn "-Dtest=AcademicSearchServiceTest" test
```

Expected: `BUILD SUCCESS`.

- [ ] **Step 6: Commit**

```bash
git add src/main/java/org/yun/service/AcademicSearchService.java src/test/java/org/yun/service/AcademicSearchServiceTest.java
git commit -m "feat: aggregate academic search providers"
```

---

## Task 5: arXiv Provider Registration

**Files:**
- Create: `src/main/java/org/yun/service/academic/ArxivAcademicSearchProvider.java`
- Modify: `src/main/java/org/yun/service/AcademicSearchService.java`
- Modify: `src/test/java/org/yun/service/AcademicSearchServiceTest.java`

- [ ] **Step 1: Create arXiv provider wrapper**

Create `ArxivAcademicSearchProvider.java`:

```java
package org.yun.service.academic;

import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.yun.dto.AcademicSearchResultDto;
import org.yun.service.AcademicSearchService;

import java.util.List;

@Component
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
```

- [ ] **Step 2: Preserve no-provider fallback**

Keep the no-provider branch in `AcademicSearchService.search()` so unit tests and non-Spring construction still work:

```java
        if (providers.isEmpty()) {
            all.addAll(searchArxiv(normalized, requestedLimit));
            return shapeResults(all, normalized, requestedLimit);
        }
```

- [ ] **Step 3: Compile**

Run:

```bash
mvn -DskipTests compile
```

Expected: `BUILD SUCCESS`.

- [ ] **Step 4: Commit**

```bash
git add src/main/java/org/yun/service/academic/ArxivAcademicSearchProvider.java src/main/java/org/yun/service/AcademicSearchService.java
git commit -m "feat: register arxiv academic provider"
```

---

## Task 6: Configuration And Skill Contract

**Files:**
- Modify: `src/main/resources/application.example.yml`
- Modify: `src/main/resources/skills/academic-search/SKILL.md`
- Modify: `src/test/java/org/yun/service/AcademicSearchSkillWiringTest.java`

- [ ] **Step 1: Update skill test**

Rename `academicSkillDescribesV11DemoBehavior` to `academicSkillDescribesV12MultiSourceBehavior` and replace the assertions with:

```java
            assertTrue(text.contains("5-8"));
            assertTrue(text.contains("last 5 years"));
            assertTrue(text.contains("Authors if available"));
            assertTrue(text.contains("categories or concepts"));
            assertTrue(text.contains("configured academic metadata sources"));
            assertTrue(text.contains("arXiv"));
            assertTrue(text.contains("OpenAlex"));
            assertTrue(text.toLowerCase(Locale.ROOT).contains("ask at most one clarifying question"));
            assertTrue(text.contains("Do not claim to have read the full PDF"));
```

- [ ] **Step 2: Update skill markdown**

In `src/main/resources/skills/academic-search/SKILL.md`, replace the relevant wording with:

```markdown
---
name: academic-search
description: Search configured academic metadata sources for a research topic and provide abstract-level reading guidance.
---

# Academic Search

Use this skill when the user asks to find, search, recommend, compare, or survey academic papers,
including arXiv papers, OpenAlex-indexed works, papers, literature, research works, surveys,
related work, or recent progress.

## Required Tool

Call `searchAcademicPapers` before answering paper-search questions.

## Search Behavior

- Search first when the user gives a usable research topic.
- Ask at most one clarifying question only when the topic is too broad or no usable academic query can be extracted.
- For Chinese or conversational questions, rewrite the topic into one concise English academic query before calling the tool.
- If the user already provides an English paper title, arXiv term, DOI, or precise English keywords, use them directly.
- Prefer papers from the last 5 years.
- Prefer 5-8 useful papers over a long undifferentiated list.
- Rank results by relevance first, then recency, then abstract readability.
- Results may come from configured academic metadata sources such as arXiv and optional OpenAlex.
- Do not invent papers, authors, URLs, abstracts, dates, citation counts, venues, categories, concepts, or PDF links.
- V1.2 uses metadata and abstracts only. Do not claim to have read the full PDF.

## Answer Format

Respond in the user's language. For each useful paper, include:

1. Title
2. Source and date or year if available
3. Authors if available
4. Categories or concepts if available
5. Link
6. Why it is relevant
7. One-sentence abstract-level reading guidance
8. One follow-up question the user can ask about this paper or topic

End with a short note naming the top 2-3 papers worth reading first and why.
If results are sparse, say so and suggest how to broaden or refine the query.
```

- [ ] **Step 3: Add OpenAlex example configuration**

In `src/main/resources/application.example.yml`, under `academic-search`, add:

```yaml
  openalex:
    enabled: ${ACADEMIC_SEARCH_OPENALEX_ENABLED:true}
    api-key: ${OPENALEX_API_KEY:}
    base-url: ${ACADEMIC_SEARCH_OPENALEX_BASE_URL:https://api.openalex.org}
    max-results: ${ACADEMIC_SEARCH_OPENALEX_MAX_RESULTS:20}
```

The full academic-search block should be:

```yaml
academic-search:
  skills-path: ${ACADEMIC_SEARCH_SKILLS_PATH:skills}
  connect-timeout-ms: ${ACADEMIC_SEARCH_CONNECT_TIMEOUT_MS:10000}
  read-timeout-ms: ${ACADEMIC_SEARCH_READ_TIMEOUT_MS:20000}
  arxiv:
    max-results: ${ACADEMIC_SEARCH_ARXIV_MAX_RESULTS:20}
  openalex:
    enabled: ${ACADEMIC_SEARCH_OPENALEX_ENABLED:true}
    api-key: ${OPENALEX_API_KEY:}
    base-url: ${ACADEMIC_SEARCH_OPENALEX_BASE_URL:https://api.openalex.org}
    max-results: ${ACADEMIC_SEARCH_OPENALEX_MAX_RESULTS:20}
```

- [ ] **Step 4: Compile**

Run:

```bash
mvn -DskipTests compile
```

Expected: `BUILD SUCCESS`.

Optional if tests are allowed:

```bash
mvn "-Dtest=AcademicSearchSkillWiringTest" test
```

Expected: `BUILD SUCCESS`.

- [ ] **Step 5: Commit**

```bash
git add src/main/resources/application.example.yml src/main/resources/skills/academic-search/SKILL.md src/test/java/org/yun/service/AcademicSearchSkillWiringTest.java
git commit -m "docs: describe multi-source academic search"
```

---

## Task 7: Final Verification

**Files:**
- No code files required.

- [ ] **Step 1: Compile the application**

Run:

```bash
mvn -DskipTests compile
```

Expected: `BUILD SUCCESS`.

- [ ] **Step 2: Optional targeted tests if allowed**

Only run this after repository instructions allow Maven test execution:

```bash
mvn "-Dtest=OpenAlexAcademicSearchProviderTest,AcademicSearchServiceTest,AcademicSearchSkillWiringTest" test
```

Expected: `BUILD SUCCESS`.

- [ ] **Step 3: Optional arXiv-only smoke test**

Start the app with no OpenAlex key:

```bash
mvn spring-boot:run
```

Ask in main chat:

```text
帮我找最近关于智能养殖行为识别的论文
```

Expected:

- Main chat still answers.
- Results can come from arXiv only.
- No startup failure because `OPENALEX_API_KEY` is absent.

- [ ] **Step 4: Optional OpenAlex-enabled smoke test**

Start with `OPENALEX_API_KEY` set in the environment.

Ask in main chat:

```text
帮我找最近关于智能养殖行为识别的论文
```

Expected:

- Main chat still answers.
- Result metadata may include both `arXiv` and `OpenAlex`.
- Duplicate title/DOI/arXiv papers do not appear twice.

- [ ] **Step 5: Commit verification notes only if a note file is created**

If no note file is created, do not commit anything.

If a note is created under `docs/ai-artifacts/`, commit it with:

```bash
git add docs/ai-artifacts/<note-file>
git commit -m "test: record academic search v1.2 verification"
```

---

## Self-Review

- Spec coverage:
  - OpenAlex provider: Tasks 2 and 3.
  - API key only, no email: Tasks 2, 3, and 6.
  - Missing key fallback: Task 2.
  - Provider failure fallback: Tasks 2 and 4.
  - Aggregation: Task 4.
  - Simple de-duplication by DOI, arXiv ID, title: Task 4.
  - No field fusion: Task 4 keeps first accepted result.
  - Default ranking only: Task 4.
  - Skill contract update: Task 6.
  - Verification without `mvn test` by default: Task 7.
- Placeholder scan:
  - No `TBD`, `TODO`, or unspecified implementation steps remain.
- Type consistency:
  - DTO fields use `getDoi`, `getYear`, `getVenue`, `getSourceId`, `getCitationCount`, and `getConcepts`.
  - Provider class is `org.yun.service.academic.OpenAlexAcademicSearchProvider`.
  - Existing provider interface remains `AcademicSearchProvider`.
