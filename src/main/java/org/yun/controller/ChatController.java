package org.yun.controller;

import com.alibaba.cloud.ai.graph.NodeOutput;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.streaming.OutputType;
import com.alibaba.cloud.ai.graph.streaming.StreamingOutput;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Getter;
import lombok.Setter;
import org.yun.chat.dto.ChatMessageResponse;
import org.yun.chat.dto.RagReferenceResponse;
import org.yun.dto.AIOpsRequest;
import org.yun.chat.entity.ChatConversation;
import org.yun.chat.entity.ChatMessage;
import org.yun.chat.service.ChatConversationService;
import org.yun.chat.service.ChatHistoryCacheService;
import org.yun.chat.service.ChatMessageService;
import org.yun.chat.service.ChatReferenceResponseAssembler;
import org.yun.chat.service.ChatReferenceCollector;
import org.yun.document.DocumentContext;
import org.yun.document.constant.DocumentStatus;
import org.yun.document.entity.KnowledgeDocument;
import org.yun.document.event.DocumentCleanupRequestedEvent;
import org.yun.intent.IntentRecognitionResult;
import org.yun.intent.IntentRecognitionService;
import org.yun.service.AiOpsService;
import org.yun.service.ChatService;
import org.yun.service.RewriteContext;
import org.yun.document.service.KnowledgeDocumentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@RestController
@RequestMapping("/api")
public class ChatController {

    private static final Logger logger = LoggerFactory.getLogger(ChatController.class);
    private static final int MAX_WINDOW_SIZE = 6;
    private static final String DEFAULT_USER_ID = "user_001";
    private static final String DEFAULT_AIOPS_MODE = "standard";
    private static final int DEFAULT_AIOPS_RELATIVE_MINUTES = 15;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Autowired
    private AiOpsService aiOpsService;

    @Autowired
    private ChatService chatService;

    @Autowired
    private ChatConversationService chatConversationService;

    @Autowired
    private ChatMessageService chatMessageService;

    @Autowired
    private ChatReferenceCollector chatReferenceCollector;

    @Autowired
    private ChatReferenceResponseAssembler chatReferenceResponseAssembler;

    @Autowired
    private IntentRecognitionService intentRecognitionService;

    @Autowired
    private ChatHistoryCacheService chatHistoryCacheService;

    @Autowired
    private KnowledgeDocumentService knowledgeDocumentService;

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    private final ExecutorService executor = Executors.newCachedThreadPool();

    @PostMapping("/chat")
    public ResponseEntity<ApiResponse<ChatResponse>> chat(@RequestBody ChatRequest request) {
        ConversationContext context = null;
        try {
            if (isBlank(request.getQuestion())) {
                return ResponseEntity.ok(ApiResponse.success(ChatResponse.error("问题内容不能为空")));
            }

            context = prepareConversation(request);
            chatReferenceCollector.start(context.assistantMessageId());
            List<ChatMessage.RagReference> references;
            String fullAnswer;
            try {
                ChatModel chatModel = chatService.createStandardChatModel();
                chatService.logAvailableTools();
                IntentRecognitionResult intentRecognitionResult =
                        intentRecognitionService.recognize(
                                request.getQuestion(), context.history(), context.documentContext());
                String systemPrompt = chatService.buildSystemPrompt(
                        context.history(), intentRecognitionResult, context.evaluationMode(),
                        context.documentContext());
                ReactAgent agent = chatService.createReactAgent(chatModel, systemPrompt, context.assistantMessageId(),
                        RewriteContext.from(context.history(), intentRecognitionResult), context.evaluationMode(),
                        context.conversationId());
                fullAnswer = chatService.executeChat(agent, request.getQuestion());
                references = chatReferenceCollector.finish(context.assistantMessageId());
            } catch (Exception e) {
                chatReferenceCollector.clear(context.assistantMessageId());
                throw e;
            }

            chatMessageService.updateAssistantMessage(context.assistantMessageId(), fullAnswer, references,
                    estimateTokenCount(fullAnswer), chatService.getStandardChatModelName());
            refreshHistoryCache(context, request.getQuestion(), fullAnswer);
            chatConversationService.touchConversation(context.conversationId());
            return ResponseEntity.ok(ApiResponse.success(
                    ChatResponse.success(fullAnswer, context.conversationId(), hydrateReferences(references))));
        } catch (Exception e) {
            if (context != null) {
                chatHistoryCacheService.deleteHistory(context.conversationId());
            }
            logger.error("对话失败", e);
            return ResponseEntity.ok(ApiResponse.success(ChatResponse.error(e.getMessage())));
        }
    }

