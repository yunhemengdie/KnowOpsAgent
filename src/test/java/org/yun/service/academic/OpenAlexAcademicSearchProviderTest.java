package org.yun.service.academic;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.test.util.ReflectionTestUtils;
import org.yun.dto.AcademicSearchResultDto;

import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentCaptor.forClass;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OpenAlexAcademicSearchProviderTest {

    @Test
    void sourceReturnsOpenAlex() {
        OpenAlexAcademicSearchProvider provider = new OpenAlexAcademicSearchProvider();

        assertEquals("OpenAlex", provider.source());
    }

    @Test
    void isSpringComponentAndAcademicSearchProvider() {
        assertNotNull(OpenAlexAcademicSearchProvider.class.getAnnotation(Component.class));
        assertTrue(AcademicSearchProvider.class.isAssignableFrom(OpenAlexAcademicSearchProvider.class));
        assertEquals(1, OpenAlexAcademicSearchProvider.class.getAnnotation(Order.class).value());
    }

    @Test
    void configFieldsHaveExpectedValueAnnotations() throws Exception {
        assertValueAnnotation("enabled", "${academic-search.openalex.enabled:true}");
        assertValueAnnotation("apiKey", "${academic-search.openalex.api-key:}");
        assertValueAnnotation("baseUrl", "${academic-search.openalex.base-url:https://api.openalex.org}");
        assertValueAnnotation("maxResults", "${academic-search.openalex.max-results:20}");
        assertValueAnnotation("readTimeoutMs", "${academic-search.read-timeout-ms:20000}");
    }

    @Test
    void skipsWhenEnabledButApiKeyBlank() throws Exception {
        HttpClient client = mock(HttpClient.class);
        OpenAlexAcademicSearchProvider provider = provider(client, true, "   ");

        List<AcademicSearchResultDto> results = provider.search("livestock behavior recognition", 8);

        assertTrue(results.isEmpty());
        verify(client, never()).send(any(), any());
    }

    @Test
    void returnsEmptyListForBlankQueryWithoutCallingOpenAlex() throws Exception {
        HttpClient client = mock(HttpClient.class);
        OpenAlexAcademicSearchProvider provider = provider(client, true, "key-123");

        List<AcademicSearchResultDto> results = provider.search(" \t\n ", 8);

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
    void mapsBestOpenAccessPdfUrlToPdfUrl() throws Exception {
        HttpClient client = mockClient(200, """
                {
                  "results": [
                    {
                      "id": "https://openalex.org/W123",
                      "display_name": "Open Access Vision Paper",
                      "primary_location": {
                        "landing_page_url": "https://example.org/landing"
                      },
                      "best_oa_location": {
                        "is_oa": true,
                        "pdf_url": "https://example.org/open-access.pdf"
                      }
                    }
                  ]
                }
                """);
        OpenAlexAcademicSearchProvider provider = provider(client, true, "key-123");

        List<AcademicSearchResultDto> results = provider.search("animal vision", 8);

        assertEquals(1, results.size());
        assertEquals("https://example.org/open-access.pdf", results.get(0).getPdfUrl());
    }

    @Test
    void ignoresNonOpenAccessPdfUrl() throws Exception {
        HttpClient client = mockClient(200, """
                {
                  "results": [
                    {
                      "id": "https://openalex.org/W123",
                      "display_name": "Closed Access Vision Paper",
                      "primary_location": {
                        "is_oa": false,
                        "landing_page_url": "https://example.org/landing",
                        "pdf_url": "https://example.org/closed.pdf"
                      },
                      "locations": [
                        {
                          "is_oa": false,
                          "pdf_url": "https://example.org/also-closed.pdf"
                        }
                      ]
                    }
                  ]
                }
                """);
        OpenAlexAcademicSearchProvider provider = provider(client, true, "key-123");

        List<AcademicSearchResultDto> results = provider.search("animal vision", 8);

        assertEquals(1, results.size());
        assertEquals(null, results.get(0).getPdfUrl());
    }

    @Test
    void sendsApiKeyAndQueryToOpenAlex() throws Exception {
        HttpClient client = mockClient(200, "{\"results\":[]}");
        OpenAlexAcademicSearchProvider provider = provider(client, true, "key-123");

        provider.search("smart livestock behavior recognition", 8);

        HttpRequest request = capturedRequest(client);
        String decodedUrl = decodedRequestUrl(request);
        assertTrue(decodedUrl.startsWith("https://api.openalex.org/works?"));
        assertTrue(decodedUrl.contains("search=smart livestock behavior recognition"));
        assertTrue(decodedUrl.contains("api_key=key-123"));
        assertTrue(decodedUrl.contains("per_page=20"));
        assertEquals("KnowOpsAgent/1.0", request.headers().firstValue("User-Agent").orElse(""));
        assertEquals(Duration.ofMillis(20000), request.timeout().orElseThrow());
    }

    @Test
    void capsPerPageAtTwentyWhenMaxResultsIsHigher() throws Exception {
        HttpClient client = mockClient(200, "{\"results\":[]}");
        OpenAlexAcademicSearchProvider provider = provider(client, true, "key-123");
        ReflectionTestUtils.setField(provider, "maxResults", 50);

        provider.search("livestock", 8);

        assertTrue(decodedRequestUrl(capturedRequest(client)).contains("per_page=20"));
    }

    @Test
    void preservesLowerMaxResultsForPerPage() throws Exception {
        HttpClient client = mockClient(200, "{\"results\":[]}");
        OpenAlexAcademicSearchProvider provider = provider(client, true, "key-123");
        ReflectionTestUtils.setField(provider, "maxResults", 7);

        provider.search("livestock", 8);

        assertTrue(decodedRequestUrl(capturedRequest(client)).contains("per_page=7"));
    }

    @Test
    void usesLandingPageThenDoiThenIdForUrlFallback() throws Exception {
        HttpClient client = mockClient(200, """
                {
                  "results": [
                    {
                      "id": "https://openalex.org/W1",
                      "doi": "https://doi.org/10.1000/landing",
                      "display_name": "Landing Page Paper",
                      "primary_location": {"landing_page_url": "https://example.org/landing"}
                    },
                    {
                      "id": "https://openalex.org/W2",
                      "doi": "https://doi.org/10.1000/doi",
                      "display_name": "Doi Paper",
                      "primary_location": {"landing_page_url": ""}
                    },
                    {
                      "id": "https://openalex.org/W3",
                      "display_name": "Id Paper",
                      "primary_location": {}
                    }
                  ]
                }
                """);
        OpenAlexAcademicSearchProvider provider = provider(client, true, "key-123");

        List<AcademicSearchResultDto> results = provider.search("livestock", 8);

        assertEquals(3, results.size());
        assertEquals("https://example.org/landing", results.get(0).getUrl());
        assertEquals("https://doi.org/10.1000/doi", results.get(1).getUrl());
        assertEquals("https://openalex.org/W3", results.get(2).getUrl());
    }

    @Test
    void skipsWorksWithBlankTitles() throws Exception {
        HttpClient client = mockClient(200, """
                {
                  "results": [
                    {
                      "id": "https://openalex.org/W1",
                      "display_name": "   "
                    },
                    {
                      "id": "https://openalex.org/W2",
                      "display_name": "Useful Paper"
                    }
                  ]
                }
                """);
        OpenAlexAcademicSearchProvider provider = provider(client, true, "key-123");

        List<AcademicSearchResultDto> results = provider.search("livestock", 8);

        assertEquals(1, results.size());
        assertEquals("Useful Paper", results.get(0).getTitle());
    }

    @Test
    void capsConceptsAtEight() throws Exception {
        HttpClient client = mockClient(200, """
                {
                  "results": [
                    {
                      "id": "https://openalex.org/W1",
                      "display_name": "Concept Paper",
                      "concepts": [
                        {"display_name": "Concept 1"},
                        {"display_name": "Concept 2"},
                        {"display_name": "Concept 3"},
                        {"display_name": "Concept 4"},
                        {"display_name": "Concept 5"},
                        {"display_name": "Concept 6"},
                        {"display_name": "Concept 7"},
                        {"display_name": "Concept 8"},
                        {"display_name": "Concept 9"}
                      ]
                    }
                  ]
                }
                """);
        OpenAlexAcademicSearchProvider provider = provider(client, true, "key-123");

        List<AcademicSearchResultDto> results = provider.search("livestock", 8);

        assertEquals(List.of(
                "Concept 1",
                "Concept 2",
                "Concept 3",
                "Concept 4",
                "Concept 5",
                "Concept 6",
                "Concept 7",
                "Concept 8"), results.get(0).getConcepts());
    }

    @Test
    void returnsEmptyListOnNonSuccessStatus() throws Exception {
        OpenAlexAcademicSearchProvider provider = provider(mockClient(429, "{\"error\":\"rate limited\"}"),
                true, "key-123");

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

    private void assertValueAnnotation(String fieldName, String expectedValue) throws Exception {
        Field field = OpenAlexAcademicSearchProvider.class.getDeclaredField(fieldName);

        assertEquals(expectedValue, field.getAnnotation(Value.class).value());
    }

    private HttpRequest capturedRequest(HttpClient client) throws Exception {
        var captor = forClass(HttpRequest.class);
        verify(client).send(captor.capture(), any());
        return captor.getValue();
    }

    private String decodedRequestUrl(HttpRequest request) {
        return URLDecoder.decode(request.uri().toString(), StandardCharsets.UTF_8);
    }
}
