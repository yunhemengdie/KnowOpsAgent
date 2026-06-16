package org.yun.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.Data;

/**
 * AIOps 请求 DTO
 */
@Data
public class AIOpsRequest {

    /**
     * 用户 ID
     */
    @JsonAlias({"UserId", "userid", "user_id"})
    private String userId;

    /**
     * 会话 ID
     */
    @JsonAlias({"ConversationId", "conversation_id", "sessionId"})
    private String conversationId;
    
    /**
     * 用户请求描述
     */
    @JsonAlias({"question", "Question", "user_request"})
    private String userRequest;

    /**
     * 告警名称
     */
    @JsonAlias({"alert_name"})
    private String alertName;

    /**
     * 关注服务
     */
    private String service;

    /**
     * 查询时间范围
     */
    private TimeRange timeRange;

    /**
     * 链路追踪 ID
     */
    @JsonAlias({"trace_id"})
    private String traceId;

    /**
     * 请求 ID，用于幂等、追踪和后续取消能力
     */
    @JsonAlias({"request_id"})
    private String requestId;

    /**
     * AIOps 执行模式：standard/deep/quick
     */
    private String mode;

    @Data
    public static class TimeRange {
        @JsonAlias({"start_time"})
        private String startTime;

        @JsonAlias({"end_time"})
        private String endTime;

        @JsonAlias({"relative_minutes"})
        private Integer relativeMinutes;
    }
}
