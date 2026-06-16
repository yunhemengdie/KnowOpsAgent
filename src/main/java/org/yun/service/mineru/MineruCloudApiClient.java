package org.yun.service.mineru;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Service
public class MineruCloudApiClient {

    private static final Logger logger = LoggerFactory.getLogger(MineruCloudApiClient.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final MediaType JSON_MEDIA_TYPE = MediaType.get("application/json; charset=utf-8");

    private final MineruCloudProperties properties;
    private final OkHttpClient httpClient;

    public MineruCloudApiClient(MineruCloudProperties properties) {
        this.properties = properties;
        this.httpClient = buildHttpClient();
    }

    static OkHttpClient buildHttpClient() {
        return new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.MINUTES)
                .writeTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true)
                .protocols(List.of(Protocol.HTTP_1_1))
                .build();
    }

    /**
     * 提交解析任务，返回 taskId
     */
    public String submitTask(String fileUrl) throws Exception {
        String url = properties.getBaseUrl() + "/api/v4/extract/task";
        String body = OBJECT_MAPPER.writeValueAsString(Map.of(
                "url", fileUrl,
                "model_version", properties.getModelVersion()
        ));

        Request request = new Request.Builder()
                .url(url)
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + properties.getToken())
                .post(RequestBody.create(body, JSON_MEDIA_TYPE))
                .build();

        String responseBody;
        try (Response response = httpClient.newCall(request).execute()) {
            responseBody = readBodyAsString(response);
            if (response.code() != 200) {
                throw new RuntimeException("MinerU submit task failed: HTTP " + response.code() + ", " + responseBody);
            }
        }

        JsonNode root = OBJECT_MAPPER.readTree(responseBody);
        int code = root.path("code").asInt(-1);
        if (code != 0) {
            throw new RuntimeException("MinerU submit task error: code=" + code + ", msg=" + root.path("msg").asText());
        }

        String taskId = root.path("data").path("task_id").asText();
        logger.info("MinerU task submitted: taskId={}, fileUrl={}", taskId, sanitizeUrlForLog(fileUrl));
        return taskId;
    }

    static String sanitizeUrlForLog(String rawUrl) {
        try {
            URI uri = URI.create(rawUrl);
            return new URI(uri.getScheme(), uri.getAuthority(), uri.getPath(), null, null).toString();
        } catch (Exception e) {
            int queryIndex = rawUrl.indexOf('?');
            return queryIndex >= 0 ? rawUrl.substring(0, queryIndex) : rawUrl;
        }
    }

    /**
     * 轮询任务结果直到完成或超时
     */
    public TaskResult pollTaskResult(String taskId) throws Exception {
        String url = properties.getBaseUrl() + "/api/v4/extract/task/" + taskId;
        long startTime = System.currentTimeMillis();

        while (true) {
            if (System.currentTimeMillis() - startTime > properties.getPollTimeoutMs()) {
                throw new RuntimeException("MinerU task polling timeout: taskId=" + taskId);
            }

            Request request = new Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer " + properties.getToken())
                    .get()
                    .build();

            String responseBody;
            try (Response response = httpClient.newCall(request).execute()) {
                responseBody = readBodyAsString(response);
                if (response.code() != 200) {
                    logger.warn("MinerU poll failed: HTTP {}, retrying...", response.code());
                    Thread.sleep(properties.getPollIntervalMs());
                    continue;
                }
            }

            JsonNode root = OBJECT_MAPPER.readTree(responseBody);
            JsonNode data = root.path("data");
            String state = data.path("state").asText();

            switch (state) {
                case "done" -> {
                    String zipUrl = data.path("full_zip_url").asText();
                    logger.info("MinerU task done: taskId={}, zipUrl={}", taskId, zipUrl);
                    return new TaskResult(state, zipUrl, null);
                }
                case "failed" -> {
                    String errMsg = data.path("err_msg").asText("unknown error");
                    throw new RuntimeException("MinerU task failed: taskId=" + taskId + ", error=" + errMsg);
                }
                default -> {
                    logger.debug("MinerU task state={}, taskId={}, waiting...", state, taskId);
                    Thread.sleep(properties.getPollIntervalMs());
                }
            }
        }
    }

    /**
     * 下载结果 ZIP 文件
     */
    public byte[] downloadZip(String zipUrl) throws Exception {
        Request request = buildZipDownloadRequest(zipUrl);
        logger.info("Downloading MinerU ZIP from host={}", URI.create(zipUrl).getHost());

        try (Response response = httpClient.newCall(request).execute()) {
            if (response.code() != 200) {
                throw new RuntimeException("Failed to download MinerU ZIP: HTTP " + response.code());
            }
            ResponseBody body = response.body();
            if (body == null) {
                throw new RuntimeException("Failed to download MinerU ZIP: empty response body");
            }
            byte[] zipBytes = body.bytes();
            logger.info("MinerU ZIP downloaded: {} bytes", zipBytes.length);
            return zipBytes;
        }
    }

    static Request buildZipDownloadRequest(String zipUrl) {
        return new Request.Builder()
                .url(zipUrl)
                .get()
                .build();
    }

    private static String readBodyAsString(Response response) throws Exception {
        ResponseBody body = response.body();
        return body != null ? body.string() : "";
    }

    public record TaskResult(String state, String fullZipUrl, String errMsg) {}
}
