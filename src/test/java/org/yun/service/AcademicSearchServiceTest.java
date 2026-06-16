package org.yun.service;

import org.yun.dto.AcademicSearchResultDto;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentCaptor.forClass;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doReturn;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AcademicSearchServiceTest {

    @Test
    void searchShouldParseArxivAtomXml() {
        AcademicSearchService service = new AcademicSearchService(null, null, null);

        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <feed xmlns="http://www.w3.org/2005/Atom">
                  <entry>
                    <id>http://arxiv.org/abs/2601.00001v1</id>
                    <title>Smart poultry monitoring</title>
                    <summary>New method for farm monitoring.</summary>
                    <published>2026-06-10T00:00:00Z</published>
                  </entry>
                </feed>
                """;

        List<AcademicSearchResultDto> results = service.parseArxivAtom(xml);

        assertEquals(1, results.size());
        assertEquals("Smart poultry monitoring", results.get(0).getTitle());
        assertFalse(results.get(0).getSummary().isBlank());
    }

    @Test
    void parseArxivAtomIncludesAuthorsCategoriesAndArxivId() {
        AcademicSearchService service = new AcademicSearchService(null, null, null);

        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <feed xmlns="http://www.w3.org/2005/Atom">
                  <entry>
                    <id>http://arxiv.org/abs/2601.00001v1</id>
                    <title>Smart poultry monitoring</title>
                    <summary>New method for farm monitoring.</summary>
                    <published>2026-06-10T00:00:00Z</published>
                    <updated>2026-06-11T00:00:00Z</updated>
                    <author>
                      <name>Alice Zhang</name>
                    </author>
                    <author>
                      <name>Bob Li</name>
                    </author>
                    <category term="cs.CV"/>
                    <category term="cs.AI"/>
                  </entry>
                </feed>
                """;

        List<AcademicSearchResultDto> results = service.parseArxivAtom(xml);

        assertEquals(1, results.size());
        AcademicSearchResultDto result = results.get(0);
        assertEquals("2601.00001v1", result.getArxivId());
        assertEquals(List.of("Alice Zhang", "Bob Li"), result.getAuthors());
        assertEquals(List.of("cs.CV", "cs.AI"), result.getCategories());
        assertEquals("2026-06-10T00:00:00Z", result.getPublishedAt());
        assertEquals("2026-06-11T00:00:00Z", result.getUpdatedAt());
    }

    @Test
    void parseArxivAtomFiltersOldPapersAndDeduplicatesByArxivId() {
        AcademicSearchService service = new AcademicSearchService(null, null, null);

        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <feed xmlns="http://www.w3.org/2005/Atom">
                  <entry>
                    <id>http://arxiv.org/abs/2601.00001v1</id>
                    <title>Smart poultry monitoring</title>
                    <summary>New method for farm monitoring.</summary>
                    <published>2026-06-10T00:00:00Z</published>
                  </entry>
                  <entry>
                    <id>http://arxiv.org/abs/2601.00001v1</id>
                    <title>Smart poultry monitoring duplicate</title>
                    <summary>Duplicate method for farm monitoring.</summary>
                    <published>2026-06-09T00:00:00Z</published>
                  </entry>
                  <entry>
                    <id>http://arxiv.org/abs/1901.00001v1</id>
                    <title>Old poultry monitoring</title>
                    <summary>Older method for farm monitoring.</summary>
                    <published>2019-06-10T00:00:00Z</published>
                  </entry>
                </feed>
                """;

        List<AcademicSearchResultDto> results = service.parseArxivAtom(xml);

        assertEquals(1, results.size());
        assertEquals("2601.00001v1", results.get(0).getArxivId());
    }

    @Test
    void shapeResultsRanksByRelevanceThenRecencyAndCapsAtEight() {
        AcademicSearchService service = new AcademicSearchService(null, null, null);
        List<AcademicSearchResultDto> input = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            input.add(result("2601.0000" + i + "v1", "General farming paper " + i,
                    "A broad farm systems paper.", "2026-01-0" + ((i % 9) + 1) + "T00:00:00Z"));
        }
        input.set(5, result("2601.99998v1", "Smart livestock behavior recognition",
                "Animal behavior recognition with computer vision", "2026-01-01T00:00:00Z"));
        input.set(6, result("2601.99999v1", "Smart livestock behavior recognition newer",
                "Animal behavior recognition with computer vision", "2026-01-09T00:00:00Z"));

        List<AcademicSearchResultDto> results = service.shapeResults(input, "livestock behavior recognition", 8);

        assertEquals(8, results.size());
        assertEquals("2601.99999v1", results.get(0).getArxivId());
        assertEquals("2601.99998v1", results.get(1).getArxivId());
    }

    @Test
    void shapeResultsTokenizesQueryPunctuationForRelevance() {
        AcademicSearchService service = new AcademicSearchService(null, null, null);
        List<AcademicSearchResultDto> input = List.of(
                result("2601.00001v1", "General farm systems", "Broad agriculture paper", "2026-01-09T00:00:00Z"),
                result("2601.00002v1", "Livestock behavior recognition", "Computer vision for animals", "2026-01-01T00:00:00Z")
        );

        List<AcademicSearchResultDto> results = service.shapeResults(input, "livestock-behavior/recognition", 8);

        assertEquals("2601.00002v1", results.get(0).getArxivId());
    }

    @Test
    void shapeResultsDoesNotPoisonDedupeSetsFromSkippedCandidate() {
        AcademicSearchService service = new AcademicSearchService(null, null, null);
        List<AcademicSearchResultDto> input = List.of(
                result("2601.00001v1", "Shared title", "First accepted paper", "2026-01-01T00:00:00Z"),
                result("2601.00002v1", "Shared title", "Skipped because title duplicates", "2026-01-02T00:00:00Z"),
                result("2601.00002v1", "Unique follow-up title", "Should not be blocked by skipped arxiv id", "2026-01-03T00:00:00Z")
        );

        List<AcademicSearchResultDto> results = service.shapeResults(input, "", 8);

        assertEquals(2, results.size());
        assertTrue(results.stream().anyMatch(result -> "2601.00002v1".equals(result.getArxivId())));
    }

    @Test
    void searchArxivShapesFullParsedCandidateListWithQuery() throws Exception {
        AcademicSearchService service = new AcademicSearchService();
        var clientField = AcademicSearchService.class.getDeclaredField("httpClient");
        clientField.setAccessible(true);
        clientField.set(service, mockArxivClient(xmlWithRelevantCandidateAfterEight()));

        List<AcademicSearchResultDto> results = service.searchArxiv("livestock behavior recognition", 8);

        assertEquals(8, results.size());
        assertEquals("2601.99999v1", results.get(0).getArxivId());
    }

    @Test
    void searchArxivBuildsBroadTokenQueryForLongAcademicKeywords() throws Exception {
        AcademicSearchService service = new AcademicSearchService();
        HttpClient client = mockArxivClient("""
                <?xml version="1.0" encoding="UTF-8"?>
                <feed xmlns="http://www.w3.org/2005/Atom"></feed>
                """);
        var clientField = AcademicSearchService.class.getDeclaredField("httpClient");
        clientField.setAccessible(true);
        clientField.set(service, client);

        service.searchArxiv("smart livestock behavior recognition computer vision animal behavior monitoring", 8);

        var captor = forClass(HttpRequest.class);
        verify(client).send(captor.capture(), any());
        String decodedUrl = URLDecoder.decode(captor.getValue().uri().toString(), StandardCharsets.UTF_8);
        assertFalse(decodedUrl.contains("all:\"smart livestock behavior recognition computer vision animal behavior monitoring\""));
        assertTrue(decodedUrl.contains("all:\"livestock\""));
        assertTrue(decodedUrl.contains("all:\"behavior recognition\""));
        assertTrue(decodedUrl.contains("all:\"computer vision\""));
    }

    @Test
    void parseArxivAtomRejectsDoctypePayload() {
        AcademicSearchService service = new AcademicSearchService(null, null, null);

        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE feed [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
                <feed xmlns="http://www.w3.org/2005/Atom">
                  <entry>
                    <id>http://arxiv.org/abs/2601.00001v1</id>
                    <title>Smart poultry monitoring</title>
                    <summary>&xxe;</summary>
                    <published>2026-06-10T00:00:00Z</published>
                  </entry>
                </feed>
                """;

        assertThrows(IllegalArgumentException.class, () -> service.parseArxivAtom(xml));
    }

    @Test
    void searchReturnsEmptyListForBlankQuery() {
        AcademicSearchService service = new AcademicSearchService();

        List<AcademicSearchResultDto> results = service.searchArxiv("   ", 5);

        assertTrue(results.isEmpty());
    }

    @Test
    void searchReturnsEmptyListWhenNetworkFails() throws Exception {
        AcademicSearchService service = new AcademicSearchService();
        var clientField = AcademicSearchService.class.getDeclaredField("httpClient");
        clientField.setAccessible(true);
        clientField.set(service, mockFailingClient());

        List<AcademicSearchResultDto> results = service.searchArxiv("smart farming", 5);

        assertTrue(results.isEmpty());
    }

    private HttpClient mockFailingClient() {
        HttpClient client = mock(HttpClient.class);
        try {
            doThrow(new RuntimeException("boom")).when(client).send(any(), any());
        } catch (Exception ignored) {
        }
        return client;
    }

    private HttpClient mockArxivClient(String xml) throws Exception {
        HttpClient client = mock(HttpClient.class);
        @SuppressWarnings("unchecked")
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(xml);
        doReturn(response).when(client).send(any(), any());
        return client;
    }

    private String xmlWithRelevantCandidateAfterEight() {
        StringBuilder xml = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8"?>
                <feed xmlns="http://www.w3.org/2005/Atom">
                """);
        for (int i = 1; i <= 9; i++) {
            xml.append("""
                    <entry>
                      <id>http://arxiv.org/abs/2601.000%02dv1</id>
                      <title>General farming paper %d</title>
                      <summary>Broad farm systems paper.</summary>
                      <published>2026-01-0%dT00:00:00Z</published>
                    </entry>
                    """.formatted(i, i, ((i - 1) % 9) + 1));
        }
        xml.append("""
                  <entry>
                    <id>http://arxiv.org/abs/2601.99999v1</id>
                    <title>Livestock behavior recognition</title>
                    <summary>Computer vision recognition for livestock behavior.</summary>
                    <published>2026-01-01T00:00:00Z</published>
                  </entry>
                </feed>
                """);
        return xml.toString();
    }

    private AcademicSearchResultDto result(String arxivId, String title, String summary, String publishedAt) {
        AcademicSearchResultDto dto = new AcademicSearchResultDto();
        dto.setArxivId(arxivId);
        dto.setTitle(title);
        dto.setSummary(summary);
        dto.setPublishedAt(publishedAt);
        dto.setUrl("https://arxiv.org/abs/" + arxivId);
        return dto;
    }
}
