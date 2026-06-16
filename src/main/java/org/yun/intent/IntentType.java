package org.yun.intent;

public enum IntentType {
    INTERNAL_DOCS("内部文档查询"),
    METRICS_ALERTS("监控告警查询"),
    LOG_QUERY("日志查询"),
    AIOPS_DIAGNOSIS("运维诊断分析"),
    ACADEMIC_SEARCH("学术论文搜索"),
    TIME_QUERY("时间查询"),
    GENERAL_CHAT("通用问答");

    private final String displayName;

    IntentType(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    public static IntentType fromValue(String value) {
        if (value == null || value.isBlank()) {
            return GENERAL_CHAT;
        }

        String normalized = value.trim();
        for (IntentType type : values()) {
            if (type.name().equalsIgnoreCase(normalized) || type.displayName.equals(normalized)) {
                return type;
            }
        }
        return GENERAL_CHAT;
    }
}
