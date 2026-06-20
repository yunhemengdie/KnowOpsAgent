package org.yun.service;

import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.exception.GraphRunnerException;
import com.alibaba.cloud.ai.graph.agent.hook.skills.SkillsAgentHook;
import com.alibaba.cloud.ai.graph.skills.registry.classpath.ClasspathSkillRegistry;
import org.yun.document.DocumentContext;
import org.yun.intent.IntentRecognitionResult;
import org.yun.intent.IntentType;
import org.yun.agent.tool.DateTimeTools;
import org.yun.agent.tool.AcademicPaperReadingTools;
import org.yun.agent.tool.AcademicResearchTools;
import org.yun.agent.tool.AcademicSearchTools;
import org.yun.agent.tool.InternalDocsTools;
import org.yun.agent.tool.QueryLogsTools;
import org.yun.agent.tool.QueryMetricsTools;
import io.modelcontextprotocol.client.McpAsyncClient;
import io.modelcontextprotocol.client.McpSyncClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

/**
 * 聊天服务
 * 封装 ReactAgent 对话的公共逻辑，包括模型创建、系统提示词构建、Agent 配置等
 */
@Service
public class ChatService {

    private static final Logger logger = LoggerFactory.getLogger(ChatService.class);
    private final Object mcpInitializationMonitor = new Object();
    private volatile boolean mcpInitialized;

    @Autowired
    private InternalDocsTools internalDocsTools;

    @Autowired
    private DateTimeTools dateTimeTools;

    @Autowired
    private QueryMetricsTools queryMetricsTools;

    @Autowired
    private AcademicSearchTools academicSearchTools;

    @Autowired
    private AcademicPaperReadingTools academicPaperReadingTools;

    @Autowired
    private AcademicResearchTools academicResearchTools;

    @Autowired(required = false)  // Mock 模式下才注册，所以设置为 optional,真实环境通过mcp配置注入
    private QueryLogsTools queryLogsTools;

    @Autowired(required = false)
    private ToolCallbackProvider tools;

    @Autowired(required = false)
    private List<McpAsyncClient> mcpAsyncClients;

    @Autowired(required = false)
    private List<McpSyncClient> mcpSyncClients;

    @Autowired
    private LlmChatModelFactory llmChatModelFactory;

    @Value("${spring.ai.mcp.client.initialized:true}")
    private boolean mcpAutoInitialized;

    @Value("${spring.ai.mcp.client.enabled:true}")
    private boolean mcpClientEnabled;

    @Value("${spring.ai.mcp.client.sse.connections.tencent-cls.sse-endpoint:}")
    private String tencentClsMcpSseEndpoint;

    @Value("${cls.topic-id:}")
    private String defaultClsTopicId;

    @Value("${cls.topic-name:web-server-log}")
    private String defaultClsTopicName;

    @Value("${title-summary.model}")
    private String titleSummaryModel;

    @Value("${llm.provider}")
    private String llmProvider;

    @Value("${chat.model}")
    private String standardChatModelName;

    @Value("${openai.chat.model}")
    private String openAiStandardChatModelName;

    @Value("${academic-search.skills-path:skills}")
    private String skillsClasspathPath;

    /**
     * 创建 ChatModel
     * @param modelName 模型名称
     * @param temperature 控制随机性 (0.0-1.0)
     * @param maxToken 最大输出长度
     * @param topP 核采样参数
     */
    public ChatModel createChatModel(String modelName, double temperature, int maxToken, double topP) {
        return llmChatModelFactory.createChatModel(modelName, temperature, maxToken, topP);
    }

    public ChatModel createChatModel(double temperature, int maxToken, double topP) {
        return createChatModel(activeStandardChatModelName(), temperature, maxToken, topP);
    }

    /**
     * 创建标准对话 ChatModel（默认参数）
     */
    public ChatModel createStandardChatModel() {
        return createChatModel(0.7, 2000, 0.9);
    }

    public String getStandardChatModelName() {
        return activeStandardChatModelName();
    }

    private String activeStandardChatModelName() {
        if ("openai".equalsIgnoreCase(llmProvider) && openAiStandardChatModelName != null
                && !openAiStandardChatModelName.isBlank()) {
            return openAiStandardChatModelName;
        }
        return standardChatModelName;
    }