    @PostMapping(value = "/chat_stream", produces = "text/event-stream;charset=UTF-8")
    public SseEmitter chatStream(@RequestBody ChatRequest request) {
        SseEmitter emitter = new SseEmitter(300000L);

        if (isBlank(request.getQuestion())) {
            try {
                emitter.send(SseEmitter.event().name("message")
                        .data(SseMessage.error("问题内容不能为空"), MediaType.APPLICATION_JSON));
                emitter.complete();
            } catch (IOException e) {
                emitter.completeWithError(e);
            }
            return emitter;
        }

        executor.execute(() -> {
            ConversationContext context = null;
            try {
                context = prepareConversation(request);
                chatReferenceCollector.start(context.assistantMessageId());
                ConversationContext callbackContext = context;
                chatReferenceCollector.onReference(context.assistantMessageId(), references -> {
                    try {
                        if (!references.isEmpty()) {
                            emitter.send(SseEmitter.event().name("message")
                                    .data("[REFERENCE]:" + OBJECT_MAPPER.writeValueAsString(hydrateReferences(references))));
                        }
                    } catch (IOException e) {
                        logger.warn("发送引用消息失败: assistantMessageId={}", callbackContext.assistantMessageId(), e);
                    }
                });

                emitter.send(SseEmitter.event().name("message")
                        .data(SseMessage.progress("正在识别您的意图..."), MediaType.APPLICATION_JSON));
                IntentRecognitionResult intentRecognitionResult =
                        intentRecognitionService.recognize(
                                request.getQuestion(), context.history(), context.documentContext());

                ChatModel chatModel = chatService.createStandardChatModel();
                chatService.logAvailableTools();
                String systemPrompt = chatService.buildSystemPrompt(
                        context.history(), intentRecognitionResult, context.evaluationMode(),
                        context.documentContext());
                ReactAgent agent = chatService.createReactAgent(chatModel, systemPrompt, context.assistantMessageId(),
                        RewriteContext.from(context.history(), intentRecognitionResult), context.evaluationMode(),
                        context.conversationId());
                StringBuilder fullAnswerBuilder = new StringBuilder();

                Flux<NodeOutput> stream = agent.stream(request.getQuestion());
                ConversationContext finalContext = context;
                stream.subscribe(
                        output -> handleStreamOutput(output, fullAnswerBuilder, emitter),
                        error -> handleStreamError(error, finalContext, emitter),
                        () -> handleStreamComplete(fullAnswerBuilder, finalContext, emitter)
                );
            } catch (Exception e) {
                if (context != null) {
                    chatReferenceCollector.clear(context.assistantMessageId());
                    chatHistoryCacheService.deleteHistory(context.conversationId());
                }
                logger.error("ReactAgent 对话初始化失败", e);
                try {
                    emitter.send(SseEmitter.event().name("message")
                            .data(SseMessage.error(e.getMessage()), MediaType.APPLICATION_JSON));
                } catch (IOException ex) {
                    logger.error("发送错误消息失败", ex);
                }
                emitter.completeWithError(e);
            }
        });

        return emitter;
    }

    @GetMapping("/chat/list")
    public ResponseEntity<ApiResponse<List<ChatConversation>>> listConversations(@RequestParam String userId) {
        return ResponseEntity.ok(ApiResponse.success(chatConversationService.getConversationsByUserId(userId)));
    }

    /**
     * 独立创建会话接口（供前端在上传文件前确保存在会话 ID）。
     */
    @PostMapping("/chat/create")
    public ResponseEntity<ApiResponse<String>> createConversation(@RequestBody CreateConversationRequest request) {
        String userId = isBlank(request.getUserId()) ? DEFAULT_USER_ID : request.getUserId().trim();
        String title = isBlank(request.getTitle()) ? "新对话" : request.getTitle().trim();
        String conversationId = chatConversationService.createConversation(userId, title);
        return ResponseEntity.ok(ApiResponse.success(conversationId));
    }

    @GetMapping("/chat/messages")
    public ResponseEntity<ApiResponse<List<ChatMessageResponse>>> listMessages(@RequestParam String conversationId) {
        return ResponseEntity.ok(ApiResponse.success(chatReferenceResponseAssembler.toMessageResponses(
                chatMessageService.getMessagesByConversationId(conversationId))));
    }

    @GetMapping("/chat/history")
    public ResponseEntity<ApiResponse<List<ChatMessageResponse>>> listHistory(@RequestParam String conversationId) {
        return listMessages(conversationId);
    }

