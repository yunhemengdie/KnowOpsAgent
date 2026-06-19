package org.yun.agent.tool;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;
import org.yun.dto.AcademicPaperReadingResultDto;
import org.yun.service.academic.AcademicPaperReadingService;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class AcademicPaperReadingTools {

    private final AcademicPaperReadingService readingService;
    private final String conversationId;
    private final Map<Integer, AcademicPaperReadingResultDto> readAttemptsByIndex;

    @Autowired
    public AcademicPaperReadingTools(AcademicPaperReadingService readingService) {
        this(readingService, null, new HashMap<>());
    }

    private AcademicPaperReadingTools(AcademicPaperReadingService readingService,
                                      String conversationId,
                                      Map<Integer, AcademicPaperReadingResultDto> readAttemptsByIndex) {
        this.readingService = readingService;
        this.conversationId = conversationId;
        this.readAttemptsByIndex = readAttemptsByIndex;
    }

    public AcademicPaperReadingTools scopedToConversation(String conversationId) {
        return new AcademicPaperReadingTools(readingService, conversationId, new HashMap<>());
    }

    @Tool(description = "Read a paper selected from the latest academic-search results in this conversation. The index is one-based, for example 2 means the second listed paper. V1.4 supports full reading for arXiv PDF results and OpenAlex results with an explicit open-access PDF URL; if parsing fails, returns a retryable failure and abstract-level downgrade note.")
    public AcademicPaperReadingResultDto readAcademicPaperFromLastSearch(
            @ToolParam(description = "One-based paper number from the latest academic-search result list") Integer index) {
        if (conversationId == null || conversationId.isBlank()) {
            throw new IllegalStateException("当前会话未绑定，无法从最近一次论文搜索结果中选择。");
        }
        int selectedIndex = index == null ? 0 : index;
        AcademicPaperReadingResultDto previousAttempt = readAttemptsByIndex.get(selectedIndex);
        if (previousAttempt != null) {
            return automaticRetryBlockedResult(previousAttempt);
        }
        AcademicPaperReadingResultDto result = readingService.readFromLastSearch(conversationId, selectedIndex);
        readAttemptsByIndex.put(selectedIndex, result);
        return result;
    }

    private AcademicPaperReadingResultDto automaticRetryBlockedResult(AcademicPaperReadingResultDto previousAttempt) {
        AcademicPaperReadingResultDto blocked = new AcademicPaperReadingResultDto();
        blocked.setStatus(previousAttempt.getStatus());
        blocked.setFullTextRead(previousAttempt.isFullTextRead());
        blocked.setRetryable(previousAttempt.isRetryable());
        blocked.setDocumentId(previousAttempt.getDocumentId());
        blocked.setTitle(previousAttempt.getTitle());
        blocked.setSource(previousAttempt.getSource());
        blocked.setArxivId(previousAttempt.getArxivId());
        blocked.setUrl(previousAttempt.getUrl());
        blocked.setPdfUrl(previousAttempt.getPdfUrl());
        blocked.setEvidenceMarkdown(previousAttempt.getEvidenceMarkdown());
        blocked.setErrorMessage(previousAttempt.getErrorMessage());
        blocked.setDowngradeNote("已阻止本轮自动重试；如需再次尝试 MinerU 解析，请等待用户明确要求重试。");
        List<String> stages = new ArrayList<>(previousAttempt.getStageMessages());
        stages.add("已阻止本轮自动重试，请等待用户明确要求重试。");
        blocked.setStageMessages(stages);
        return blocked;
    }
}