    public String generateConversationTitle(String content) {
        ChatModel titleModel = createChatModel(titleSummaryModel, 0.2, 64, 0.8);

        String prompt = """
                请为下面这轮对话生成一个简洁中文标题。
                要求：4到20个中文字符；不要解释；不要引号；不要换行；不要句号。

                用户问题：
                %s
                """.formatted(content);
        String title = titleModel.call(prompt);
        return sanitizeTitle(title, content);
    }

    private String sanitizeTitle(String title, String fallbackContent) {
        String sanitized = title == null ? "" : title
                .replace("\r", "")
                .replace("\n", "")
                .replace("\"", "")
                .replace("“", "")
                .replace("”", "")
                .trim();
        if (sanitized.endsWith("。") || sanitized.endsWith(".") || sanitized.endsWith("，") || sanitized.endsWith(",")) {
            sanitized = sanitized.substring(0, sanitized.length() - 1).trim();
        }
        if (sanitized.isBlank()) {
            sanitized = fallbackContent == null ? "新对话" : fallbackContent.trim();
        }
        return sanitized.length() > 20 ? sanitized.substring(0, 20) : sanitized;
    }

    /**
     * 构建系统提示词（包含历史消息）
     * @param history 历史消息列表
     * @return 完整的系统提示词
     */
    public String buildSystemPrompt(List<Map<String, String>> history) {
        return buildSystemPrompt(history, null);
    }

    public String buildSystemPrompt(List<Map<String, String>> history, IntentRecognitionResult intentRecognitionResult) {
        return buildSystemPrompt(history, intentRecognitionResult, false);
    }

    public String buildSystemPrompt(List<Map<String, String>> history,
                                    IntentRecognitionResult intentRecognitionResult,
                                    boolean evaluationMode) {
        return buildSystemPrompt(history, intentRecognitionResult, evaluationMode, DocumentContext.empty());
    }

    public String buildSystemPrompt(List<Map<String, String>> history,
                                    IntentRecognitionResult intentRecognitionResult,
                                    boolean evaluationMode,
                                    DocumentContext documentContext) {
        StringBuilder systemPromptBuilder = new StringBuilder();
        DocumentContext safeDocumentContext = documentContext == null ? DocumentContext.empty() : documentContext;
        
        // 基础系统提示
        systemPromptBuilder.append("你是一个专业的智能助手，可以获取当前时间、查询天气信息、搜索内部文档知识库，以及查询 Prometheus 告警信息。\n");
        systemPromptBuilder.append("当用户询问时间相关问题时，使用 getCurrentDateTime 工具。\n");
        systemPromptBuilder.append("当用户需要查询公司内部文档、流程、最佳实践、技术指南、故障等级、告警处理、应急响应、SLA、OnCall 流程或运维处置步骤时，必须优先使用 queryInternalDocs 工具。\n");
        systemPromptBuilder.append("调用 queryInternalDocs 时，query 参数必须是可独立检索的完整问题；如用户说“它”“这个”“刚才那个”，请结合历史补全服务名、告警名、时间范围和要查询的文档主题。\n");
        systemPromptBuilder.append("对于 Service Unavailable、HTTP 503、P0/P1、故障分级、响应时限、恢复流程这类问题，即使用户没有明确说“查文档”，也要先调用 queryInternalDocs 检索内部规范。\n");
        systemPromptBuilder.append("使用 queryInternalDocs 的结果回答时，直接综合文档内容作答，不要在正文中输出 [1]、[2] 这类引用编号，也不要在末尾追加“来源：”列表；系统会在回答下方单独展示引用文档。\n");
        systemPromptBuilder.append("使用 queryInternalDocs 的结果回答内部文档问题时，只能使用工具返回内容中明确出现的事实；不要用通用经验或最佳实践补充文档未提供的配置、参数、联系人、阈值、地域、日志主题或查询条件。\n");
        systemPromptBuilder.append("如果用户询问工具参数、配置项、联系人、阈值、地域、日志主题或查询条件，请优先用简短要点列出检索结果中的原文事实；缺失的字段要说明内部文档未提供，不要猜测。\n");
        systemPromptBuilder.append("如果 queryInternalDocs 返回 no_results 或 no_confident_results，请说明未检索到可靠内部文档依据，不要编造内部流程。\n");
        systemPromptBuilder.append("当用户需要查询 Prometheus 告警、监控指标或系统告警状态时，使用 queryPrometheusAlerts 工具。\n");
        systemPromptBuilder.append("当用户需要查询腾讯云日志时，请调用腾讯云mcp服务查询，默认查询地域 ap-shanghai，默认查询时间范围为近一个月。\n");
        systemPromptBuilder.append("如果腾讯云 CLS MCP 工具需要 TopicId 参数（如 topicId、topic_id），默认使用 CLS TopicId: ")
                .append(clsTopicIdPromptValue())
                .append("。如果工具需要日志主题名参数（如 logTopic、topic、topicName），默认使用日志主题: ")
                .append(clsTopicNamePromptValue())
                .append("。除非用户明确指定其他日志主题或 TopicId。\n\n");

        if (evaluationMode) {
            appendEvaluationModePrompt(systemPromptBuilder);
        }

        appendDocumentContextPrompt(systemPromptBuilder, safeDocumentContext);
        appendIntentRoutingContext(systemPromptBuilder, intentRecognitionResult, evaluationMode, safeDocumentContext);
        
        // 添加历史消息
        if (!history.isEmpty()) {
            systemPromptBuilder.append("--- 对话历史 ---\n");
            for (Map<String, String> msg : history) {
                String role = msg.get("role");
                String content = msg.get("content");
                if ("user".equals(role)) {
                    systemPromptBuilder.append("用户: ").append(content).append("\n");
                } else if ("assistant".equals(role)) {
                    systemPromptBuilder.append("助手: ").append(content).append("\n");
                }
            }
            systemPromptBuilder.append("--- 对话历史结束 ---\n\n");
        }
        
        systemPromptBuilder.append("请基于以上对话历史，回答用户的新问题。");
        
        return systemPromptBuilder.toString();
    }