    @DeleteMapping("/chat/{conversationId}")
    public ResponseEntity<ApiResponse<Boolean>> deleteConversation(@PathVariable String conversationId) {
        chatMessageService.deleteMessagesByConversationId(conversationId);
        chatHistoryCacheService.deleteHistory(conversationId);
        List<KnowledgeDocument> documents = markConversationDocumentsDeleting(conversationId);
        boolean deleted = chatConversationService.deleteConversation(conversationId);
        if (!documents.isEmpty()) {
            List<Long> documentIds = documents.stream().map(KnowledgeDocument::getDocId).toList();
            eventPublisher.publishEvent(new DocumentCleanupRequestedEvent(this, conversationId, documentIds));
        }
        return ResponseEntity.ok(ApiResponse.success(deleted));
    }

    @PostMapping("/chat/clear")
    public ResponseEntity<ApiResponse<String>> clearChatHistory(@RequestBody ClearRequest request) {
        String conversationId = request.getConversationId();
        if (isBlank(conversationId)) {
            return ResponseEntity.ok(ApiResponse.error("会话ID不能为空"));
        }
        chatMessageService.deleteMessagesByConversationId(conversationId);
        chatHistoryCacheService.deleteHistory(conversationId);
        chatConversationService.touchConversation(conversationId);
        return ResponseEntity.ok(ApiResponse.success("会话历史已清空"));
    }

    @GetMapping("/chat/session/{conversationId}")
    public ResponseEntity<ApiResponse<SessionInfoResponse>> getSessionInfo(@PathVariable String conversationId) {
        ChatConversation conversation = chatConversationService.getByConversationId(conversationId);
        if (conversation == null) {
            return ResponseEntity.ok(ApiResponse.error("会话不存在"));
        }
        int messagePairCount = chatMessageService.getMessagesByConversationId(conversationId).size() / 2;
        SessionInfoResponse response = new SessionInfoResponse();
        response.setSessionId(conversationId);
        response.setConversationId(conversationId);
        response.setTitle(conversation.getTitle());
        response.setMessagePairCount(messagePairCount);
        response.setCreateTime(conversation.getCreatedAt() == null ? null : conversation.getCreatedAt().toString());
        return ResponseEntity.ok(ApiResponse.success(response));
    }

