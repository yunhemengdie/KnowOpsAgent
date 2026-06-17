package org.yun.service;

import org.junit.jupiter.api.Test;
import org.yun.agent.tool.AcademicSearchTools;
import org.yun.document.DocumentContext;
import org.yun.intent.IntentRecognitionResult;
import org.yun.intent.IntentType;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.List;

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
    void buildsAcademicSearchSkillsHookForMainChat() {
        ChatService service = new ChatService();
        ReflectionTestUtils.setField(service, "academicSearchTools",
                new AcademicSearchTools(new AcademicSearchService()));
        ReflectionTestUtils.setField(service, "skillsClasspathPath", "skills");

        var hook = service.buildSkillsHook();

        assertNotNull(hook);
        assertTrue(hook.hasSkill("academic-search"));
        assertTrue(hook.getTools().stream()
                .anyMatch(tool -> "read_skill".equals(tool.getToolDefinition().name())));
    }

    @Test
    void academicSearchToolsAreBoundToConversationInSkillsHook() {
        ChatService service = new ChatService();
        AcademicSearchTools tools = mock(AcademicSearchTools.class);
        AcademicSearchTools scoped = mock(AcademicSearchTools.class);
        org.mockito.Mockito.when(tools.scopedToConversation("conversation-1")).thenReturn(scoped);
        ReflectionTestUtils.setField(service, "academicSearchTools", tools);
        ReflectionTestUtils.setField(service, "skillsClasspathPath", "skills");

        var hook = service.buildSkillsHook("conversation-1");

        assertNotNull(hook);
        verify(tools).scopedToConversation("conversation-1");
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
    void academicSearchPromptMentionsSkillAndAbstractBoundary() {
        ChatService service = new ChatService();
        IntentRecognitionResult result = new IntentRecognitionResult();
        result.setReasoning("用户请求论文检索。");
        result.setRelated(false);
        result.setIntent(IntentType.ACADEMIC_SEARCH.name());
        result.setSecondaryIntents(List.of());
        result.setConfidence(0.96);
        result.normalize();

        String prompt = service.buildSystemPrompt(List.of(), result);

        assertTrue(prompt.contains("academic-search skill"));
        assertTrue(prompt.contains("searchAcademicPapers"));
        assertTrue(prompt.contains("精读第 N 篇") || prompt.contains("readAcademicPaperFromLastSearch"));
        assertTrue(prompt.contains("不要编造论文信息"));
        assertTrue(prompt.contains("不要声称已阅读 PDF 全文") || prompt.contains("摘要级"));
    }
}