    private void appendDocumentContextPrompt(StringBuilder systemPromptBuilder, DocumentContext documentContext) {
        if (documentContext == null || !documentContext.hasSessionDocuments()) {
            return;
        }
        systemPromptBuilder.append("--- 当前会话上传文档 ---\n");
        systemPromptBuilder.append(documentContext.toPromptText()).append("\n");
        if (documentContext.hasSearchableDocuments()) {
            systemPromptBuilder.append("若用户问题可能指向当前上传文档，优先调用 queryInternalDocs；检索范围已绑定当前 conversationId。\n");
        }
        systemPromptBuilder.append("--- 当前会话上传文档结束 ---\n\n");
    }

    private void appendEvaluationModePrompt(StringBuilder systemPromptBuilder) {
        systemPromptBuilder.append("""
                --- RAGAS 评估模式 ---
                当前请求处于 evaluationMode=true。优先保证答案与内部文档检索证据和用户问题精确对齐。
                内部文档类问题只基于 queryInternalDocs 的返回内容回答；除非用户明确询问“当前告警、实时状态、现在有哪些告警”，不要调用或混入 Prometheus 当前状态。
                回答必须与用户问题使用同一种语言；英文问题用英文回答，中文问题用中文回答。
                禁止输出 emoji、寒暄、引用编号、来源列表、未被问题要求的完整手册或背景扩展。
                单事实问题控制在 1 到 5 条简短要点；多步骤问题只输出用户问题要求的关键步骤。
                不主动追加验证标准、联系方式、长期优化、预防措施或实时状态，除非用户问题明确要求。
                如果用户询问联系人、阈值、日志主题、查询条件、配置项、触发条件或工具参数，只列出检索内容中的原文事实；缺失时写“内部文档未提供”。
                如果用户拼写了 qeury_logs 等近似工具名，按 query_logs 理解，但输出使用内部文档中的标准工具名。
                --- RAGAS 评估模式结束 ---

                """);
    }

    private void appendIntentRoutingContext(StringBuilder systemPromptBuilder,
                                            IntentRecognitionResult result,
                                            boolean evaluationMode) {
        appendIntentRoutingContext(systemPromptBuilder, result, evaluationMode, DocumentContext.empty());
    }