    @PostMapping(value = "/ai_ops", produces = "text/event-stream;charset=UTF-8")
    public SseEmitter aiOps(@RequestBody(required = false) AIOpsRequest request) {
        SseEmitter emitter = new SseEmitter(600000L);

        executor.execute(() -> {
            AIOpsConversationContext context = null;
            try {
                context = prepareAIOpsConversation(request);
                AIOpsRequest normalizedRequest = context.request();
                logger.info("收到 AI 智能运维请求 - 启动多 Agent 协作流程, userId={}, conversationId={}, requestId={}, traceId={}, alertName={}, service={}, mode={}",
                        context.userId(), context.conversationId(), normalizedRequest.getRequestId(),
                        normalizedRequest.getTraceId(), normalizedRequest.getAlertName(),
                        normalizedRequest.getService(), normalizedRequest.getMode());

                ChatModel chatModel = chatService.createChatModel(0.3, 8000, 0.9);

                ToolCallback[] toolCallbacks = chatService.getToolCallbacks();
                emitter.send(SseEmitter.event().name("message").data(SseMessage.content("正在读取告警并拆解任务...\n")));

                Optional<OverAllState> overAllStateOptional = aiOpsService.executeAiOpsAnalysis(chatModel, toolCallbacks, normalizedRequest);
                if (overAllStateOptional.isEmpty()) {
                    String errorMessage = "多 Agent 编排未获取到有效结果";
                    chatMessageService.updateAssistantMessage(context.assistantMessageId(), errorMessage, List.of(),
                            estimateTokenCount(errorMessage), chatService.getStandardChatModelName(), context.metadata());
                    chatHistoryCacheService.deleteHistory(context.conversationId());
                    emitter.send(SseEmitter.event().name("message")
                            .data(SseMessage.error(errorMessage), MediaType.APPLICATION_JSON));
                    emitter.complete();
                    return;
                }

                Optional<String> finalReportOptional = aiOpsService.extractFinalReport(overAllStateOptional.get());
                String finalReportText;
                if (finalReportOptional.isPresent()) {
                    finalReportText = finalReportOptional.get();
                    emitter.send(SseEmitter.event().name("message")
                            .data(SseMessage.content("\n\n" + "=".repeat(60) + "\n"), MediaType.APPLICATION_JSON));
                    emitter.send(SseEmitter.event().name("message")
                            .data(SseMessage.content("📋 **告警分析报告**\n\n"), MediaType.APPLICATION_JSON));

                    int chunkSize = 50;
                    for (int i = 0; i < finalReportText.length(); i += chunkSize) {
                        int end = Math.min(i + chunkSize, finalReportText.length());
                        emitter.send(SseEmitter.event().name("message")
                                .data(SseMessage.content(finalReportText.substring(i, end)), MediaType.APPLICATION_JSON));
                    }

                    emitter.send(SseEmitter.event().name("message")
                            .data(SseMessage.content("\n" + "=".repeat(60) + "\n\n"), MediaType.APPLICATION_JSON));
                } else {
                    finalReportText = "多 Agent 流程已完成，但未能生成最终报告。";
                    emitter.send(SseEmitter.event().name("message")
                            .data(SseMessage.content(finalReportText), MediaType.APPLICATION_JSON));
                }

                chatMessageService.updateAssistantMessage(context.assistantMessageId(), finalReportText, List.of(),
                        estimateTokenCount(finalReportText), chatService.getStandardChatModelName(), context.metadata());
                refreshHistoryCache(context.toConversationContext(), context.userContent(), finalReportText);
                chatConversationService.touchConversation(context.conversationId());

                emitter.send(SseEmitter.event().name("message")
                        .data(SseMessage.done(context.conversationId()), MediaType.APPLICATION_JSON));
                emitter.complete();
            } catch (Exception e) {
                if (context != null) {
                    String errorMessage = "AI Ops 流程失败: " + e.getMessage();
                    try {
                        chatMessageService.updateAssistantMessage(context.assistantMessageId(), errorMessage, List.of(),
                                estimateTokenCount(errorMessage), chatService.getStandardChatModelName(), context.metadata());
                        chatHistoryCacheService.deleteHistory(context.conversationId());
                    } catch (Exception updateException) {
                        logger.warn("AI Ops 失败后更新会话消息失败: conversationId={}", context.conversationId(), updateException);
                    }
                }
                logger.error("AI Ops 多 Agent 协作失败", e);
                try {
                    emitter.send(SseEmitter.event().name("message")
                            .data(SseMessage.error("AI Ops 流程失败: " + e.getMessage()), MediaType.APPLICATION_JSON));
                } catch (IOException ex) {
                    logger.error("发送错误消息失败", ex);
                }
                emitter.completeWithError(e);
            }
        });

        return emitter;
    }

    private AIOpsConversationContext prepareAIOpsConversation(AIOpsRequest request) {
        AIOpsRequest normalizedRequest = normalizeAIOpsRequest(request);
        String userId = normalizedRequest.getUserId();
        String conversationId = normalizedRequest.getConversationId();
        boolean created = false;
        if (isBlank(conversationId)) {
            conversationId = chatConversationService.createConversation(userId, aiOpsTitle(normalizedRequest));
            normalizedRequest.setConversationId(conversationId);
            created = true;
        }

        String finalConversationId = conversationId;
        List<Map<String, String>> history = chatHistoryCacheService.getHistory(finalConversationId)
                .orElseGet(() -> {
                    List<ChatMessage> recentMessages = chatMessageService.getRecentMessages(finalConversationId, MAX_WINDOW_SIZE);
                    List<Map<String, String>> dbHistory = chatMessageService.toPromptHistory(recentMessages);
                    chatHistoryCacheService.putHistory(finalConversationId, dbHistory, MAX_WINDOW_SIZE);
                    return dbHistory;
                });
        String userContent = buildAIOpsUserContent(normalizedRequest);
        Map<String, Object> metadata = aiOpsMetadata(normalizedRequest);
        chatMessageService.saveUserMessage(conversationId, userContent, metadata);
        String assistantMessageId = chatMessageService.saveAssistantMessage(conversationId, null, List.of(), metadata);
        logger.info("准备 AIOps 会话: userId={}, conversationId={}, created={}, requestId={}, traceId={}",
                userId, conversationId, created, normalizedRequest.getRequestId(), normalizedRequest.getTraceId());
        return new AIOpsConversationContext(userId, conversationId, assistantMessageId, userContent, history,
                normalizedRequest, metadata);
    }

