package org.yun.agent.tool;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Data;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class QueryMetricsTools {

    private static final Logger logger = LoggerFactory.getLogger(QueryMetricsTools.class);

    public static final String TOOL_QUERY_PROMETHEUS_ALERTS = "queryPrometheusAlerts";

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${prometheus.base-url}")
    private String prometheusBaseUrl;

    @Value("${prometheus.timeout:10}")
    private int timeout;

    @Value("${prometheus.mock-enabled:true}")
    private boolean mockEnabled;

    private OkHttpClient httpClient;

    @jakarta.annotation.PostConstruct
    public void init() {
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(Duration.ofSeconds(timeout))
                .readTimeout(Duration.ofSeconds(timeout))
                .build();
        logger.info("QueryMetricsTools initialized. Prometheus URL: {}, mockEnabled: {}", prometheusBaseUrl, mockEnabled);
    }

    @Tool(description = "Query active alerts from Prometheus alerting system. "
            + "This tool retrieves all currently active/firing alerts including their labels, annotations, state, and values. "
            + "Use this tool when you need to check what alerts are currently firing, investigate alert conditions, or monitor alert status.")
    public String queryPrometheusAlerts() {
        logger.info("Querying Prometheus active alerts. mockEnabled: {}", mockEnabled);

        try {
            List<SimplifiedAlert> simplifiedAlerts;

            if (mockEnabled) {
                simplifiedAlerts = buildMockAlerts();
                logger.info("Using mock Prometheus alerts. count={}", simplifiedAlerts.size());
            } else {
                PrometheusAlertsResult result = fetchPrometheusAlerts();
                if (!"success".equals(result.getStatus())) {
                    return buildErrorResponse("Prometheus API returned non-success status: " + result.getStatus(), result.getError());
                }

                Set<String> seenAlertNames = new HashSet<>();
                simplifiedAlerts = new ArrayList<>();
                if (result.getData() != null && result.getData().getAlerts() != null) {
                    for (PrometheusAlert alert : result.getData().getAlerts()) {
                        String alertName = alert.getLabels() == null ? null : alert.getLabels().get("alertname");
                        if (alertName != null && seenAlertNames.contains(alertName)) {
                            continue;
                        }
                        if (alertName != null) {
                            seenAlertNames.add(alertName);
                        }

                        SimplifiedAlert simplified = new SimplifiedAlert();
                        simplified.setAlertName(alertName);
                        simplified.setDescription(alert.getAnnotations() == null ? "" : alert.getAnnotations().getOrDefault("description", ""));
                        simplified.setState(alert.getState());
                        simplified.setActiveAt(alert.getActiveAt());
                        simplified.setDuration(calculateDuration(alert.getActiveAt()));
                        simplifiedAlerts.add(simplified);
                    }
                }
            }

            PrometheusAlertsOutput output = new PrometheusAlertsOutput();
            output.setSuccess(true);
            output.setAlerts(simplifiedAlerts);
            output.setMessage(String.format("Found %d active alerts", simplifiedAlerts.size()));

            String jsonResult = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(output);
            logger.info("Prometheus alert query completed. count={}", simplifiedAlerts.size());
            return jsonResult;
        } catch (Exception e) {
            logger.error("Failed to query Prometheus alerts", e);
            return buildErrorResponse("Query failed", e.getMessage());
        }
    }

    private List<SimplifiedAlert> buildMockAlerts() {
        List<SimplifiedAlert> alerts = new ArrayList<>();
        Instant now = Instant.now();

        alerts.add(mockAlert(
                "HighCPUUsage",
                "payment-service CPU usage is above 80%, current value is 92%. Instance: pod-payment-service-7d8f9c6b5-x2k4m, namespace: production",
                now.minus(25, ChronoUnit.MINUTES)));

        alerts.add(mockAlert(
                "HighMemoryUsage",
                "order-service memory usage is above 85%, current value is 91%. JVM heap is 3.8GB/4GB and may indicate a memory leak.",
                now.minus(15, ChronoUnit.MINUTES)));

        alerts.add(mockAlert(
                "SlowResponse",
                "user-service P99 response time is above 3 seconds, current value is 4.2 seconds. Affected APIs: /api/v1/users/profile, /api/v1/users/orders.",
                now.minus(10, ChronoUnit.MINUTES)));

        return alerts;
    }

    private SimplifiedAlert mockAlert(String alertName, String description, Instant activeAt) {
        SimplifiedAlert alert = new SimplifiedAlert();
        alert.setAlertName(alertName);
        alert.setDescription(description);
        alert.setState("firing");
        alert.setActiveAt(activeAt.toString());
        alert.setDuration(calculateDuration(alert.getActiveAt()));
        return alert;
    }

    private PrometheusAlertsResult fetchPrometheusAlerts() throws Exception {
        String apiUrl = prometheusBaseUrl + "/api/v1/alerts";
        logger.debug("Requesting Prometheus API: {}", apiUrl);

        Request request = new Request.Builder()
                .url(apiUrl)
                .get()
                .build();

        try (Response response = httpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new RuntimeException("HTTP request failed: " + response.code());
            }

            String responseBody = response.body().string();
            return objectMapper.readValue(responseBody, PrometheusAlertsResult.class);
        }
    }

    private String calculateDuration(String activeAtStr) {
        try {
            Instant activeAt = Instant.parse(activeAtStr);
            Duration duration = Duration.between(activeAt, Instant.now());

            long hours = duration.toHours();
            long minutes = duration.toMinutes() % 60;
            long seconds = duration.getSeconds() % 60;

            if (hours > 0) {
                return String.format("%dh%dm%ds", hours, minutes, seconds);
            } else if (minutes > 0) {
                return String.format("%dm%ds", minutes, seconds);
            } else {
                return String.format("%ds", seconds);
            }
        } catch (Exception e) {
            logger.warn("Failed to parse activeAt: {}", activeAtStr, e);
            return "unknown";
        }
    }

    private String buildErrorResponse(String message, String error) {
        try {
            PrometheusAlertsOutput output = new PrometheusAlertsOutput();
            output.setSuccess(false);
            output.setMessage(message);
            output.setError(error);
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(output);
        } catch (Exception e) {
            return String.format("{\"success\":false,\"message\":\"%s\",\"error\":\"%s\"}", message, error);
        }
    }

    @Data
    public static class PrometheusAlert {
        private Map<String, String> labels;
        private Map<String, String> annotations;
        private String state;
        private String activeAt;
        private String value;
    }

    @Data
    public static class PrometheusAlertsResult {
        private String status;
        private AlertsData data;
        private String error;
        private String errorType;
    }

    @Data
    public static class AlertsData {
        private List<PrometheusAlert> alerts = new ArrayList<>();
    }

    @Data
    public static class SimplifiedAlert {
        @JsonProperty("alert_name")
        private String alertName;

        @JsonProperty("description")
        private String description;

        @JsonProperty("state")
        private String state;

        @JsonProperty("active_at")
        private String activeAt;

        @JsonProperty("duration")
        private String duration;
    }

    @Data
    public static class PrometheusAlertsOutput {
        @JsonProperty("success")
        private boolean success;

        @JsonProperty("alerts")
        private List<SimplifiedAlert> alerts;

        @JsonProperty("message")
        private String message;

        @JsonProperty("error")
        private String error;
    }
}