    private void appendIntentRoutingContext(StringBuilder systemPromptBuilder,
                                            IntentRecognitionResult result,
                                            boolean evaluationMode,
                                            DocumentContext documentContext) {
        if (result == null) {
            return;
        }

        IntentType intentType = result.getIntentType();
        boolean hasSessionDocuments = documentContext != null && documentContext.hasSessionDocuments();
        systemPromptBuilder.append("--- 意图识别结果 ---\n");
        systemPromptBuilder.append("intent: ").append(result.getIntent()).append("\n");
        systemPromptBuilder.append("secondaryIntents: ").append(result.getSecondaryIntents()).append("\n");
        systemPromptBuilder.append("related: ").append(result.isRelated()).append("\n");
        systemPromptBuilder.append("confidence: ").append(result.getConfidence()).append("\n");
        systemPromptBuilder.append("reasoning: ").append(result.getReasoning()).append("\n");
        if (result.getEntities() != null) {
            systemPromptBuilder.append("entities: ")
                    .append("service=").append(result.getEntities().getService()).append(", ")
                    .append("alertName=").append(result.getEntities().getAlertName()).append(", ")
                    .append("logTopic=").append(result.getEntities().getLogTopic()).append(", ")
                    .append("timeRange=").append(result.getEntities().getTimeRange()).append(", ")
                    .append("metricName=").append(result.getEntities().getMetricName()).append(", ")
                    .append("namespace=").append(result.getEntities().getNamespace()).append(", ")
                    .append("instance=").append(result.getEntities().getInstance()).append("\n");
        }
        systemPromptBuilder.append("--- 意图路由策略 ---\n");
        switch (intentType) {
            case INTERNAL_DOCS -> systemPromptBuilder.append("当前问题识别为内部文档/规范查询。优先调用 queryInternalDocs 检索内部知识库，再基于检索结果回答。\n");
            case METRICS_ALERTS -> systemPromptBuilder.append("当前问题识别为监控告警/指标查询。优先调用 queryPrometheusAlerts 获取当前告警或指标状态；如用户同时要求原因分析，再补充日志和文档证据。\n");
            case LOG_QUERY -> systemPromptBuilder.append("当前问题识别为日志查询。优先调用 queryLogs 或可用的腾讯云 CLS MCP 日志工具；如工具需要 TopicId 参数，默认使用 ")
                    .append(clsTopicIdPromptValue())
                    .append("；如工具需要日志主题名参数，默认使用 ")
                    .append(clsTopicNamePromptValue())
                    .append("；只汇总日志证据，不要无依据推断根因。\n");
            case AIOPS_DIAGNOSIS -> systemPromptBuilder.append("""
                    当前问题识别为运维诊断分析。请按多工具协作策略执行：
                    1. 先调用 queryPrometheusAlerts 获取当前告警和受影响对象。
                    2. 再围绕相关服务、实例、告警名或时间范围调用 queryLogs 或可用的腾讯云 CLS MCP 日志工具。
                    3. 再调用 queryInternalDocs 检索服务不可用、故障等级、应急响应、SLA、OnCall 或相关处置规范。
                    4. 最后综合告警、日志和内部文档给出根因判断、证据链、处置步骤和未确认风险。
                    如果某个工具不可用或无结果，明确说明证据缺口，不要编造。
                    """);
            case ACADEMIC_SEARCH -> systemPromptBuilder.append("""
                    当前问题识别为学术论文相关请求。
                    如果用户是在做多篇论文 related work、survey、方法对比、数据集/指标对比，请优先读取 academic-research-workflow skill，并按该 skill 调用 startAcademicResearchWorkflow。
                    多篇论文的方法演进、证据表、跨论文数据集或指标比较也属于 academic-research-workflow skill。
                    如果用户只是普通查找、推荐或检索论文，请通过 SkillsAgentHook/read_skill 读取 academic-search skill，按 skill 说明调用 searchAcademicPapers。
                    如果用户是在阅读、精读、deep-read、分析某一篇论文，或要求“精读第 N 篇”，请读取 academic-paper-reading skill，并按该 skill 决定是否先搜索、展示候选或调用 readAcademicPaperFromLastSearch。
                    默认检索 5-8 篇、最多 8 篇、优先近 5 年的相关论文；如果用户指定数量、年份或方向，以用户要求为准。
                    如果用户明确要求“一篇”、one representative paper 或 single paper，调用 searchAcademicPapers 时传 maxResults=1，并只展示返回的一篇。
                    回答只能基于 searchAcademicPapers 返回的标题、作者、年份、链接和摘要级信息给出摘要级指导；不要编造论文信息，不要声称已阅读 PDF 全文。
                    如果用户明确选择“第 N 篇”，可以通过 academic-paper-reading skill 调用 readAcademicPaperFromLastSearch；arXiv PDF 和 OpenAlex 明确提供的开放 PDF 可进入 MinerU 全文精读，只有工具返回 fullTextRead=true 时才可声称基于全文精读。
                    如果用户通过标题、DOI、arXiv ID、URL、PDF URL、关键词或自然语言描述要求精读某篇论文，必须先展示候选编号让用户确认；不要自动调用 readAcademicPaperFromLastSearch。
                    """);
            case TIME_QUERY -> systemPromptBuilder.append("当前问题识别为时间查询。优先调用 getCurrentDateTime 工具。\n");
            case GENERAL_CHAT -> {
                if (hasSessionDocuments) {
                    systemPromptBuilder.append("当前问题识别为通用问答或非运维相关问题；若问题与当前上传文档无关，可按通用问答处理。\n");
                } else {
                    systemPromptBuilder.append("当前问题识别为通用问答或非运维相关问题。不要强制调用内部文档、告警或日志工具，除非用户后续明确要求。\n");
                }
            }
        }
        if (evaluationMode) {
            systemPromptBuilder.append("evaluationMode=true 时，若问题包含内部文档/规范/告警处理知识查询，优先按内部文档问答处理；不要为了补充信息主动调用实时告警或日志查询工具。\n");
        }
        appendSecondaryIntentStrategy(systemPromptBuilder, result, evaluationMode);
        systemPromptBuilder.append("--- 意图路由策略结束 ---\n\n");
    }

