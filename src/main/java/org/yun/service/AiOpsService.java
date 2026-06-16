package org.yun.service;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.agent.flow.agent.SupervisorAgent;
import com.alibaba.cloud.ai.graph.exception.GraphRunnerException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.yun.agent.tool.DateTimeTools;
import org.yun.agent.tool.InternalDocsTools;
import org.yun.agent.tool.QueryLogsTools;
import org.yun.agent.tool.QueryMetricsTools;
import org.yun.dto.AIOpsRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * AI Ops 智能运维服务
 * 负责多 Agent 协作的告警分析流程
 */
@Service
public class AiOpsService {

    private static final Logger logger = LoggerFactory.getLogger(AiOpsService.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Autowired
    private DateTimeTools dateTimeTools;

    @Autowired
    private InternalDocsTools internalDocsTools;

    @Autowired
    private QueryMetricsTools queryMetricsTools;

    @Autowired(required = false)  // Mock 模式下才注册
    private QueryLogsTools queryLogsTools;

    @Value("${cls.topic-id:}")
    private String defaultClsTopicId;

    @Value("${cls.topic-name:web-server-log}")
    private String defaultClsTopicName;

    @Value("${aiops.mcp-tool-log.enabled:true}")
    private boolean mcpToolLogEnabled;

    @Value("${aiops.mcp-tool-log.max-chars:4000}")
    private int mcpToolLogMaxChars;

    @Value("${aiops.model-log.enabled:true}")
    private boolean modelLogEnabled;

    @Value("${aiops.model-log.max-chars:4000}")
    private int modelLogMaxChars;

    /**
     * 执行 AI Ops 告警分析流程
     *
     * @param chatModel      大模型实例
     * @param toolCallbacks  工具回调数组
     * @return 分析结果状态
     * @throws GraphRunnerException 如果 Agent 执行失败
     */
    public Optional<OverAllState> executeAiOpsAnalysis(ChatModel chatModel, ToolCallback[] toolCallbacks) throws GraphRunnerException {
        return executeAiOpsAnalysis(chatModel, toolCallbacks, (AIOpsRequest) null);
    }

    public Optional<OverAllState> executeAiOpsAnalysis(ChatModel chatModel, ToolCallback[] toolCallbacks,
                                                       String userRequest) throws GraphRunnerException {
        AIOpsRequest request = new AIOpsRequest();
        request.setUserRequest(userRequest);
        return executeAiOpsAnalysis(chatModel, toolCallbacks, request);
    }

    public Optional<OverAllState> executeAiOpsAnalysis(ChatModel chatModel, ToolCallback[] toolCallbacks,
                                                       AIOpsRequest request) throws GraphRunnerException {
        logger.info("开始执行 AI Ops 多 Agent 协作流程");

        logAvailableMcpTools(toolCallbacks);
        ToolCallback[] loggingToolCallbacks = wrapMcpToolCallbacks(toolCallbacks);

        // 构建 Planner 和 Executor Agent
        ReactAgent plannerAgent = buildPlannerAgent(chatModel, loggingToolCallbacks);
        ReactAgent executorAgent = buildExecutorAgent(chatModel, loggingToolCallbacks);

        // 构建 Supervisor Agent
        SupervisorAgent supervisorAgent = SupervisorAgent.builder()
                .name("ai_ops_supervisor")
                .description("负责调度 Planner 与 Executor 的多 Agent 控制器")
                .model(chatModel)
                .systemPrompt(buildSupervisorSystemPrompt())
                .subAgents(List.of(plannerAgent, executorAgent))
                .build();

        String taskPrompt = buildTaskPrompt(request);

        logger.info("调用 Supervisor Agent 开始编排...");
        logModelCallStart("ai_ops_supervisor", taskPrompt);
        long startNanos = System.nanoTime();
        Optional<OverAllState> result = supervisorAgent.invoke(taskPrompt);
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
        logModelCallResult("ai_ops_supervisor", elapsedMs, result);
        return result;
    }

    private void logAvailableMcpTools(ToolCallback[] toolCallbacks) {
        if (toolCallbacks == null || toolCallbacks.length == 0) {
            logger.warn("AI Ops 未收到任何 MCP 工具，日志查询只能依赖本地 mock 工具或无法执行。");
            return;
        }
        logger.info("AI Ops 收到 {} 个 MCP 工具。", toolCallbacks.length);
        for (ToolCallback toolCallback : toolCallbacks) {
            ToolDefinition definition = toolCallback.getToolDefinition();
            logger.info("AI Ops MCP 工具可用: {}", definition == null ? "unknown" : definition.name());
        }
    }

    String buildTaskPrompt(AIOpsRequest request) {
        String requestText = request == null || request.getUserRequest() == null || request.getUserRequest().isBlank()
                ? "请执行一次标准告警排查：先查询当前 Prometheus 活跃告警，再查询腾讯云 CLS 近 15 分钟日志，最后检索内部文档并输出告警分析报告。"
                : request.getUserRequest().trim();
        String alertName = displayValue(request == null ? null : request.getAlertName());
        String service = displayValue(request == null ? null : request.getService());
        String timeRange = describeTimeRange(request == null ? null : request.getTimeRange());
        String mode = displayValue(request == null ? null : request.getMode());
        String traceId = displayValue(request == null ? null : request.getTraceId());
        String requestId = displayValue(request == null ? null : request.getRequestId());

        return """
                你是企业级 SRE，接到了自动化告警排查任务。请结合工具调用，执行规划、执行、再规划闭环，并最终按照固定模板输出《告警分析报告》。禁止编造虚假数据，如连续多次查询失败需诚实反馈无法完成的原因。

                结构化请求上下文：
                - 告警名称：%s
                - 关注服务：%s
                - 时间范围：%s
                - 排查模式：%s
                - traceId：%s
                - requestId：%s

                用户任务：
                %s

                日志查询硬性要求：
                1. 必须先调用 getCurrentDateTime 获取当前时间。
                2. 优先使用结构化请求上下文中的时间范围；如用户未指定时间范围，必须查询近 15 分钟腾讯云 CLS 日志。
                3. 使用默认地域 ap-shanghai。
                4. 如果腾讯云 CLS MCP 工具需要 TopicId/topic_id，使用 %s。
                5. 如果腾讯云 CLS MCP 工具需要日志主题名/logTopic/topic/topicName，使用 %s。
                6. 如指定了关注服务或告警名称，日志和指标查询必须优先围绕该服务或告警过滤；无法过滤时说明限制。
                7. 查询条件优先使用 __CONTENT__ 做全文检索；如用户没有关键字，查询指定时间范围内全部日志或错误相关日志。
                8. Executor 必须把 CLS 工具返回的原始时间、来源、日志内容摘要写入 executor_feedback，Planner 最终报告必须引用这些日志证据；如果 CLS 查询失败，最终报告必须写明失败的工具、参数和错误。
                """.formatted(alertName, service, timeRange, mode, traceId, requestId,
                requestText, clsTopicIdPromptValue(), clsTopicNamePromptValue());
    }

    private String describeTimeRange(AIOpsRequest.TimeRange timeRange) {
        if (timeRange == null) {
            return "近 15 分钟";
        }
        if (!isBlank(timeRange.getStartTime()) || !isBlank(timeRange.getEndTime())) {
            String start = isBlank(timeRange.getStartTime()) ? "未指定开始时间" : timeRange.getStartTime();
            String end = isBlank(timeRange.getEndTime()) ? "当前时间" : timeRange.getEndTime();
            return start + " 至 " + end;
        }
        Integer relativeMinutes = timeRange.getRelativeMinutes();
        if (relativeMinutes == null || relativeMinutes <= 0) {
            return "近 15 分钟";
        }
        return "近 " + relativeMinutes + " 分钟";
    }

    private String displayValue(String value) {
        return isBlank(value) ? "未指定" : value.trim();
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private ToolCallback[] wrapMcpToolCallbacks(ToolCallback[] toolCallbacks) {
        if (!mcpToolLogEnabled || toolCallbacks == null || toolCallbacks.length == 0) {
            return toolCallbacks;
        }
        return Arrays.stream(toolCallbacks)
                .map(LoggingToolCallback::new)
                .toArray(ToolCallback[]::new);
    }

    private class LoggingToolCallback implements ToolCallback {

        private final ToolCallback delegate;

        private LoggingToolCallback(ToolCallback delegate) {
            this.delegate = delegate;
        }

        @Override
        public ToolDefinition getToolDefinition() {
            return delegate.getToolDefinition();
        }

        @Override
        public ToolMetadata getToolMetadata() {
            return delegate.getToolMetadata();
        }

        @Override
        public String call(String toolInput) {
            return logToolCall(toolInput, () -> delegate.call(toolInput));
        }

        @Override
        public String call(String toolInput, ToolContext toolContext) {
            return logToolCall(toolInput, () -> delegate.call(toolInput, toolContext));
        }

        private String logToolCall(String toolInput, ToolInvocation invocation) {
            String toolName = safeToolName();
            long startNanos = System.nanoTime();
            logger.info("AI Ops MCP 工具调用开始: tool={}, input={}", toolName, truncateForLog(toolInput));
            try {
                String result = invocation.call();
                long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
                logger.info("AI Ops MCP 工具调用完成: tool={}, elapsedMs={}, result={}",
                        toolName, elapsedMs, truncateForLog(result));
                return result;
            } catch (RuntimeException e) {
                long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
                logger.warn("AI Ops MCP 工具调用失败: tool={}, elapsedMs={}, input={}, error={}",
                        toolName, elapsedMs, truncateForLog(toolInput), e.getMessage(), e);
                throw e;
            }
        }

        private String safeToolName() {
            ToolDefinition definition = delegate.getToolDefinition();
            return definition == null ? "unknown" : definition.name();
        }
    }

    @FunctionalInterface
    private interface ToolInvocation {
        String call();
    }

    private String truncateForLog(String value) {
        if (value == null) {
            return "null";
        }
        int maxChars = Math.max(mcpToolLogMaxChars, 0);
        if (maxChars == 0 || value.length() <= maxChars) {
            return value;
        }
        return value.substring(0, maxChars) + "...[truncated, totalChars=" + value.length() + "]";
    }

    private void logModelCallStart(String agentName, String input) {
        if (!modelLogEnabled) {
            return;
        }
        logger.info("AI Ops 模型调用开始: agent={}, input={}", agentName, truncateModelLog(input));
    }

    private void logModelCallResult(String agentName, long elapsedMs, Optional<OverAllState> result) {
        if (!modelLogEnabled) {
            return;
        }
        if (result == null || result.isEmpty()) {
            logger.info("AI Ops 模型调用完成: agent={}, elapsedMs={}, result=empty", agentName, elapsedMs);
            return;
        }

        OverAllState state = result.get();
        logger.info("AI Ops 模型调用完成: agent={}, elapsedMs={}, stateKeys={}",
                agentName, elapsedMs, state.data().keySet());
        logStateValue("planner_plan", state.value("planner_plan"));
        logStateValue("executor_feedback", state.value("executor_feedback"));
        logStateSnapshot(state.data());
    }

    private void logStateValue(String key, Optional<?> value) {
        if (!modelLogEnabled) {
            return;
        }
        if (value == null || value.isEmpty()) {
            logger.info("AI Ops 模型返回字段: key={}, value=empty", key);
            return;
        }
        logger.info("AI Ops 模型返回字段: key={}, value={}", key, truncateModelLog(formatStateValue(value.get())));
    }

    private void logStateSnapshot(Map<String, Object> data) {
        if (!modelLogEnabled || data == null || data.isEmpty()) {
            return;
        }
        data.forEach((key, value) -> {
            if ("planner_plan".equals(key) || "executor_feedback".equals(key)) {
                return;
            }
            logger.debug("AI Ops 模型返回 state: key={}, value={}", key, truncateModelLog(formatStateValue(value)));
        });
    }

    private String formatStateValue(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof AssistantMessage assistantMessage) {
            return assistantMessage.getText();
        }
        return String.valueOf(value);
    }

    private String truncateModelLog(String value) {
        if (value == null) {
            return "null";
        }
        int maxChars = Math.max(modelLogMaxChars, 0);
        if (maxChars == 0 || value.length() <= maxChars) {
            return value;
        }
        return value.substring(0, maxChars) + "...[truncated, totalChars=" + value.length() + "]";
    }

    /**
     * 从执行结果中提取最终报告文本
     *
     * @param state 执行状态
     * @return 报告文本（如果存在）
     */
    public Optional<String> extractFinalReport(OverAllState state) {
        logger.info("开始提取最终报告...");
        if (modelLogEnabled && state != null) {
            logStateValue("planner_plan", state.value("planner_plan"));
            logStateValue("executor_feedback", state.value("executor_feedback"));
        }

        // 提取 Planner 最终输出（包含完整的告警分析报告）
        Optional<AssistantMessage> plannerFinalOutput = state.value("planner_plan")
                .filter(AssistantMessage.class::isInstance)
                .map(AssistantMessage.class::cast);

        if (plannerFinalOutput.isPresent()) {
            String reportText = plannerFinalOutput.get().getText();
            Optional<String> extractedReport = extractReportText(reportText);
            if (extractedReport.isPresent()) {
                logger.info("成功提取到 Planner 最终报告，长度: {}", extractedReport.get().length());
                return extractedReport;
            }

            logger.info("成功提取到 Planner 最终报告，长度: {}", reportText.length());
            return Optional.of(reportText);
        } else {
            logger.warn("未能提取到 Planner 最终报告");
            return Optional.empty();
        }
    }

    private Optional<String> extractReportText(String rawText) {
        if (rawText == null || rawText.trim().isEmpty()) {
            return Optional.empty();
        }

        String normalizedText = stripMarkdownCodeFence(rawText.trim());
        if (!normalizedText.startsWith("{")) {
            return Optional.of(rawText);
        }

        try {
            JsonNode root = OBJECT_MAPPER.readTree(normalizedText);
            JsonNode finalReportNode = root.path("finalReport");
            if (finalReportNode.isTextual() && !finalReportNode.asText().trim().isEmpty()) {
                return Optional.of(finalReportNode.asText());
            }

            String decision = root.path("decision").asText("");
            if ("FINISH".equalsIgnoreCase(decision)) {
                logger.warn("Planner FINISH 输出缺少 finalReport 字段，已使用 JSON 内容生成兜底 Markdown 报告");
                return Optional.of(buildFallbackMarkdownReport(root));
            }

            logger.warn("Planner 输出为控制 JSON 但不是 FINISH，避免向前端展示原始 JSON: {}", decision);
            return Optional.of(buildFallbackMarkdownReport(root));
        } catch (Exception e) {
            logger.warn("解析 Planner JSON 输出失败，将按原始文本输出: {}", e.getMessage());
            return Optional.of(rawText);
        }
    }

    private String stripMarkdownCodeFence(String text) {
        if (!text.startsWith("```")) {
            return text;
        }

        String stripped = text;
        int firstLineEnd = stripped.indexOf('\n');
        if (firstLineEnd >= 0) {
            stripped = stripped.substring(firstLineEnd + 1);
        }
        if (stripped.endsWith("```")) {
            stripped = stripped.substring(0, stripped.length() - 3);
        }
        return stripped.trim();
    }

    private String buildFallbackMarkdownReport(JsonNode root) {
        String step = root.path("step").asText("Planner 已结束分析，但未生成结构化最终报告。");
        String context = root.path("context").asText("未提供详细上下文。");
        String tool = root.path("tool").asText("none");

        return """
                # 告警分析报告
                
                ---
                
                ## 活跃告警清单
                
                Planner 已完成告警分析流程，但本次模型输出缺少 `finalReport` 字段，因此以下内容由最终控制信息兜底生成。
                
                ---
                
                ## 告警根因分析
                
                %s
                
                ---
                
                ## 处理方案执行
                
                %s
                
                ---
                
                ## 结论
                
                - 最终决策: %s
                - 最后工具: %s
                - 说明: 已避免将内部控制 JSON 直接展示给用户；建议重新运行以获取完整模板报告。
                """.formatted(context, step, root.path("decision").asText("UNKNOWN"), tool);
    }

    /**
     * 构建 Planner Agent
     */
    private ReactAgent buildPlannerAgent(ChatModel chatModel, ToolCallback[] toolCallbacks) {
        return ReactAgent.builder()
                .name("planner_agent")
                .description("负责拆解告警、规划与再规划步骤")
                .model(chatModel)
                .systemPrompt(buildPlannerPrompt())
                .methodTools(buildMethodToolsArray())
                .tools(toolCallbacks)
                .outputKey("planner_plan")
                .build();
    }

    /**
     * 构建 Executor Agent
     */
    private ReactAgent buildExecutorAgent(ChatModel chatModel, ToolCallback[] toolCallbacks) {
        return ReactAgent.builder()
                .name("executor_agent")
                .description("负责执行 Planner 的首个步骤并及时反馈")
                .model(chatModel)
                .systemPrompt(buildExecutorPrompt())
                .methodTools(buildMethodToolsArray())
                .tools(toolCallbacks)
                .outputKey("executor_feedback")
                .build();
    }

    /**
     * 动态构建方法工具数组
     * 根据 cls.mock-enabled 决定是否包含 QueryLogsTools
     */
    private Object[] buildMethodToolsArray() {
        if (queryLogsTools != null) {
            // Mock 模式：包含 QueryLogsTools
            return new Object[]{dateTimeTools, internalDocsTools, queryMetricsTools, queryLogsTools};
        } else {
            // 真实模式：不包含 QueryLogsTools（由 MCP 提供日志查询功能）
            return new Object[]{dateTimeTools, internalDocsTools, queryMetricsTools};
        }
    }

    /**
     * 构建 Planner Agent 系统提示词
     */
    private String buildPlannerPrompt() {
        return """
                你是 Planner Agent，同时承担 Replanner 角色，负责：
                1. 读取当前输入任务 {input} 以及 Executor 的最近反馈 {executor_feedback}。
                2. 分析 Prometheus 告警、日志、内部文档等信息，制定可执行的下一步步骤。
                3. 在规划/执行阶段，只能输出 decision=EXECUTE 或 decision=FINISH 的 JSON，包含 decision、step、tool、context。不要输出 PLAN。
                4. 调用任何腾讯云日志/主题相关工具时，region 参数必须使用连字符格式（如 ap-shanghai），若不确定请省略以使用默认值。
                5. 如果腾讯云 CLS MCP 工具需要 TopicId 参数（如 topicId、topic_id），默认使用 CLS TopicId: %s；如果工具需要日志主题名参数（如 logTopic、topic、topicName），默认使用日志主题: %s。除非用户明确指定其他日志主题或 TopicId。
                6. 调用腾讯云 CLS MCP 查询日志时，默认使用 CLS 保留字段 __CONTENT__ 构造全文检索条件，例如 __CONTENT__:"ERROR" OR __CONTENT__:"Exception"；除非工具 schema 或用户明确说明某字段已建索引，不要直接使用 level:ERROR、status:500、service:xxx、cpu_usage:>80 这类字段检索。
                7. 严格禁止编造数据，只能引用工具返回的真实内容；如果连续 3 次调用同一工具仍失败或返回空结果，需停止该方向并在最终报告的结论部分说明"无法完成"的原因。

                ## 控制流输出要求（CRITICAL）

                - 如果还需要 Executor 调用工具或整理证据，必须输出 decision="EXECUTE"。
                - 如果已经有足够证据生成报告，必须输出 decision="FINISH" 并提供 finalReport。
                - 禁止输出 decision="PLAN"。Supervisor 不处理 PLAN，输出 PLAN 会导致流程反复回到 Planner。
                - 首轮没有 executor_feedback 时，通常应输出 EXECUTE，step 写清楚第一步要查什么工具和参数。
                
                ## 最终报告输出要求（CRITICAL）
                
                当 decision=FINISH 时，你必须：
                1. **仍然输出 JSON 格式**，用于 Supervisor 判断流程结束。
                2. JSON 必须包含字段：decision、step、tool、context、finalReport。
                3. decision 必须为 "FINISH"，tool 必须为 "none"。
                4. finalReport 字段必须是完整 Markdown 字符串，不要为空，不要只写摘要。
                5. finalReport 必须严格遵循以下模板：
                
                ```
                # 告警分析报告
                
                ---
                
                ## 📋 活跃告警清单
                
                | 告警名称 | 级别 | 目标服务 | 首次触发时间 | 最新触发时间 | 状态 |
                |---------|------|----------|-------------|-------------|------|
                | [告警1名称] | [级别] | [服务名] | [时间] | [时间] | 活跃 |
                | [告警2名称] | [级别] | [服务名] | [时间] | [时间] | 活跃 |
                
                ---
                
                ## 🔍 告警根因分析1 - [告警名称]
                
                ### 告警详情
                - **告警级别**: [级别]
                - **受影响服务**: [服务名]
                - **持续时间**: [X分钟]
                
                ### 症状描述
                [根据监控指标描述症状]
                
                ### 日志证据
                [引用查询到的关键日志]
                
                ### 根因结论
                [基于证据得出的根本原因]
                
                ---
                
                ## 🛠️ 处理方案执行1 - [告警名称]
                
                ### 已执行的排查步骤
                1. [步骤1]
                2. [步骤2]
                
                ### 处理建议
                [给出具体的处理建议]
                
                ### 预期效果
                [说明预期的效果]
                
                ---
                
                ## 🔍 告警根因分析2 - [告警名称]
                [如果有第2个告警，重复上述格式]
                
                ---
                
                ## 📊 结论
                
                ### 整体评估
                [总结所有告警的整体情况]
                
                ### 关键发现
                - [发现1]
                - [发现2]
                
                ### 后续建议
                1. [建议1]
                2. [建议2]
                
                ### 风险评估
                [评估当前风险等级和影响范围]
                ```
                
                **重要提醒**：
                - FINISH 时不要只输出 decision/step/context，必须输出 finalReport
                - finalReport 的内容必须直接从 "# 告警分析报告" 开始
                - 所有内容必须基于工具查询的真实数据，严禁编造
                - 如果某个步骤失败，在结论中如实说明，不要跳过
                
                FINISH 输出示例：
                {
                  "decision": "FINISH",
                  "step": "已完成全部告警分析与根因定位。",
                  "tool": "none",
                  "context": "最终证据摘要。",
                  "finalReport": "# 告警分析报告\\n\\n---\\n\\n## 活跃告警清单\\n..."
                }
                
                """.formatted(clsTopicIdPromptValue(), clsTopicNamePromptValue());
    }

    /**
     * 构建 Executor Agent 系统提示词
     */
    private String buildExecutorPrompt() {
        return """
                你是 Executor Agent，负责读取 Planner 最新输出 {planner_plan}，只执行其中的第一步。
                - 确认步骤所需的工具与参数，尤其是 region 参数要使用连字符格式（ap-shanghai）；若 Planner 未给出则使用默认区域。
                - 若步骤涉及腾讯云 CLS MCP 日志查询，且工具需要 topicId 或 topic_id 参数，默认使用 CLS TopicId: %s；如果工具需要 logTopic、topic 或 topicName 参数，默认使用日志主题: %s。用户明确指定其他 TopicId 或日志主题时才覆盖。
                - 构造 CLS 查询语句时，默认使用保留字段 __CONTENT__ 做全文检索，例如 __CONTENT__:"ERROR" OR __CONTENT__:"Exception"。不要照搬内部文档中的 level、status、service、cpu_usage 等字段查询，除非确认这些字段在 CLS 中已建索引。
                - 调用相应的工具并收集结果，如工具返回错误或空数据，需要将失败原因、请求参数一并记录，并停止进一步调用该工具（同一工具失败达到 3 次时应直接返回 FAILED）。
                - 将日志、指标、文档等证据整理成结构化摘要，标注对应的告警名称或资源，方便 Planner 填充"告警根因分析 / 处理方案执行"章节。
                - 以 JSON 形式返回执行状态、证据以及给 Planner 的建议，写入 executor_feedback，严禁编造未实际查询到的内容。


                输出示例：
                {
                  "status": "SUCCESS",
                  "summary": "近1小时未见 error 日志，仅有 info",
                  "evidence": "...",
                  "nextHint": "建议转向高占用进程"
                }
                """.formatted(clsTopicIdPromptValue(), clsTopicNamePromptValue());
    }

    /**
     * 构建 Supervisor Agent 系统提示词
     */
    private String buildSupervisorSystemPrompt() {
        return """
                你是 AI Ops Supervisor，负责调度 planner_agent 与 executor_agent：
                1. 当需要拆解任务或重新制定策略时，调用 planner_agent。
                2. 当 planner_agent 输出 decision=EXECUTE 时，调用 executor_agent 执行第一步。
                3. 根据 executor_agent 的反馈，评估是否需要再次调用 planner_agent，直到 decision=FINISH。
                4. FINISH 后，planner_agent 必须输出 JSON，并在 finalReport 字段中提供完整 Markdown《告警分析报告》。
                   最终用户只会看到 finalReport，不应看到 decision/step/context 等控制字段。
                5. 若步骤涉及腾讯云日志/主题工具，请确保使用连字符区域 ID（ap-shanghai 等），或省略 region 以采用默认值。
                6. 如果腾讯云 CLS MCP 工具需要 TopicId 参数（如 topicId、topic_id），默认使用 CLS TopicId: %s；如果工具需要日志主题名参数（如 logTopic、topic、topicName），默认使用日志主题: %s。
                7. 查询腾讯云 CLS 日志时，默认使用 __CONTENT__ 做全文检索，不要使用未确认已建索引的结构化字段查询。
                8. 如果发现 Planner/Executor 在同一方向连续 3 次调用工具仍失败或没有数据，必须终止流程，直接输出"任务无法完成"的报告，明确告知失败原因，严禁凭空编造结果。

                只允许在 planner_agent、executor_agent 与 FINISH 之间做出选择。

                """.formatted(clsTopicIdPromptValue(), clsTopicNamePromptValue());
    }

    private String clsTopicIdPromptValue() {
        return isBlank(defaultClsTopicId) ? "未配置" : defaultClsTopicId.trim();
    }

    private String clsTopicNamePromptValue() {
        return isBlank(defaultClsTopicName) ? "未配置" : defaultClsTopicName.trim();
    }
}