    AIOpsRequest normalizeAIOpsRequest(AIOpsRequest request) {
        AIOpsRequest normalized = request == null ? new AIOpsRequest() : request;
        normalized.setUserId(isBlank(normalized.getUserId()) ? DEFAULT_USER_ID : normalized.getUserId().trim());
        normalized.setConversationId(trimToNull(normalized.getConversationId()));
        normalized.setUserRequest(trimToNull(normalized.getUserRequest()));
        normalized.setAlertName(trimToNull(normalized.getAlertName()));
        normalized.setService(trimToNull(normalized.getService()));
        normalized.setTraceId(isBlank(normalized.getTraceId()) ? newCompactUuid() : normalized.getTraceId().trim());
        normalized.setRequestId(isBlank(normalized.getRequestId()) ? newCompactUuid() : normalized.getRequestId().trim());
        normalized.setMode(normalizeAIOpsMode(normalized.getMode()));

        AIOpsRequest.TimeRange timeRange = normalized.getTimeRange();
        if (timeRange == null) {
            timeRange = new AIOpsRequest.TimeRange();
            normalized.setTimeRange(timeRange);
        }
        timeRange.setStartTime(trimToNull(timeRange.getStartTime()));
        timeRange.setEndTime(trimToNull(timeRange.getEndTime()));
        boolean hasExplicitRange = !isBlank(timeRange.getStartTime()) || !isBlank(timeRange.getEndTime());
        if (!hasExplicitRange && (timeRange.getRelativeMinutes() == null || timeRange.getRelativeMinutes() <= 0)) {
            timeRange.setRelativeMinutes(DEFAULT_AIOPS_RELATIVE_MINUTES);
        }
        return normalized;
    }

    private String normalizeAIOpsMode(String mode) {
        if (isBlank(mode)) {
            return DEFAULT_AIOPS_MODE;
        }
        String normalized = mode.trim().toLowerCase();
        return switch (normalized) {
            case "standard", "deep", "quick" -> normalized;
            default -> DEFAULT_AIOPS_MODE;
        };
    }

    private String aiOpsTitle(AIOpsRequest request) {
        if (!isBlank(request.getAlertName()) && !isBlank(request.getService())) {
            return "AIOps-" + request.getService() + "-" + request.getAlertName();
        }
        if (!isBlank(request.getAlertName())) {
            return "AIOps-" + request.getAlertName();
        }
        if (!isBlank(request.getService())) {
            return "AIOps-" + request.getService();
        }
        return "AIOps 告警排查";
    }

    private String buildAIOpsUserContent(AIOpsRequest request) {
        String userRequest = isBlank(request.getUserRequest())
                ? "请执行一次标准告警排查：查询当前 Prometheus 活跃告警、腾讯云 CLS 日志和内部文档，生成告警分析报告。"
                : request.getUserRequest();
        return """
                [AIOps 请求]
                告警名称：%s
                服务：%s
                时间范围：%s
                模式：%s
                traceId：%s
                requestId：%s
                用户补充：%s
                """.formatted(
                displayValue(request.getAlertName()),
                displayValue(request.getService()),
                describeTimeRange(request.getTimeRange()),
                request.getMode(),
                request.getTraceId(),
                request.getRequestId(),
                userRequest);
    }