    private void appendSecondaryIntentStrategy(StringBuilder systemPromptBuilder,
                                               IntentRecognitionResult result,
                                               boolean evaluationMode) {
        List<IntentType> secondaryIntentTypes = result.getSecondaryIntentTypes();
        if (secondaryIntentTypes.isEmpty()) {
            return;
        }

        if (evaluationMode) {
            if (secondaryIntentTypes.contains(IntentType.INTERNAL_DOCS)) {
                systemPromptBuilder.append("evaluationMode=true 且包含内部文档次要意图时，只调用 queryInternalDocs 补充规范依据，不主动调用实时工具。\n");
            }
            return;
        }

        systemPromptBuilder.append("当前问题包含次要意图，需要多工具配合完成：")
                .append(result.getSecondaryIntents()).append("\n");
        if (result.getIntentType() == IntentType.METRICS_ALERTS && secondaryIntentTypes.contains(IntentType.INTERNAL_DOCS)) {
            systemPromptBuilder.append("请先调用 queryPrometheusAlerts 获取告警列表，再调用 queryInternalDocs 查询相关告警含义、故障等级或处置规范，最后同时回答“有哪些告警”和“这些告警是什么意思”。\n");
        }
        if (secondaryIntentTypes.contains(IntentType.LOG_QUERY)) {
            systemPromptBuilder.append("如次要意图包含日志查询，请在已有告警或服务信息基础上调用 queryLogs 或可用 CLS MCP 日志工具补充证据。\n");
        }
        if (secondaryIntentTypes.contains(IntentType.INTERNAL_DOCS) && result.getIntentType() != IntentType.METRICS_ALERTS) {
            systemPromptBuilder.append("如次要意图包含内部文档，请调用 queryInternalDocs 补充内部规范依据。\n");
        }
    }

    /**
     * 动态构建方法工具数组
     * 根据 cls.mock-enabled 决定是否包含 QueryLogsTools
     */
    public Object[] buildMethodToolsArray() {
        return buildMethodToolsArray(null);
    }

    public Object[] buildMethodToolsArray(String assistantMessageId) {
        return buildMethodToolsArray(assistantMessageId, RewriteContext.empty());
    }

    public Object[] buildMethodToolsArray(String assistantMessageId, RewriteContext rewriteContext) {
        return buildMethodToolsArray(assistantMessageId, rewriteContext, false);
    }

    public Object[] buildMethodToolsArray(String assistantMessageId,
                                          RewriteContext rewriteContext,
                                          boolean evaluationMode) {
        return buildMethodToolsArray(assistantMessageId, rewriteContext, evaluationMode, null);
    }

