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
import org.yun.dto.AcademicPaperReadingResultDto;
import org.yun.dto.AcademicSearchResultDto;
import org.yun.dto.AcademicResearchRequest;
import org.yun.dto.AcademicResearchResponse;
import org.yun.service.academic.AcademicSearchSessionStore;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class AcademicResearchService {

    private static final Logger logger = LoggerFactory.getLogger(AcademicResearchService.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Pattern LATIN_PHRASE = Pattern.compile(
            "[A-Za-z][A-Za-z0-9+\\-/]*(?:\\s+[A-Za-z][A-Za-z0-9+\\-/]*)*");
    private static final Pattern STANDALONE_PAPER_INDEX = Pattern.compile(
            "(?<![A-Za-z0-9./-])([1-8])(?![A-Za-z0-9./-])");

    private final AcademicResearchPromptLoader promptLoader;

    @Autowired
    private AcademicSearchTools academicSearchTools;

    @Autowired
    private AcademicPaperReadingTools academicPaperReadingTools;

    @Autowired
    private AcademicSearchSessionStore academicSearchSessionStore;

    public AcademicResearchService(AcademicResearchPromptLoader promptLoader) {
        this.promptLoader = promptLoader;
    }

    public AcademicResearchResponse executeAcademicResearch(ChatModel chatModel,
                                                            AcademicResearchRequest request) throws GraphRunnerException {
        validateRequest(chatModel, request);

        List<Integer> confirmedPaperIndexes = confirmedPaperIndexes(request);
        if (!confirmedPaperIndexes.isEmpty()) {
            Optional<AcademicResearchResponse> invalidConfirmation = validateConfirmedPaperIndexes(
                    request,
                    confirmedPaperIndexes);
            if (invalidConfirmation.isPresent()) {
                return invalidConfirmation.get();
            }
            return readConfirmedPapersAndSynthesize(request, confirmedPaperIndexes);
        }

        if (shouldSearchBeforeConfirmation(request)) {
            return searchAndAskForConfirmation(request);
        }

        Map<String, ReactAgent> subAgents = buildSubAgents(
                chatModel,
                request.getConversationId().trim(),
                request.normalizedMaxPapers());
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

    private boolean shouldSearchBeforeConfirmation(AcademicResearchRequest request) {
        if (!request.normalizedConfirmedPaperIndexes().isEmpty()) {
            return false;
        }
        String message = request.getMessage() == null ? "" : request.getMessage().trim();
        if (message.isBlank()) {
            return false;
        }
        if (!message.matches(".*\\d.*")) {
            return true;
        }
        if (message.matches("^[\\s,，、;；和及\\d]+$")) {
            return false;
        }
        String lowered = message.toLowerCase();
        return !(lowered.contains("精读")
                || lowered.contains("确认")
                || lowered.contains("选择")
                || lowered.contains("编号")
                || lowered.contains("read"));
    }

    private AcademicResearchResponse searchAndAskForConfirmation(AcademicResearchRequest request) {
        String conversationId = request.getConversationId().trim();
        int maxPapers = request.normalizedMaxPapers();
        List<AcademicSearchResultDto> candidates = academicSearchTools
                .scopedToConversation(conversationId, maxPapers)
                .searchAcademicPapers(buildSearchQuery(request.getMessage()));
        if (candidates.isEmpty()) {
            return AcademicResearchResponse.needsConfirmation(
                    conversationId,
                    "未检索到可用候选论文。请换一个更具体的英文关键词或缩小研究方向后再试。",
                    0,
                    List.of("No academic candidates found"));
        }
        return AcademicResearchResponse.needsConfirmation(
                conversationId,
                buildCandidateConfirmationMarkdown(candidates, maxPapers),
                candidates.size(),
                List.of("候选列表来自实际搜索结果；尚未进行全文精读。"));
    }

    private Optional<AcademicResearchResponse> validateConfirmedPaperIndexes(AcademicResearchRequest request,
                                                                             List<Integer> indexes) {
        if (academicSearchSessionStore == null) {
            return Optional.empty();
        }

        String conversationId = request.getConversationId().trim();
        List<AcademicSearchResultDto> storedCandidates = academicSearchSessionStore.get(conversationId);
        if (storedCandidates.isEmpty()) {
            return Optional.of(AcademicResearchResponse.needsConfirmation(
                    conversationId,
                    "请先搜索论文，我会保存最近一次搜索结果，然后你可以选择第 N 篇精读。",
                    0,
                    List.of("No stored academic-search candidates for this conversation")));
        }

        int candidateCount = storedCandidates.size();
        List<Integer> invalidIndexes = indexes.stream()
                .filter(index -> index < 1 || index > candidateCount)
                .toList();
        if (invalidIndexes.isEmpty()) {
            return Optional.empty();
        }

        String message = "最近一次搜索只有 " + candidateCount + " 篇，可选择 1-" + candidateCount
                + "。无效编号: " + invalidIndexes + "。\n\n"
                + buildCandidateConfirmationMarkdown(storedCandidates, Math.min(candidateCount, 8));
        return Optional.of(AcademicResearchResponse.needsConfirmation(
                conversationId,
                message,
                candidateCount,
                List.of("Invalid confirmedPaperIndexes: " + invalidIndexes)));
    }

    private List<Integer> confirmedPaperIndexes(AcademicResearchRequest request) {
        List<Integer> structuredIndexes = request.normalizedConfirmedPaperIndexes();
        if (!structuredIndexes.isEmpty()) {
            return structuredIndexes;
        }
        String message = request.getMessage() == null ? "" : request.getMessage().trim();
        if (!hasReadingConfirmationIntent(message)) {
            return List.of();
        }
        Matcher matcher = STANDALONE_PAPER_INDEX.matcher(message);
        List<Integer> indexes = new ArrayList<>();
        while (matcher.find()) {
            Integer index = Integer.valueOf(matcher.group(1));
            if (!indexes.contains(index)) {
                indexes.add(index);
            }
        }
        return indexes;
    }

    private boolean hasReadingConfirmationIntent(String message) {
        String lowered = message.toLowerCase();
        return lowered.contains("精读")
                || lowered.contains("确认")
                || lowered.contains("选择")
                || lowered.contains("编号")
                || lowered.contains("read");
    }

    private AcademicResearchResponse readConfirmedPapersAndSynthesize(AcademicResearchRequest request,
                                                                      List<Integer> indexes) {
        String conversationId = request.getConversationId().trim();
        AcademicPaperReadingTools scopedReadingTools = academicPaperReadingTools.scopedToConversation(conversationId);
        List<AcademicPaperReadingResultDto> readingResults = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        for (Integer index : indexes) {
            try {
                AcademicPaperReadingResultDto result = scopedReadingTools.readAcademicPaperFromLastSearch(index);
                readingResults.add(result);
                if (!result.isFullTextRead()) {
                    warnings.add("第 " + index + " 篇不是全文精读证据，已标注为 abstract-level/limited evidence。");
                }
                if (result.isRetryable()) {
                    warnings.add("第 " + index + " 篇返回 retryable=true；本轮未自动重试。");
                }
            } catch (RuntimeException e) {
                AcademicPaperReadingResultDto failed = new AcademicPaperReadingResultDto();
                failed.setStatus("FAILED");
                failed.setFullTextRead(false);
                failed.setRetryable(false);
                failed.setTitle("编号 " + index);
                failed.setErrorMessage(e.getMessage());
                readingResults.add(failed);
                warnings.add("第 " + index + " 篇读取失败: " + e.getMessage());
            }
        }

        String researchTopic = inferResearchTopic(request);
        List<PaperEvidenceCard> evidenceCards = buildEvidenceCards(indexes, readingResults, researchTopic);
        for (PaperEvidenceCard card : evidenceCards) {
            if ("弱相关".equals(card.topicRelevance())) {
                warnings.add("第 " + card.index() + " 篇与研究主题直接相关性弱；不要作为核心相关工作。");
            }
        }

        return AcademicResearchResponse.completed(
                conversationId,
                buildReadingSynthesisMarkdown(indexes, readingResults, evidenceCards, researchTopic),
                0,
                indexes,
                warnings);
    }

    private String buildReadingSynthesisMarkdown(List<Integer> indexes,
                                                 List<AcademicPaperReadingResultDto> readingResults,
                                                 List<PaperEvidenceCard> evidenceCards,
                                                 String researchTopic) {
        StringBuilder markdown = new StringBuilder();
        markdown.append("## Reading Status\n\n");
        markdown.append("| 编号 | 论文 | status | evidence level | retryable | 限制说明 |\n");
        markdown.append("|---:|---|---|---|---|---|\n");
        for (int i = 0; i < readingResults.size(); i++) {
            AcademicPaperReadingResultDto result = readingResults.get(i);
            markdown.append("| ")
                    .append(indexes.get(i))
                    .append(" | ")
                    .append(escapeTableCell(displayValue(result.getTitle(), "未提供标题")))
                    .append(" | ")
                    .append(escapeTableCell(displayValue(result.getStatus(), "UNKNOWN")))
                    .append(" | ")
                    .append(result.isFullTextRead() ? "fullTextRead=true" : "abstract-level/limited evidence")
                    .append(" | ")
                    .append(result.isRetryable())
                    .append(" | ")
                    .append(escapeTableCell(displayReadingLimitation(result)))
                    .append(" |\n");
        }

        markdown.append("\n## Evidence Table\n\n");
        markdown.append("| 编号 | 证据边界 | 证据摘要 |\n");
        markdown.append("|---:|---|---|\n");
        for (int i = 0; i < readingResults.size(); i++) {
            AcademicPaperReadingResultDto result = readingResults.get(i);
            markdown.append("| ")
                    .append(indexes.get(i))
                    .append(" | ")
                    .append(result.isFullTextRead() ? "fullTextRead=true" : "abstract-level/limited evidence")
                    .append(" | ")
                    .append(escapeTableCell(truncate(displayValue(result.getEvidenceMarkdown(),
                            displayValue(result.getErrorMessage(), "暂无可用证据")), 240)))
                    .append(" |\n");
        }

        markdown.append("\n## Method Comparison Table\n\n");
        markdown.append("| 编号 | 研究问题 | 方法 | 数据/场景 | 指标 | 主题相关性 | 证据边界 |\n");
        markdown.append("|---:|---|---|---|---|---|---|\n");
        for (PaperEvidenceCard card : evidenceCards) {
            markdown.append("| ")
                    .append(card.index())
                    .append(" | ")
                    .append(escapeTableCell(card.researchProblem()))
                    .append(" | ")
                    .append(escapeTableCell(card.method()))
                    .append(" | ")
                    .append(escapeTableCell(card.datasetOrScenario()))
                    .append(" | ")
                    .append(escapeTableCell(card.metrics()))
                    .append(" | ")
                    .append(card.topicRelevance())
                    .append(" | ")
                    .append(card.evidenceLevel())
                    .append(" |\n");
        }

        markdown.append("\n## Paper Digests\n\n");
        for (PaperEvidenceCard card : evidenceCards) {
            markdown.append("- [")
                    .append(card.index())
                    .append("] ")
                    .append(displayValue(card.title(), "未提供标题"))
                    .append(": 问题是 ")
                    .append(card.researchProblem())
                    .append("；方法是 ")
                    .append(card.method())
                    .append("；数据/场景是 ")
                    .append(card.datasetOrScenario())
                    .append("；指标是 ")
                    .append(card.metrics())
                    .append("；主题相关性为 ")
                    .append(card.topicRelevance())
                    .append("。");
            if ("弱相关".equals(card.topicRelevance())) {
                markdown.append("该论文更适合作为背景材料，不应直接写成核心相关工作。");
            }
            markdown.append("\n");
        }

        markdown.append("\n## Related Work Draft\n\n");
        markdown.append("研究主题：")
                .append(escapeTableCell(researchTopic))
                .append("。\n\n");
        markdown.append("基于当前读取结果，直接相关或部分相关的论文可以围绕该研究主题组织 related work。");
        markdown.append("具体写作时，应优先使用 `主题相关性` 为直接相关的论文支撑核心论点；部分相关论文可用于方法迁移或技术背景；弱相关论文只适合作为外围背景。");
        for (PaperEvidenceCard card : evidenceCards) {
            if (!"弱相关".equals(card.topicRelevance())) {
                markdown.append("\n\n")
                        .append("对于第 ")
                        .append(card.index())
                        .append(" 篇，论文关注“")
                        .append(card.researchProblem())
                        .append("”，采用“")
                        .append(card.method())
                        .append("”，并在“")
                        .append(card.datasetOrScenario())
                        .append("”上以“")
                        .append(card.metrics())
                        .append("”评估。这类证据可用于描述该方向的方法脉络。");
            }
        }

        markdown.append("\n\n## Limitations\n\n");
        markdown.append("- 未标注 `fullTextRead=true` 的论文没有作为全文证据使用。\n");
        markdown.append("- `主题相关性=弱相关` 的论文不能作为核心相关工作，只能作为外围背景。\n");
        markdown.append("- 如果某篇返回 `retryable=true`，本轮不会自动重试 MinerU；需要用户明确要求后再重试。\n");
        return markdown.toString();
    }

    private List<PaperEvidenceCard> buildEvidenceCards(List<Integer> indexes,
                                                       List<AcademicPaperReadingResultDto> readingResults,
                                                       String researchTopic) {
        List<PaperEvidenceCard> cards = new ArrayList<>();
        List<String> topicTerms = topicTerms(researchTopic);
        for (int i = 0; i < readingResults.size(); i++) {
            AcademicPaperReadingResultDto result = readingResults.get(i);
            String evidence = displayValue(result.getEvidenceMarkdown(), "");
            List<String> sentences = evidenceSentences(evidence);
            String combined = displayValue(result.getTitle(), "") + " " + evidence;
            cards.add(new PaperEvidenceCard(
                    indexes.get(i),
                    displayValue(result.getTitle(), "未提供标题"),
                    result.isFullTextRead() ? "fullTextRead=true" : "abstract-level/limited evidence",
                    extractSentence(sentences, List.of("problem", "challenge", "aim", "goal", "diagnose",
                            "detect", "incident", "root cause", "under strict", "fail")),
                    extractSentence(sentences, List.of("we propose", "propose", "method", "framework",
                            "approach", "agent", "tool-augmented", "retrieval", "planning", "tuning")),
                    extractSentence(sentences, List.of("dataset", "benchmark", "experiment", "evaluated",
                            "evaluation", "log", "logs", "trace", "traces", "incident", "repository")),
                    extractSentence(sentences, List.of("f1", "accuracy", "precision", "recall", "auc",
                            "latency", "cost", "mttr", "pass@", "mean time", "score")),
                    topicRelevance(combined, topicTerms)
            ));
        }
        return cards;
    }

    private List<String> evidenceSentences(String evidenceMarkdown) {
        String normalized = evidenceMarkdown
                .replaceAll("(?m)^#+\\s*", "")
                .replace('|', ' ')
                .replace('\r', ' ')
                .replace('\n', ' ')
                .replaceAll("\\s+", " ")
                .trim();
        if (normalized.isBlank()) {
            return List.of("未从可用论文证据中抽取到");
        }

        String[] parts = normalized.split("(?<=[.!?。！？])\\s+");
        List<String> sentences = new ArrayList<>();
        for (String part : parts) {
            String sentence = part.trim();
            if (!sentence.isBlank()) {
                sentences.add(truncate(sentence, 180));
            }
        }
        return sentences.isEmpty() ? List.of(truncate(normalized, 180)) : sentences;
    }

    private String extractSentence(List<String> sentences, List<String> indicators) {
        for (String sentence : sentences) {
            String lowered = sentence.toLowerCase(Locale.ROOT);
            for (String indicator : indicators) {
                if (lowered.contains(indicator)) {
                    return sentence;
                }
            }
        }
        return "未从可用论文证据中抽取到";
    }

    private String topicRelevance(String text, List<String> topicTerms) {
        if (topicTerms.isEmpty()) {
            return "弱相关";
        }
        String lowered = text.toLowerCase(Locale.ROOT);
        long matchedTerms = topicTerms.stream()
                .filter(lowered::contains)
                .count();
        int directThreshold = Math.max(1, (int) Math.ceil(topicTerms.size() * 0.6));
        if (matchedTerms >= directThreshold) {
            return "直接相关";
        }
        if (matchedTerms > 0) {
            return "部分相关";
        }
        return "弱相关";
    }

    private String inferResearchTopic(AcademicResearchRequest request) {
        if (!isBlank(request.getResearchTopic())) {
            return request.getResearchTopic().trim();
        }
        String inferred = buildSearchQuery(request.getMessage());
        return inferred.isBlank() ? "用户研究主题" : inferred;
    }

    private List<String> topicTerms(String researchTopic) {
        String normalized = researchTopic == null ? "" : researchTopic.toLowerCase(Locale.ROOT);
        Matcher matcher = Pattern.compile("[a-z0-9][a-z0-9+\\-/]*").matcher(normalized);
        List<String> terms = new ArrayList<>();
        while (matcher.find()) {
            String term = matcher.group();
            if (!isTopicStopWord(term) && term.length() >= 2 && !terms.contains(term)) {
                terms.add(term);
            }
        }
        return terms;
    }

    private boolean isTopicStopWord(String term) {
        return Set.of(
                "the", "and", "or", "for", "with", "about", "from", "into", "onto", "that", "this",
                "paper", "papers", "related", "work", "survey", "review", "find", "read", "generate",
                "method", "methods", "dataset", "datasets", "metric", "metrics", "table", "draft",
                "compare", "comparison", "evolution", "outline"
        ).contains(term);
    }

    private String displayReadingLimitation(AcademicPaperReadingResultDto result) {
        if (!isBlank(result.getDowngradeNote())) {
            return result.getDowngradeNote();
        }
        if (!isBlank(result.getErrorMessage())) {
            return result.getErrorMessage();
        }
        return result.isFullTextRead() ? "无" : "未获得全文精读证据";
    }

    private String buildSearchQuery(String message) {
        String trimmed = message == null ? "" : message.trim();
        if (trimmed.isBlank()) {
            return "";
        }
        Matcher matcher = LATIN_PHRASE.matcher(trimmed);
        Set<String> phrases = new LinkedHashSet<>();
        while (matcher.find()) {
            String phrase = matcher.group().trim();
            if (phrase.contains(" ") || phrase.length() >= 3) {
                phrases.add(phrase);
            }
        }
        if (phrases.isEmpty()) {
            return trimmed;
        }
        return String.join(" ", phrases);
    }

    Map<String, ReactAgent> buildSubAgents(ChatModel chatModel, String conversationId) {
        return buildSubAgents(chatModel, conversationId, 8);
    }

    Map<String, ReactAgent> buildSubAgents(ChatModel chatModel, String conversationId, int maxPapers) {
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
                buildSearchMethodTools(conversationId, maxPapers),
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
        return buildSearchMethodTools(conversationId, 8);
    }

    Object[] buildSearchMethodTools(String conversationId, int maxPapers) {
        return new Object[]{academicSearchTools.scopedToConversation(conversationId, maxPapers)};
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
                .mainAgent(subAgents.get("research_planner_agent"))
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
        AcademicResearchResponse response = extractResponseFromText(request.getConversationId(), finalOutput.get());
        return enforceStoredCandidateConfirmation(request, response);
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

    private AcademicResearchResponse enforceStoredCandidateConfirmation(AcademicResearchRequest request,
                                                                        AcademicResearchResponse response) {
        if (response == null || response.getStatus() != AcademicResearchResponse.Status.NEEDS_CONFIRMATION) {
            return response;
        }
        if (academicSearchSessionStore == null) {
            return response;
        }

        List<AcademicSearchResultDto> storedCandidates = academicSearchSessionStore.get(request.getConversationId());
        if (storedCandidates.isEmpty()) {
            return response;
        }

        int maxPapers = request.normalizedMaxPapers();
        List<AcademicSearchResultDto> boundedCandidates = storedCandidates.size() <= maxPapers
                ? storedCandidates
                : storedCandidates.subList(0, maxPapers);
        List<String> warnings = new ArrayList<>(response.getWarnings());
        if (storedCandidates.size() > boundedCandidates.size()) {
            warnings.add("候选论文已按 maxPapers=" + maxPapers + " 截断。");
        }
        warnings.add("候选列表来自会话中实际保存的搜索结果；尚未进行全文精读。");

        return AcademicResearchResponse.needsConfirmation(
                request.getConversationId(),
                buildCandidateConfirmationMarkdown(boundedCandidates, maxPapers),
                boundedCandidates.size(),
                warnings);
    }

    private String buildCandidateConfirmationMarkdown(List<AcademicSearchResultDto> candidates, int maxPapers) {
        StringBuilder markdown = new StringBuilder();
        markdown.append("## 候选论文列表\n\n");
        markdown.append("以下候选来自本轮实际搜索结果，已按 maxPapers=")
                .append(maxPapers)
                .append(" 限制展示。当前尚未精读全文，请确认要精读的编号。\n\n");
        markdown.append("| 编号 | 标题 | 年份 | 来源 | 摘要级线索 |\n");
        markdown.append("|---:|---|---:|---|---|\n");
        for (int i = 0; i < candidates.size(); i++) {
            AcademicSearchResultDto candidate = candidates.get(i);
            markdown.append("| ")
                    .append(i + 1)
                    .append(" | ")
                    .append(escapeTableCell(displayValue(candidate.getTitle(), "未提供标题")))
                    .append(" | ")
                    .append(displayYear(candidate))
                    .append(" | ")
                    .append(escapeTableCell(displayValue(candidate.getSource(), "unknown")))
                    .append(" | ")
                    .append(escapeTableCell(truncate(displayValue(candidate.getSummary(), "暂无摘要"), 180)))
                    .append(" |\n");
        }
        markdown.append("\n请确认要精读哪些编号，例如：")
                .append(exampleConfirmation(candidates.size()))
                .append("。\n\n");
        markdown.append("> 当前所有候选仅为 abstract-level/limited evidence；只有后续读取结果 fullTextRead=true 时，才能作为全文精读证据。");
        return markdown.toString();
    }

    private String exampleConfirmation(int candidateCount) {
        if (candidateCount <= 1) {
            return "精读 1";
        }
        return "精读 1, " + candidateCount;
    }

    private String displayYear(AcademicSearchResultDto candidate) {
        if (candidate.getYear() != null) {
            return String.valueOf(candidate.getYear());
        }
        String publishedAt = candidate.getPublishedAt();
        if (publishedAt != null && publishedAt.length() >= 4) {
            return publishedAt.substring(0, 4);
        }
        return "未知";
    }

    private String displayValue(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private String escapeTableCell(String value) {
        return value.replace("|", "\\|").replace("\r", " ").replace("\n", " ");
    }

    private String truncate(String value, int maxChars) {
        if (value.length() <= maxChars) {
            return value;
        }
        return value.substring(0, maxChars) + "...";
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private record PaperEvidenceCard(int index,
                                     String title,
                                     String evidenceLevel,
                                     String researchProblem,
                                     String method,
                                     String datasetOrScenario,
                                     String metrics,
                                     String topicRelevance) {
    }
}
