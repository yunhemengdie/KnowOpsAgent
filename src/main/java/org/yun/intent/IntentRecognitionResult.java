package org.yun.intent;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Data
public class IntentRecognitionResult {

    private String reasoning;

    private boolean related;

    private String intent;

    private List<String> secondaryIntents = new ArrayList<>();

    private double confidence;

    private Entities entities = new Entities();

    @JsonIgnore
    public IntentType getIntentType() {
        return IntentType.fromValue(intent);
    }

    public void normalize() {
        if (reasoning == null || reasoning.isBlank()) {
            reasoning = "未提供推理摘要，使用兜底意图。";
        }
        intent = getIntentType().name();
        secondaryIntents = normalizeSecondaryIntents(secondaryIntents);
        if (entities == null) {
            entities = new Entities();
        }
        if (confidence < 0.0) {
            confidence = 0.0;
        } else if (confidence > 1.0) {
            confidence = 1.0;
        }
        if (intent.equals(IntentType.GENERAL_CHAT.name())) {
            related = false;
        }
    }

    public static IntentRecognitionResult fallback(String reasoning) {
        IntentRecognitionResult result = new IntentRecognitionResult();
        result.setReasoning(reasoning);
        result.setRelated(false);
        result.setIntent(IntentType.GENERAL_CHAT.name());
        result.setSecondaryIntents(new ArrayList<>());
        result.setConfidence(0.0);
        result.setEntities(new Entities());
        return result;
    }

    @JsonIgnore
    public List<IntentType> getSecondaryIntentTypes() {
        return secondaryIntents.stream()
                .map(IntentType::fromValue)
                .filter(type -> type != IntentType.GENERAL_CHAT && type != getIntentType())
                .distinct()
                .toList();
    }

    private List<String> normalizeSecondaryIntents(List<String> values) {
        if (values == null || values.isEmpty()) {
            return new ArrayList<>();
        }

        IntentType primary = getIntentType();
        return values.stream()
                .map(IntentType::fromValue)
                .filter(type -> type != IntentType.GENERAL_CHAT && type != primary)
                .distinct()
                .map(IntentType::name)
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    }

    @Data
    public static class Entities {
        private String service;

        private String alertName;

        private String logTopic;

        private String timeRange;

        private String metricName;

        private String namespace;

        private String instance;

        @JsonProperty("extra")
        private Map<String, Object> extra = new LinkedHashMap<>();

        public void setExtra(Map<String, Object> extra) {
            this.extra = extra == null ? new LinkedHashMap<>() : extra;
        }
    }
}