    public Object[] buildMethodToolsArray(String assistantMessageId,
                                          RewriteContext rewriteContext,
                                          boolean evaluationMode,
                                          String conversationId) {
        InternalDocsTools docsTools = internalDocsTools;

        // 绑定 assistantMessageId + rewriteContext
        if (assistantMessageId != null && !assistantMessageId.isBlank()) {
            docsTools = docsTools.bindContext(assistantMessageId, rewriteContext);
        }

        // 绑定会话隔离作用域
        if (conversationId != null && !conversationId.isBlank()) {
            docsTools = docsTools.scopedToConversation(conversationId);
        }

        if (evaluationMode) {
            return new Object[]{dateTimeTools, docsTools};
        }
        if (queryLogsTools != null) {
            // Mock 模式：包含 QueryLogsTools
            return new Object[]{dateTimeTools, docsTools, queryMetricsTools, queryLogsTools};
        } else {
            // 真实模式：不包含 QueryLogsTools（由 MCP 提供日志查询功能）
            return new Object[]{dateTimeTools, docsTools, queryMetricsTools};
        }
    }

    /**
     * 获取工具回调列表，mcp服务提供的工具
     */
    public ToolCallback[] getToolCallbacks() {
        if (!mcpClientEnabled) {
            logger.info("MCP client is disabled. Set MCP_CLIENT_ENABLED=true and MCP_TENCENT_CLS_SSE_ENDPOINT to enable it.");
            return new ToolCallback[0];
        }

        if (!hasValidTencentClsMcpEndpoint()) {
            logger.warn("Tencent CLS MCP SSE endpoint is not configured. Set MCP_TENCENT_CLS_SSE_ENDPOINT to the SSE URL path copied from Tencent Cloud MCP Marketplace.");
            return new ToolCallback[0];
        }

        if (tools == null) {
            logger.warn("MCP ToolCallbackProvider is not available. Falling back to local method tools only.");
            return new ToolCallback[0];
        }

        try {
            initializeMcpClientsIfNecessary();
            ToolCallback[] toolCallbacks = tools.getToolCallbacks();
            return toolCallbacks == null ? new ToolCallback[0] : toolCallbacks;
        } catch (Exception e) {
            logger.warn("Failed to load MCP tool callbacks. Falling back to local method tools only: {}", e.getMessage());
            return new ToolCallback[0];
        }
    }

    private boolean hasValidTencentClsMcpEndpoint() {
        return tencentClsMcpSseEndpoint != null
                && ("/sse".equals(tencentClsMcpSseEndpoint) || tencentClsMcpSseEndpoint.startsWith("/sse/"))
                && !tencentClsMcpSseEndpoint.contains("replace-with-real-endpoint");
    }

    private void initializeMcpClientsIfNecessary() {
        if (mcpAutoInitialized || mcpInitialized) {
            return;
        }

        synchronized (mcpInitializationMonitor) {
            if (mcpInitialized) {
                return;
            }

            if (mcpAsyncClients != null) {
                for (McpAsyncClient client : mcpAsyncClients) {
                    client.initialize().block();
                }
            }

            if (mcpSyncClients != null) {
                for (McpSyncClient client : mcpSyncClients) {
                    client.initialize();
                }
            }

            mcpInitialized = true;
            logger.info("MCP clients initialized lazily.");
        }
    }

    /**
     * 记录可用工具列表：mcp服务提供的工具
     */
    public void logAvailableTools() {
        ToolCallback[] toolCallbacks = getToolCallbacks();
        logger.info("可用工具列表:");
        for (ToolCallback toolCallback : toolCallbacks) {
            logger.info(">>> {}", toolCallback.getToolDefinition().name());
        }
    }

    /**
     * 创建 ReactAgent
     * @param chatModel 聊天模型
     * @param systemPrompt 系统提示词
     * @return 配置好的 ReactAgent
     */
    public ReactAgent createReactAgent(ChatModel chatModel, String systemPrompt) {
        return createReactAgent(chatModel, systemPrompt, null);
    }

    public ReactAgent createReactAgent(ChatModel chatModel, String systemPrompt, String assistantMessageId) {
        return createReactAgent(chatModel, systemPrompt, assistantMessageId, RewriteContext.empty());
    }

