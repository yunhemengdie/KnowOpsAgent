package org.yun.service.mineru;

import org.junit.jupiter.api.Test;

import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MineruCloudApiClientTest {

    @Test
    void removesQueryStringFromUrlsBeforeLogging() {
        assertEquals(
                "http://minio.example/mineru-data/docs/global/pdf/51/demo.pdf",
                MineruCloudApiClient.sanitizeUrlForLog(
                        "http://minio.example/mineru-data/docs/global/pdf/51/demo.pdf?X-Amz-Signature=abc"
                )
        );
    }

    @Test
    void zipDownloadRequestUsesOkHttpGetRequest() {
        Request request = MineruCloudApiClient.buildZipDownloadRequest("https://example.test/result.zip");

        assertEquals("GET", request.method());
        assertEquals("https://example.test/result.zip", request.url().toString());
    }

    @Test
    void okHttpClientUsesHttp11AndRetriesConnectionFailures() {
        OkHttpClient client = MineruCloudApiClient.buildHttpClient();

        assertEquals(Protocol.HTTP_1_1, client.protocols().get(0));
        assertTrue(client.retryOnConnectionFailure());
    }
}
