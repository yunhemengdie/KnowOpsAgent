package org.yun.agent.tool;

import com.alibaba.cloud.ai.graph.exception.GraphRunnerException;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.yun.dto.AcademicResearchRequest;
import org.yun.dto.AcademicResearchResponse;
import org.yun.service.AcademicResearchService;
import org.yun.service.LlmChatModelFactory;

import java.util.List;

@Component
public class AcademicResearchTools {

    private final AcademicResearchService academicResearchService;
    private final LlmChatModelFactory llmChatModelFactory;
    private final String conversationId;

    @Value("${llm.provider:dashscope}")
    private String llmProvider = "dashscope";

    @Value("${chat.model:glm-5.1}")
    private String standardChatModelName = "glm-5.1";

    @Value("${openai.chat.model:gpt-4.1-mini}")
    private String openAiStandardChatModelName = "gpt-4.1-mini";

    @Autowired
    public AcademicResearchTools(AcademicResearchService academicResearchService,
                                 LlmChatModelFactory llmChatModelFactory) {
        this(academicResearchService, llmChatModelFactory, null);
    }

    private AcademicResearchTools(AcademicResearchService academicResearchService,
                                  LlmChatModelFactory llmChatModelFactory,
                                  String conversationId) {
        this.academicResearchService = academicResearchService;
        this.llmChatModelFactory = llmChatModelFactory;
        this.conversationId = conversationId;
    }

    public AcademicResearchTools scopedToConversation(String conversationId) {
        AcademicResearchTools scoped = new AcademicResearchTools(
                academicResearchService,
                llmChatModelFactory,
                conversationId);
        scoped.llmProvider = llmProvider;
        scoped.standardChatModelName = standardChatModelName;
        scoped.openAiStandardChatModelName = openAiStandardChatModelName;
        return scoped;
    }

    @Tool(description = "Start the isolated multi-paper academic research workflow for related work, surveys, multi-paper comparison, method evolution, evidence tables, or dataset/metric comparison. It returns NEEDS_CONFIRMATION before any full paper reading unless numbered papers are explicitly confirmed.")
    public AcademicResearchResponse startAcademicResearchWorkflow(
            @ToolParam(description = "The user's broad multi-paper academic research request") String message,
            @ToolParam(description = "Optional concise research topic, for example RAG for medical question answering") String researchTopic,
            @ToolParam(description = "Optional maximum candidate papers, capped at 8") Integer maxPapers,
            @ToolParam(description = "Optional one-based indexes explicitly confirmed by the user for reading") List<Integer> confirmedPaperIndexes,
            @ToolParam(description = "Optional output hint: RELATED_WORK, METHOD_TABLE, EVIDENCE_TABLE, or SURVEY_OUTLINE") String outputType)
            throws GraphRunnerException {
        if (conversationId == null || conversationId.isBlank()) {
            throw new IllegalStateException("当前会话未绑定，无法启动多论文学术研究 workflow。");
        }

        AcademicResearchRequest request = new AcademicResearchRequest();
        request.setConversationId(conversationId);
        request.setMessage(message);
        request.setResearchTopic(blankToNull(researchTopic));
        request.setMaxPapers(maxPapers);
        request.setConfirmedPaperIndexes(confirmedPaperIndexes == null ? List.of() : confirmedPaperIndexes);
        request.setOutputType(parseOutputType(outputType));

        ChatModel chatModel = llmChatModelFactory.createChatModel(activeStandardChatModelName(), 0.3, 8000, 0.9);
        return academicResearchService.executeAcademicResearch(chatModel, request);
    }

    private AcademicResearchRequest.OutputType parseOutputType(String outputType) {
        if (outputType == null || outputType.trim().isEmpty()) {
            return null;
        }
        try {
            return AcademicResearchRequest.OutputType.valueOf(outputType.trim().toUpperCase());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private String activeStandardChatModelName() {
        if ("openai".equalsIgnoreCase(llmProvider) && openAiStandardChatModelName != null
                && !openAiStandardChatModelName.isBlank()) {
            return openAiStandardChatModelName;
        }
        return standardChatModelName;
    }

    private String blankToNull(String value) {
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }
}