    public ReactAgent createReactAgent(ChatModel chatModel, String systemPrompt,
                                       String assistantMessageId, RewriteContext rewriteContext) {
        return createReactAgent(chatModel, systemPrompt, assistantMessageId, rewriteContext, false);
    }

    public ReactAgent createReactAgent(ChatModel chatModel,
                                       String systemPrompt,
                                       String assistantMessageId,
                                       RewriteContext rewriteContext,
                                       boolean evaluationMode) {
        return createReactAgent(chatModel, systemPrompt, assistantMessageId, rewriteContext, evaluationMode, null);
    }

    public ReactAgent createReactAgent(ChatModel chatModel,
                                       String systemPrompt,
                                       String assistantMessageId,
                                       RewriteContext rewriteContext,
                                       boolean evaluationMode,
                                       String conversationId) {
        SkillsAgentHook skillsHook = buildSkillsHook(conversationId);
        return ReactAgent.builder()
                .name("intelligent_assistant")
                .model(chatModel)
                .systemPrompt(systemPrompt)
                .methodTools(buildMethodToolsArray(assistantMessageId, rewriteContext, evaluationMode, conversationId))
                .tools(evaluationMode ? new ToolCallback[0] : getToolCallbacks())
                .hooks(skillsHook)
                .build();
    }

    SkillsAgentHook buildSkillsHook() {
        return buildSkillsHook(null);
    }

    SkillsAgentHook buildSkillsHook(String conversationId) {
        ClasspathSkillRegistry skillRegistry = ClasspathSkillRegistry.builder()
                .classpathPath(skillsClasspathPath)
                .basePath("skills")
                .autoLoad(true)
                .build();

        AcademicSearchTools scopedAcademicTools = conversationId == null || conversationId.isBlank()
                ? academicSearchTools
                : academicSearchTools.scopedToConversation(conversationId);
        AcademicPaperReadingTools scopedAcademicPaperReadingTools = conversationId == null || conversationId.isBlank()
                ? academicPaperReadingTools
                : academicPaperReadingTools.scopedToConversation(conversationId);
        AcademicResearchTools scopedAcademicResearchTools = conversationId == null || conversationId.isBlank()
                ? academicResearchTools
                : academicResearchTools.scopedToConversation(conversationId);

        ToolCallback[] academicSearchToolCallbacks = MethodToolCallbackProvider.builder()
                .toolObjects(scopedAcademicTools)
                .build()
                .getToolCallbacks();
        ToolCallback[] academicPaperReadingToolCallbacks = MethodToolCallbackProvider.builder()
                .toolObjects(scopedAcademicPaperReadingTools)
                .build()
                .getToolCallbacks();
        ToolCallback[] academicResearchToolCallbacks = MethodToolCallbackProvider.builder()
                .toolObjects(scopedAcademicResearchTools)
                .build()
                .getToolCallbacks();

        Map<String, List<org.springframework.ai.tool.ToolCallback>> groupedTools = new LinkedHashMap<>();
        groupedTools.put("academic-search", Arrays.asList(academicSearchToolCallbacks));
        groupedTools.put("academic-paper-reading", Arrays.asList(academicPaperReadingToolCallbacks));
        groupedTools.put("academic-research-workflow", Arrays.asList(academicResearchToolCallbacks));

        return SkillsAgentHook.builder()
                .skillRegistry(skillRegistry)
                .autoReload(false)
                .groupedTools(groupedTools)
                .build();
    }

    private String clsTopicIdPromptValue() {
        return defaultClsTopicId == null || defaultClsTopicId.isBlank() ? "未配置" : defaultClsTopicId.trim();
    }

    private String clsTopicNamePromptValue() {
        return defaultClsTopicName == null || defaultClsTopicName.isBlank() ? "未配置" : defaultClsTopicName.trim();
    }

    /**
     * 执行 ReactAgent 对话（非流式）
     * @param agent ReactAgent 实例
     * @param question 用户问题
     * @return AI 回复
     */
    public String executeChat(ReactAgent agent, String question) throws GraphRunnerException {
        logger.info("执行 ReactAgent.call() - 自动处理工具调用");
        var response = agent.call(question);
        String answer = response.getText();
        logger.info("ReactAgent 对话完成，答案长度: {}", answer.length());
        return answer;
    }
}
