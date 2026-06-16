package org.yun.service;

import lombok.Getter;
import org.yun.intent.IntentRecognitionResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Query rewrite context passed from the chat layer into RAG retrieval.
 */
@Getter
public class RewriteContext {

    private final List<Map<String, String>> history;
    private final String intent;
    private final List<String> secondaryIntents;
    private final Entities entities;

    private RewriteContext(List<Map<String, String>> history, String intent,
                           List<String> secondaryIntents, Entities entities) {
        this.history = history == null ? List.of() : List.copyOf(history);
        this.intent = intent;
        this.secondaryIntents = secondaryIntents == null ? List.of() : List.copyOf(secondaryIntents);
        this.entities = entities == null ? new Entities(null, null, null, null, null, null, null, Map.of()) : entities;
    }

    public static RewriteContext empty() {
        return new RewriteContext(List.of(), null, List.of(), null);
    }

    public static RewriteContext from(List<Map<String, String>> history, IntentRecognitionResult result) {
        if (result == null) {
            return new RewriteContext(history, null, List.of(), null);
        }

        IntentRecognitionResult.Entities source = result.getEntities();
        Entities entities = source == null
                ? null
                : new Entities(
                source.getService(),
                source.getAlertName(),
                source.getLogTopic(),
                source.getTimeRange(),
                source.getMetricName(),
                source.getNamespace(),
                source.getInstance(),
                source.getExtra());

        return new RewriteContext(history, result.getIntent(), result.getSecondaryIntents(), entities);
    }

    public boolean isEmpty() {
        return history.isEmpty()
                && isBlank(intent)
                && secondaryIntents.isEmpty()
                && entities.isEmpty();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    @Getter
    public static class Entities {
        private final String service;
        private final String alertName;
        private final String logTopic;
        private final String timeRange;
        private final String metricName;
        private final String namespace;
        private final String instance;
        private final Map<String, Object> extra;

        public Entities(String service, String alertName, String logTopic, String timeRange,
                        String metricName, String namespace, String instance, Map<String, Object> extra) {
            this.service = service;
            this.alertName = alertName;
            this.logTopic = logTopic;
            this.timeRange = timeRange;
            this.metricName = metricName;
            this.namespace = namespace;
            this.instance = instance;
            this.extra = extra == null ? new LinkedHashMap<>() : new LinkedHashMap<>(extra);
        }

        public List<String> nonBlankValues() {
            List<String> values = new ArrayList<>();
            addIfPresent(values, service);
            addIfPresent(values, alertName);
            addIfPresent(values, logTopic);
            addIfPresent(values, timeRange);
            addIfPresent(values, metricName);
            addIfPresent(values, namespace);
            addIfPresent(values, instance);
            extra.values().forEach(value -> {
                if (value != null && !value.toString().isBlank()) {
                    values.add(value.toString());
                }
            });
            return values;
        }

        public boolean isEmpty() {
            return nonBlankValues().isEmpty();
        }

        private void addIfPresent(List<String> values, String value) {
            if (value != null && !value.isBlank()) {
                values.add(value);
            }
        }
    }
}
