package org.yun.service;

import org.junit.jupiter.api.Test;
import org.yun.agent.tool.AcademicResearchTools;
import org.yun.agent.tool.AcademicPaperReadingTools;
import org.yun.agent.tool.AcademicSearchTools;
import org.yun.document.DocumentContext;
import org.yun.intent.IntentRecognitionResult;
import org.yun.intent.IntentType;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Map;
import java.util.List;

import org.springframework.ai.tool.ToolCallback;
import org.yun.service.academic.AcademicPaperReadingService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ChatServiceTest {

    @Test
    void systemPromptRestrictsInternalDocsAnswersToRetrievedFacts() {
        ChatService service = new ChatService();

        String prompt = service.buildSystemPrompt(List.of());

        assertTrue(prompt.contains("只能使用工具返回内容中明确出现的事实"));
        assertTrue(prompt.contains("不要用通用经验或最佳实践补充文档未提供的配置"));
        assertTrue(prompt.contains("缺失的字段要说明内部文档未提供"));
    }

    @Test
    void evaluationModePromptAddsConciseEvidenceOnlyConstraints() {
        ChatService service = new ChatService();

        String prompt = service.buildSystemPrompt(List.of(), null, true);

        assertTrue(prompt.contains("evaluationMode=true"));
        assertTrue(prompt.contains("内部文档类问题只基于 queryInternalDocs"));
        assertTrue(prompt.contains("回答必须与用户问题使用同一种语言"));
        assertTrue(prompt.contains("禁止输出 emoji"));
        assertTrue(prompt.contains("单事实问题控制在 1 到 5 条简短要点"));
        assertTrue(prompt.contains("qeury_logs"));
    }

    @Test
    void standardChatModelUsesOpenAiModelWhenOpenAiProviderIsSelected() {
        ChatService service = new ChatService();
        LlmChatModelFactory factory = mock(LlmChatModelFactory.class);
        ReflectionTestUtils.setField(service, "llmChatModelFactory", factory);
        ReflectionTestUtils.setField(service, "llmProvider", "openai");
        ReflectionTestUtils.setField(service, "standardChatModelName", "glm-5.1");
        ReflectionTestUtils.setField(service, "openAiStandardChatModelName", "gpt-4.1-mini");

        ChatModel chatModel = mock(ChatModel.class);
        org.mockito.Mockito.when(factory.createChatModel("gpt-4.1-mini", 0.7, 2000, 0.9)).thenReturn(chatModel);

        service.createStandardChatModel();

        verify(factory).createChatModel("gpt-4.1-mini", 0.7, 2000, 0.9);
    }

    @Test
    void systemPromptEncouragesInternalDocsWhenSessionHasDocument() {
        ChatService service = new ChatService();

        String prompt = service.buildSystemPrompt(
                List.of(),
                IntentRecognitionResult.fallback("chat"),
                false,
                new DocumentContext(true, true, List.of("课程大作业要求.pdf"))
        );

        assertTrue(prompt.contains("当前会话已有上传文档"));
        assertTrue(prompt.contains("优先调用 queryInternalDocs"));
        assertTrue(prompt.contains("检索范围已绑定当前 conversationId"));
        assertFalse(prompt.contains("不要强制调用内部文档、告警或日志工具"));
    }

    @Test
    void generalChatPromptRemainsRestrictiveWithoutSessionDocument() {
        ChatService service = new ChatService();

        String prompt = service.buildSystemPrompt(
                List.of(),
                IntentRecognitionResult.fallback("chat"),
                false,
                DocumentContext.empty()
        );

        assertTrue(prompt.contains("不要强制调用内部文档、告警或日志工具"));
    }

    @Test
    void buildsAcademicSearchAndReadingSkillsHookForMainChat() {
        ChatService service = new ChatService();
        ReflectionTestUtils.setField(service, "academicSearchTools",
                new AcademicSearchTools(new AcademicSearchService()));
        ReflectionTestUtils.setField(service, "academicPaperReadingTools",
                new AcademicPaperReadingTools(mock(AcademicPaperReadingService.class)));
        ReflectionTestUtils.setField(service, "academicResearchTools",
                mock(AcademicResearchTools.class));
        ReflectionTestUtils.setField(service, "skillsClasspathPath", "skills");

        var hook = service.buildSkillsHook();

        assertNotNull(hook);
        assertTrue(hook.hasSkill("academic-search"));
        assertTrue(hook.hasSkill("academic-paper-reading"));
        assertTrue(hook.hasSkill("academic-research-workflow"));
        assertTrue(hook.getTools().stream()
                .anyMatch(tool -> "read_skill".equals(tool.getToolDefinition().name())));
    }

    @Test
    @SuppressWarnings("unchecked")
    void academicSkillToolGroupsDoNotContainDuplicateToolNamesAcrossSkills() {
        ChatService service = new ChatService();
        ReflectionTestUtils.setField(service, "academicSearchTools",
                new AcademicSearchTools(new AcademicSearchService()));
        ReflectionTestUtils.setField(service, "academicPaperReadingTools",
                new AcademicPaperReadingTools(mock(AcademicPaperReadingService.class)));
        ReflectionTestUtils.setField(service, "academicResearchTools",
                mock(AcademicResearchTools.class));
        ReflectionTestUtils.setField(service, "skillsClasspathPath", "skills");

        var hook = service.buildSkillsHook();
        Map<String, List<ToolCallback>> groupedTools =
                (Map<String, List<ToolCallback>>) ReflectionTestUtils.getField(hook, "groupedTools");

        assertNotNull(groupedTools);
        assertToolNames(groupedTools.get("academic-search"), List.of("searchAcademicPapers"));
        assertToolNames(groupedTools.get("academic-paper-reading"), List.of("readAcademicPaperFromLastSearch"));
        assertToolNames(groupedTools.get("academic-research-workflow"), List.of("startAcademicResearchWorkflow"));
        assertNoDuplicateToolNames(groupedTools.values());
    }

    @Test
    void academicSearchToolsAreBoundToConversationInSkillsHook() {
        ChatService service = new ChatService();
        AcademicSearchTools searchTools = mock(AcademicSearchTools.class);
        AcademicSearchTools scopedSearchTools = mock(AcademicSearchTools.class);
        AcademicPaperReadingTools readingTools = mock(AcademicPaperReadingTools.class);
        AcademicPaperReadingTools scopedReadingTools = mock(AcademicPaperReadingTools.class);
        AcademicResearchTools researchTools = mock(AcademicResearchTools.class);
        AcademicResearchTools scopedResearchTools = mock(AcademicResearchTools.class);
        org.mockito.Mockito.when(searchTools.scopedToConversation("conversation-1")).thenReturn(scopedSearchTools);
        org.mockito.Mockito.when(readingTools.scopedToConversation("conversation-1")).thenReturn(scopedReadingTools);
        org.mockito.Mockito.when(researchTools.scopedToConversation("conversation-1")).thenReturn(scopedResearchTools);
        ReflectionTestUtils.setField(service, "academicSearchTools", searchTools);
        ReflectionTestUtils.setField(service, "academicPaperReadingTools", readingTools);
        ReflectionTestUtils.setField(service, "academicResearchTools", researchTools);
        ReflectionTestUtils.setField(service, "skillsClasspathPath", "skills");

        var hook = service.buildSkillsHook("conversation-1");

        assertNotNull(hook);
        verify(searchTools).scopedToConversation("conversation-1");
        verify(readingTools).scopedToConversation("conversation-1");
        verify(researchTools).scopedToConversation("conversation-1");
    }

    @Test
    void academicSearchToolIsNotRegisteredAsAlwaysOnMethodTool() {
        ChatService service = new ChatService();
        ReflectionTestUtils.setField(service, "academicSearchTools",
                new AcademicSearchTools(new AcademicSearchService()));

        Object[] tools = service.buildMethodToolsArray();

        assertFalse(Arrays.stream(tools).anyMatch(AcademicSearchTools.class::isInstance));
    }

    @Test
    void academicPromptRoutesSearchAndReadingToSeparateSkills() {
        ChatService service = new ChatService();
        IntentRecognitionResult result = new IntentRecognitionResult();
        result.setReasoning("用户请求论文检索或论文精读。");
        result.setRelated(false);
        result.setIntent(IntentType.ACADEMIC_SEARCH.name());
        result.setSecondaryIntents(List.of());
        result.setConfidence(0.96);
        result.normalize();

        String prompt = service.buildSystemPrompt(List.of(), result);

        assertTrue(prompt.contains("academic-search skill"));
        assertTrue(prompt.contains("academic-paper-reading skill"));
        assertTrue(prompt.contains("academic-research-workflow skill"));
        assertTrue(prompt.contains("多篇论文 related work、survey、方法对比、数据集/指标对比"));
        assertTrue(prompt.contains("searchAcademicPapers"));
        assertTrue(prompt.contains("readAcademicPaperFromLastSearch"));
        assertTrue(prompt.contains("startAcademicResearchWorkflow"));
        assertTrue(prompt.contains("精读第 N 篇"));
        assertTrue(prompt.contains("必须先展示候选编号让用户确认"));
        assertTrue(prompt.contains("不要自动调用 readAcademicPaperFromLastSearch"));
        assertTrue(prompt.contains("OpenAlex 明确提供的开放 PDF"));
        assertTrue(prompt.contains("不要编造论文信息"));
        assertTrue(prompt.contains("只有工具返回 fullTextRead=true"));
    }

    private void assertToolNames(List<ToolCallback> tools, List<String> expectedNames) {
        assertNotNull(tools);
        assertEquals(expectedNames, tools.stream()
                .map(tool -> tool.getToolDefinition().name())
                .toList());
    }

    private void assertNoDuplicateToolNames(Collection<List<ToolCallback>> toolGroups) {
        List<String> names = new ArrayList<>();
        for (List<ToolCallback> group : toolGroups) {
            for (ToolCallback tool : group) {
                names.add(tool.getToolDefinition().name());
            }
        }
        assertEquals(names.size(), names.stream().distinct().count());
    }
}
