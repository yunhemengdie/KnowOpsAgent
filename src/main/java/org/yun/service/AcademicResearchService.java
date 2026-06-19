package org.yun.service;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.agent.flow.agent.SupervisorAgent;
import com.alibaba.cloud.ai.graph.exception.GraphRunnerException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.yun.agent.tool.AcademicPaperReadingTools;
import org.yun.agent.tool.AcademicSearchTools;
import org.yun.dto.AcademicResearchRequest;
import org.yun.dto.AcademicResearchResponse;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class AcademicResearchService {

    private static final Logger logger = LoggerFactory.getLogger(AcademicResearchService.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final AcademicResearchPromptLoader promptLoader;

    @Autowired
    private AcademicSearchTools academicSearchTools;

    @Autowired
    private AcademicPaperReadingTools academicPaperReadingTools;

    public AcademicResearchService(AcademicResearchPromptLoader promptLoader) {
        this.promptLoader = promptLoader;
    }

    public AcademicResearchResponse executeAcademicResearch(ChatModel chatModel,
                                                            AcademicResearchRequest request) throws GraphRunnerException {
        validateRequest(chatModel, request);

        Map<String, ReactAgent> subAgents = buildSubAgents(chatModel, request.getConversationId().trim());
        SupervisorAgent supervisorAgent = buildSupervisorAgent(chatModel, subAgents);
        Optional<OverAllState> result = supervisorAgent.invoke(buildTaskPrompt(request));
        if (result == null || result.isEmpty()) {
            logger.warn("Academic research supervisor returned empty state.");
            return AcademicResearchResponse.failed(
                    request.getConversationId(),
                    "学术研究流程未返回可用状态。",
                    List.of("Supervisor 返回空状态")
            );
        }

        return extractAcademicResearchResponse(request, result.get());
    }

    Map<String, ReactAgent> buildSubAgents(ChatModel chatModel, String conversationId) {
        Map<String, ReactAgent> agents = new LinkedHashMap<>();
        agents.put("research_planner_agent", buildAgent(
                chatModel,
                "research_planner_agent",
                "负责拆解学术研究问题、规划搜索与精读步骤",
                "research-planner",
                buildNoMethodTools(),
                "research_planner"
        ));
        agents.put("paper_search_agent", buildAgent(
                chatModel,
                "paper_search_agent",
                "负责检索候选学术论文并保存会话范围内的搜索结果",
                "paper-search",
                buildSearchMethodTools(conversationId),
                "paper_search"
        ));
        agents.put("paper_reading_agent", buildAgent(
                chatModel,
                "paper_reading_agent",
                "负责按用户确认的编号精读论文并抽取证据",
                "paper-reading",
                buildReadingMethodTools(conversationId),
                "paper_reading"
        ));
        agents.put("synthesis_agent", buildAgent(
                chatModel,
                "synthesis_agent",
                "负责基于检索与精读证据综合学术回答",
                "synthesis",
                buildNoMethodTools(),
                "synthesis"
        ));
        agents.put("critic_agent", buildAgent(
                chatModel,
                "critic_agent",
                "负责检查引用边界、证据完整性与输出质量",
                "critic",
                buildNoMethodTools(),
                "critic"
        ));
        return agents;
    }

    Object[] buildSearchMethodTools(String conversationId) {
        return new Object[]{academicSearchTools.scopedToConversation(conversationId)};
    }

    Object[] buildReadingMethodTools(String conversationId) {
        return new Object[]{academicPaperReadingTools.scopedToConversation(conversationId)};
    }

    Object[] buildNoMethodTools() {
        return new Object[0];
    }

    private ReactAgent buildAgent(ChatModel chatModel,
                                  String name,
                                  String description,
                                  String promptName,
                                  Object[] methodTools,
                                  String outputKey) {
        return ReactAgent.builder()
                .name(name)
                .description(description)
                .model(chatModel)
                .systemPrompt(promptLoader.load(promptName))
                .methodTools(methodTools)
                .outputKey(outputKey)
                .build();
    }

    private SupervisorAgent buildSupervisorAgent(ChatModel chatModel, Map<String, ReactAgent> subAgents) {
        return SupervisorAgent.builder()
                .name("academic_research_supervisor")
                .description("负责调度学术研究规划、论文搜索、论文精读、综合与质检的多 Agent 控制器")
                .model(chatModel)
                .systemPrompt(buildSupervisorPrompt())
                .subAgents(List.copyOf(subAgents.values()))
                .build();
    }

    String buildSupervisorPrompt() {
        return """
                你是 Academic Research Supervisor，负责调度五个学术研究子 Agent。

                调度边界：
                1. research_planner_agent 负责理解用户问题、决定搜索关键词、候选论文数量与下一步动作。
                2. paper_search_agent 是唯一允许调用论文搜索工具的 Agent，只能处理会话范围内的候选论文检索。
                3. paper_reading_agent 是唯一允许调用论文精读工具的 Agent，只能读取用户已确认编号对应的论文。
                4. synthesis_agent 不允许调用工具，只能基于已有搜索、精读与规划状态生成综合内容。
                5. critic_agent 不允许调用工具，只能检查证据、引用、确认状态与输出边界。

                确认边界：
                - 在用户未确认 confirmedPaperIndexes 前，不得调度 paper_reading_agent 精读全文。
                - 需要用户确认时，应停在候选论文列表与确认提示，不要代替用户选择论文。
                - 只有 paper_reading_agent 返回 fullTextRead=true 的论文，才能作为已精读证据进入最终综合。
                - 对 fullTextRead=false、解析失败或仅摘要级结果，必须明确标注限制，禁止当作全文精读证据。

                输出边界：
                - 最终结果必须基于真实搜索和精读状态，禁止编造论文、实验结果或引用。
                - 如果证据不足，应请求确认或说明无法完成，而不是补写不存在的细节。
                """;
    }

    private void validateRequest(ChatModel chatModel, AcademicResearchRequest request) {
        if (chatModel == null) {
            throw new IllegalArgumentException("chatModel 不能为空");
        }
        if (request == null) {
            throw new IllegalArgumentException("request 不能为空");
        }
        if (isBlank(request.getConversationId())) {
            throw new IllegalArgumentException("conversationId 不能为空");
        }
        if (isBlank(request.getMessage())) {
            throw new IllegalArgumentException("message 不能为空");
        }
    }

    String buildTaskPrompt(AcademicResearchRequest request) {
        String confirmedPaperIndexes = request.normalizedConfirmedPaperIndexes().isEmpty()
                ? "未确认"
                : request.normalizedConfirmedPaperIndexes().toString();
        String outputType = request.getOutputType() == null ? "未指定" : request.getOutputType().name();

        return """
                请执行一次多 Agent 学术研究任务，严格遵守搜索、确认、精读、综合与质检边界。

                结构化请求上下文：
                - conversationId: %s
                - message: %s
                - maxPapers: %d
                - confirmedPaperIndexes: %s
                - outputType: %s

                工作流规则：
                1. 先由 research_planner_agent 判断是否需要搜索、确认、精读、综合或质检。
                2. 搜索只能交给 paper_search_agent；搜索结果最多使用请求中的最大候选论文数，且不得超过 8 篇。
                3. 如果用户尚未确认论文编号，必须输出候选论文确认提示，不得自动精读。
                4. 如果用户已确认论文编号，paper_reading_agent 只能读取这些编号对应的论文。Only read papers selected by number.
                5. synthesis_agent 只能使用已搜索结果和 fullTextRead=true 的精读证据生成内容；abstract-level/limited evidence 必须明确标注为限制。
                6. critic_agent 必须检查是否误用未精读论文、是否遗漏 fullTextRead=false 限制、是否有编造引用。
                7. 如证据不足或工具失败，必须诚实说明限制并给出下一步确认建议。
                """.formatted(
                request.getConversationId().trim(),
                request.getMessage().trim(),
                request.normalizedMaxPapers(),
                confirmedPaperIndexes,
                outputType
        );
    }

    AcademicResearchResponse extractAcademicResearchResponse(AcademicResearchRequest request, OverAllState state) {
        logger.info("Academic research supervisor state keys: {}", state.data().keySet());
        Optional<String> finalOutput = firstStructuredFinalReportValue(state, "critic", "synthesis", "research_planner")
                .or(() -> firstTextValue(state, "critic", "synthesis", "research_planner"));
        if (finalOutput.isEmpty()) {
            return AcademicResearchResponse.failed(
                    request.getConversationId(),
                    "学术研究多 Agent 流程已完成，但未能生成最终报告。",
                    List.of("No final text found in supervisor state"));
        }
        return extractResponseFromText(request.getConversationId(), finalOutput.get());
    }

    AcademicResearchResponse extractResponseFromText(String conversationId, String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return AcademicResearchResponse.failed(conversationId, "学术研究结果为空。", List.of("empty final output"));
        }

        String normalizedText = stripMarkdownCodeFence(rawText.trim());
        if (!normalizedText.startsWith("{")) {
            return AcademicResearchResponse.completed(conversationId, rawText, 0, List.of(), List.of());
        }

        try {
            JsonNode root = OBJECT_MAPPER.readTree(normalizedText);
            String finalReport = root.path("finalReport").asText("");
            if (finalReport.isBlank()) {
                return AcademicResearchResponse.failed(
                        conversationId,
                        "学术研究流程返回了控制信息，但缺少 finalReport。",
                        List.of("missing finalReport"));
            }

            AcademicResearchResponse.Status status = parseStatus(root.path("status").asText("COMPLETED"));
            int candidateCount = root.path("candidateCount").asInt(0);
            List<Integer> readIndexes = parseIntegerArray(root.path("readPaperIndexes"));
            List<String> warnings = parseStringArray(root.path("warnings"));

            if (status == AcademicResearchResponse.Status.NEEDS_CONFIRMATION) {
                return AcademicResearchResponse.needsConfirmation(conversationId, finalReport, candidateCount, warnings);
            }
            if (status == AcademicResearchResponse.Status.FAILED) {
                return AcademicResearchResponse.failed(conversationId, finalReport, warnings);
            }
            return AcademicResearchResponse.completed(conversationId, finalReport, candidateCount, readIndexes, warnings);
        } catch (Exception e) {
            logger.warn("Failed to parse academic research final JSON: {}", e.getMessage());
            return AcademicResearchResponse.failed(
                    conversationId,
                    "学术研究流程返回了无法解析的控制信息，未生成可展示的 finalReport。",
                    List.of("invalid final control JSON"));
        }
    }

    private Optional<String> firstStructuredFinalReportValue(OverAllState state, String... keys) {
        for (String key : keys) {
            Optional<String> text = textValue(state, key);
            if (text.isEmpty()) {
                continue;
            }
            String normalizedText = stripMarkdownCodeFence(text.get().trim());
            if (!normalizedText.startsWith("{")) {
                continue;
            }
            try {
                JsonNode root = OBJECT_MAPPER.readTree(normalizedText);
                if (!root.path("finalReport").asText("").isBlank()) {
                    return text;
                }
            } catch (Exception ignored) {
                // Malformed control JSON is handled by extractResponseFromText if selected as the fallback output.
            }
        }
        return Optional.empty();
    }

    private Optional<String> firstTextValue(OverAllState state, String... keys) {
        for (String key : keys) {
            Optional<String> text = textValue(state, key);
            if (text.isPresent()) {
                return text;
            }
        }
        return Optional.empty();
    }

    private Optional<String> textValue(OverAllState state, String key) {
        Optional<?> value = state.value(key);
        if (value.isEmpty()) {
            return Optional.empty();
        }
        Object object = value.get();
        if (object instanceof AssistantMessage assistantMessage && !isBlank(assistantMessage.getText())) {
            return Optional.of(assistantMessage.getText());
        }
        if (object instanceof String text && !text.isBlank()) {
            return Optional.of(text);
        }
        return Optional.empty();
    }

    private AcademicResearchResponse.Status parseStatus(String value) {
        try {
            return AcademicResearchResponse.Status.valueOf(value);
        } catch (Exception ignored) {
            return AcademicResearchResponse.Status.COMPLETED;
        }
    }

    private List<Integer> parseIntegerArray(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<Integer> values = new ArrayList<>();
        node.forEach(item -> {
            if (item.canConvertToInt()) {
                values.add(item.asInt());
            }
        });
        return values;
    }

    private List<String> parseStringArray(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        node.forEach(item -> {
            if (item.isTextual()) {
                values.add(item.asText());
            }
        });
        return values;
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

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