    private Map<String, Object> aiOpsMetadata(AIOpsRequest request) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("source", "AIOPS");
        metadata.put("requestId", request.getRequestId());
        metadata.put("traceId", request.getTraceId());
        metadata.put("alertName", request.getAlertName());
        metadata.put("service", request.getService());
        metadata.put("mode", request.getMode());
        metadata.put("timeRange", timeRangeMetadata(request.getTimeRange()));
        return metadata;
    }

    private Map<String, Object> timeRangeMetadata(AIOpsRequest.TimeRange timeRange) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        if (timeRange == null) {
            metadata.put("relativeMinutes", DEFAULT_AIOPS_RELATIVE_MINUTES);
            return metadata;
        }
        metadata.put("startTime", timeRange.getStartTime());
        metadata.put("endTime", timeRange.getEndTime());
        metadata.put("relativeMinutes", timeRange.getRelativeMinutes());
        return metadata;
    }

    private String describeTimeRange(AIOpsRequest.TimeRange timeRange) {
        if (timeRange == null) {
            return "近 " + DEFAULT_AIOPS_RELATIVE_MINUTES + " 分钟";
        }
        if (!isBlank(timeRange.getStartTime()) || !isBlank(timeRange.getEndTime())) {
            String start = isBlank(timeRange.getStartTime()) ? "未指定开始时间" : timeRange.getStartTime();
            String end = isBlank(timeRange.getEndTime()) ? "当前时间" : timeRange.getEndTime();
            return start + " 至 " + end;
        }
        int relativeMinutes = timeRange.getRelativeMinutes() == null
                ? DEFAULT_AIOPS_RELATIVE_MINUTES
                : timeRange.getRelativeMinutes();
        return "近 " + relativeMinutes + " 分钟";
    }

    private String displayValue(String value) {
        return isBlank(value) ? "未指定" : value;
    }

    private String trimToNull(String value) {
        if (isBlank(value)) {
            return null;
        }
        return value.trim();
    }

    private String newCompactUuid() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private ConversationContext prepareConversation(ChatRequest request) {
        String userId = isBlank(request.getUserId()) ? DEFAULT_USER_ID : request.getUserId().trim();
        String conversationId = request.getConversationId();
        boolean created = false;
        if (isBlank(conversationId)) {
            String tempTitle = tempTitle(request.getQuestion());
            conversationId = chatConversationService.createConversation(userId, tempTitle);
            created = true;
            startTitleGeneration(conversationId, request.getQuestion());
        } else {
            conversationId = conversationId.trim();
            if (chatConversationService.getByConversationId(conversationId) == null) {
                throw new IllegalArgumentException("会话不存在，请先创建会话或不传 conversationId。");
            }
        }

        String finalConversationId = conversationId;
        List<java.util.Map<String, String>> history = chatHistoryCacheService.getHistory(finalConversationId)
                .orElseGet(() -> {
                    List<ChatMessage> recentMessages = chatMessageService.getRecentMessages(finalConversationId, MAX_WINDOW_SIZE);
                    List<java.util.Map<String, String>> dbHistory = chatMessageService.toPromptHistory(recentMessages);
                    chatHistoryCacheService.putHistory(finalConversationId, dbHistory, MAX_WINDOW_SIZE);
                    return dbHistory;
                });
        chatMessageService.saveUserMessage(conversationId, request.getQuestion());
        String assistantMessageId = chatMessageService.saveAssistantMessage(conversationId);
        boolean evaluationMode = request.isEvaluationModeEnabled();
        DocumentContext documentContext = buildDocumentContext(conversationId);
        logger.info("准备对话: userId={}, conversationId={}, created={}, evaluationMode={}",
                userId, conversationId, created, evaluationMode);
        return new ConversationContext(userId, conversationId, assistantMessageId, request.getQuestion(), history,
                evaluationMode, documentContext);
    }

    private DocumentContext buildDocumentContext(String conversationId) {
        if (isBlank(conversationId) || knowledgeDocumentService == null) {
            return DocumentContext.empty();
        }
        try {
            List<KnowledgeDocument> documents = knowledgeDocumentService.list(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<KnowledgeDocument>()
                            .eq(KnowledgeDocument::getConversationId, conversationId));
            if (documents == null || documents.isEmpty()) {
                return DocumentContext.empty();
            }
            List<String> titles = documents.stream()
                    .map(KnowledgeDocument::getDocTitle)
                    .filter(title -> title != null && !title.isBlank())
                    .distinct()
                    .toList();
            boolean searchable = documents.stream()
                    .map(KnowledgeDocument::getStatus)
                    .anyMatch(this::isSearchableDocumentStatus);
            return new DocumentContext(true, searchable, titles);
        } catch (Exception e) {
            logger.warn("构建会话文档上下文失败: conversationId={}, error={}", conversationId, e.getMessage(), e);
            return DocumentContext.empty();
        }
    }

    private boolean isSearchableDocumentStatus(DocumentStatus status) {
        return status == DocumentStatus.CONVERTED
                || status == DocumentStatus.CHUNKED
                || status == DocumentStatus.VECTOR_STORED;
    }

    private void startTitleGeneration(String conversationId, String question) {
        Thread.ofVirtual().name("title-summary-" + conversationId).start(() -> {
            try {
                String title = chatService.generateConversationTitle(question);
                chatConversationService.updateTitle(conversationId, title);
                logger.info("异步标题更新完成: conversationId={}, title={}", conversationId, title);
            } catch (Exception e) {
                logger.warn("异步标题生成失败, 保留临时标题: conversationId={}", conversationId, e);
            }
        });
    }

    private void handleStreamOutput(NodeOutput output, StringBuilder fullAnswerBuilder, SseEmitter emitter) {
        try {
            if (output instanceof StreamingOutput streamingOutput) {
                OutputType type = streamingOutput.getOutputType();
                if (type == OutputType.AGENT_MODEL_STREAMING) {
                    String chunk = streamingOutput.message().getText();
                    if (chunk != null && !chunk.isEmpty()) {
                        fullAnswerBuilder.append(chunk);
                        emitter.send(SseEmitter.event().name("message")
                                .data(SseMessage.content(chunk), MediaType.APPLICATION_JSON));
                    }
                }
            }
        } catch (IOException | IllegalStateException e) {
            logger.debug("SSE 通道已关闭，跳过流式内容发送: {}", e.getMessage());
        }
    }

    private void handleStreamError(Throwable error, ConversationContext context, SseEmitter emitter) {
        chatReferenceCollector.clear(context.assistantMessageId());
        chatHistoryCacheService.deleteHistory(context.conversationId());
        logger.error("ReactAgent 流式对话失败", error);
        try {
            emitter.send(SseEmitter.event().name("message")
                    .data(SseMessage.error(error.getMessage()), MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException ex) {
            logger.debug("SSE 通道已关闭，跳过错误消息发送: conversationId={}", context.conversationId(), ex);
        }
        try {
            emitter.completeWithError(error);
        } catch (IllegalStateException ex) {
            logger.debug("SSE 通道已完成，跳过 completeWithError: conversationId={}", context.conversationId(), ex);
        }
    }

    private void handleStreamComplete(StringBuilder fullAnswerBuilder, ConversationContext context, SseEmitter emitter) {
        try {
            String fullAnswer = fullAnswerBuilder.toString();
            List<ChatMessage.RagReference> references = chatReferenceCollector.finish(context.assistantMessageId());
            chatMessageService.updateAssistantMessage(context.assistantMessageId(), fullAnswer, references,
                    estimateTokenCount(fullAnswer), chatService.getStandardChatModelName());
            refreshHistoryCache(context, null, fullAnswer);
            chatConversationService.touchConversation(context.conversationId());
            if (!references.isEmpty()) {
                emitter.send(SseEmitter.event().name("message")
                        .data("[REFERENCE]:" + OBJECT_MAPPER.writeValueAsString(hydrateReferences(references))));
            }
            emitter.send(SseEmitter.event().name("message")
                    .data("[DONE]:" + context.conversationId()));
            emitter.complete();
        } catch (IOException e) {
            emitter.completeWithError(e);
        }
    }

    private String tempTitle(String question) {
        if (question == null || question.isBlank()) {
            return "新对话";
        }
        String trimmed = question.trim();
        return trimmed.substring(0, Math.min(trimmed.length(), 20));
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private int estimateTokenCount(String content) {
        if (content == null || content.isBlank()) {
            return 0;
        }
        int asciiChars = 0;
        int nonAsciiChars = 0;
        for (int i = 0; i < content.length(); i++) {
            if (content.charAt(i) <= 127) {
                asciiChars++;
            } else {
                nonAsciiChars++;
            }
        }
        return (int) Math.ceil(asciiChars / 4.0 + nonAsciiChars / 1.5);
    }

    private void refreshHistoryCache(ConversationContext context, String question, String answer) {
        String userContent = isBlank(question) ? context.currentQuestion() : question;
        List<java.util.Map<String, String>> updatedHistory = chatHistoryCacheService.appendTurn(
                context.history(), userContent, answer, MAX_WINDOW_SIZE);
        chatHistoryCacheService.putHistory(context.conversationId(), updatedHistory, MAX_WINDOW_SIZE);
    }

    private List<RagReferenceResponse> hydrateReferences(List<ChatMessage.RagReference> references) {
        if (references == null || references.isEmpty()) {
            return List.of();
        }
        return chatReferenceResponseAssembler.toReferenceResponses(references);
    }

    private List<KnowledgeDocument> markConversationDocumentsDeleting(String conversationId) {
        if (isBlank(conversationId)) {
            return List.of();
        }
        try {
            var docs = knowledgeDocumentService.list(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<org.yun.document.entity.KnowledgeDocument>()
                            .eq(org.yun.document.entity.KnowledgeDocument::getConversationId, conversationId));
            if (docs == null || docs.isEmpty()) {
                return List.of();
            }
            for (var doc : docs) {
                doc.setStatus(DocumentStatus.DELETING);
                doc.setExtension(mergeExtension(doc.getExtension(), Map.of(
                        "cleanupStartedAt", LocalDateTime.now().toString()
                )));
            }
            knowledgeDocumentService.updateBatchById(docs);
            logger.info("会话关联文档已标记为清理中: conversationId={}, docCount={}", conversationId, docs.size());
            return docs;
        } catch (Exception e) {
            logger.warn("标记会话关联文档清理状态失败: conversationId={}, error={}", conversationId, e.getMessage(), e);
            return List.of();
        }
    }

    private String mergeExtension(String extension, Map<String, Object> values) {
        Map<String, Object> merged = new LinkedHashMap<>();
        if (!isBlank(extension)) {
            try {
                merged.putAll(OBJECT_MAPPER.readValue(extension, new TypeReference<Map<String, Object>>() {}));
            } catch (Exception e) {
                logger.warn("解析文档扩展字段失败，将覆盖为清理状态信息: {}", e.getMessage());
            }
        }
        merged.putAll(values);
        try {
            return OBJECT_MAPPER.writeValueAsString(merged);
        } catch (Exception e) {
            return "{}";
        }
    }

    private record ConversationContext(
            String userId,
            String conversationId,
            String assistantMessageId,
            String currentQuestion,
            List<java.util.Map<String, String>> history,
            boolean evaluationMode,
            DocumentContext documentContext) {
    }

    private record AIOpsConversationContext(
            String userId,
            String conversationId,
            String assistantMessageId,
            String userContent,
            List<Map<String, String>> history,
            AIOpsRequest request,
            Map<String, Object> metadata) {

        private ConversationContext toConversationContext() {
            return new ConversationContext(userId, conversationId, assistantMessageId, userContent, history, false,
                    DocumentContext.empty());
        }
    }

    @Setter
    @Getter
    public static class ChatRequest {
        @JsonProperty("Id")
        @JsonAlias({"id", "ID", "sessionId"})
        private String id;

        @JsonProperty("conversationId")
        @JsonAlias({"ConversationId", "conversation_id"})
        private String conversationId;

        @JsonProperty("userId")
        @JsonAlias({"UserId", "userid", "user_id"})
        private String userId;

        @JsonProperty("Question")
        @JsonAlias({"question", "QUESTION"})
        private String question;

        @JsonProperty("evaluationMode")
        @JsonAlias({"evalMode", "ragasEvaluationMode", "ragas_eval"})
        private Boolean evaluationMode;

        public String getConversationId() {
            return !isStaticBlank(conversationId) ? conversationId : id;
        }

        public boolean isEvaluationModeEnabled() {
            return Boolean.TRUE.equals(evaluationMode);
        }
    }

    @Setter
    @Getter
    public static class ClearRequest {
        @JsonProperty("Id")
        @JsonAlias({"id", "ID", "conversationId", "ConversationId"})
        private String id;

        public String getConversationId() {
            return id;
        }
    }

    @Setter
    @Getter
    public static class CreateConversationRequest {
        private String userId;
        private String title;
    }

    @Setter
    @Getter
    public static class SessionInfoResponse {
        private String sessionId;
        private String conversationId;
        private String title;
        private int messagePairCount;
        private String createTime;
    }

    @Setter
    @Getter
    public static class ChatResponse {
        private boolean success;
        private String answer;
        private String conversationId;
        private List<RagReferenceResponse> references;
        private String errorMessage;

        public static ChatResponse success(String answer, String conversationId, List<RagReferenceResponse> references) {
            ChatResponse response = new ChatResponse();
            response.setSuccess(true);
            response.setAnswer(answer);
            response.setConversationId(conversationId);
            response.setReferences(references);
            return response;
        }

        public static ChatResponse error(String errorMessage) {
            ChatResponse response = new ChatResponse();
            response.setSuccess(false);
            response.setErrorMessage(errorMessage);
            return response;
        }
    }

    @Setter
    @Getter
    public static class SseMessage {
        private String type;
        private Object data;

        public static SseMessage content(String data) {
            SseMessage message = new SseMessage();
            message.setType("content");
            message.setData(data);
            return message;
        }

        public static SseMessage progress(String data) {
            SseMessage message = new SseMessage();
            message.setType("progress");
            message.setData(data);
            return message;
        }

        public static SseMessage references(List<RagReferenceResponse> references) {
            SseMessage message = new SseMessage();
            message.setType("references");
            message.setData(references);
            return message;
        }

        public static SseMessage error(String errorMessage) {
            SseMessage message = new SseMessage();
            message.setType("error");
            message.setData(errorMessage);
            return message;
        }

        public static SseMessage done(String conversationId) {
            SseMessage message = new SseMessage();
            message.setType("done");
            message.setData(conversationId);
            return message;
        }
    }

    @Getter
    @Setter
    public static class ApiResponse<T> {
        private int code;
        private String message;
        private T data;

        public static <T> ApiResponse<T> success(T data) {
            ApiResponse<T> response = new ApiResponse<>();
            response.setCode(200);
            response.setMessage("success");
            response.setData(data);
            return response;
        }

        public static <T> ApiResponse<T> error(String message) {
            ApiResponse<T> response = new ApiResponse<>();
            response.setCode(500);
            response.setMessage(message);
            return response;
        }
    }

    private static boolean isStaticBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
