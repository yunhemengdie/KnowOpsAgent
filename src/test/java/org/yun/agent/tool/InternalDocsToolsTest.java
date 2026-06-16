package org.yun.agent.tool;

import org.yun.chat.entity.ChatMessage;
import org.yun.chat.service.ChatReferenceCollector;
import org.yun.chat.service.ChatMessageService;
import org.yun.service.RewriteContext;
import org.yun.service.VectorSearchService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InternalDocsToolsTest {

    @Test
    void passesBoundRewriteContextToVectorSearch() {
        VectorSearchService vectorSearchService = mock(VectorSearchService.class);
        ChatReferenceCollector referenceCollector = mock(ChatReferenceCollector.class);
        ChatMessageService messageService = mock(ChatMessageService.class);
        VectorSearchService.SearchTrace trace =
                new VectorSearchService.SearchTrace("它的问题怎么处理？", 10, 3, false, "disabled");
        trace.setRewrittenDenseQuery("payment-service ServiceUnavailable 处置流程");
        trace.setFinalResults(java.util.List.of());
        when(vectorSearchService.searchSimilarDocumentsWithTrace(
                eq("它的问题怎么处理？"), eq(3), org.mockito.ArgumentMatchers.any(), isNull()))
                .thenReturn(trace);

        RewriteContext context = RewriteContext.empty();
        InternalDocsTools tools = new InternalDocsTools(vectorSearchService, referenceCollector, messageService)
                .bindContext("assistant-1", context);

        String response = tools.queryInternalDocs("它的问题怎么处理？");

        ArgumentCaptor<RewriteContext> contextCaptor = ArgumentCaptor.forClass(RewriteContext.class);
        verify(vectorSearchService).searchSimilarDocumentsWithTrace(
                eq("它的问题怎么处理？"), eq(3), contextCaptor.capture(), isNull());
        assertSame(context, contextCaptor.getValue());
        verify(messageService).updateTransformContent("assistant-1", "payment-service ServiceUnavailable 处置流程");
        assertTrue(response.contains("no_results"));
    }

    @Test
    void keepsRescueResultAndUsesFocusedContentForReferences() {
        VectorSearchService vectorSearchService = mock(VectorSearchService.class);
        ChatReferenceCollector referenceCollector = mock(ChatReferenceCollector.class);
        ChatMessageService messageService = mock(ChatMessageService.class);
        VectorSearchService.SearchResult result = new VectorSearchService.SearchResult();
        result.setId("chunk-1");
        result.setScore(0.2f);
        result.setRerankScore(0.1);
        result.setRescueCandidate(true);
        result.setSignalCoverageScore(2);
        result.setMatchedSignals(List.of("needle"));
        result.setContent("expanded parent starts with generic text ".repeat(10) + "needle supported fact");
        result.setFocusedContent("focused chunk contains needle supported fact");
        result.setMetadata("{\"chunkId\":\"chunk-1\",\"_file_name\":\"doc.md\"}");

        VectorSearchService.SearchTrace trace =
                new VectorSearchService.SearchTrace("needle", 10, 3, true, "rerank");
        trace.setRerankStatus("success");
        trace.setRewrittenDenseQuery("needle");
        trace.setFinalResults(List.of(result));
        when(vectorSearchService.searchSimilarDocumentsWithTrace(
                eq("needle"), eq(3), org.mockito.ArgumentMatchers.any(), isNull()))
                .thenReturn(trace);

        InternalDocsTools tools = new InternalDocsTools(vectorSearchService, referenceCollector, messageService)
                .bindContext("assistant-1", RewriteContext.empty());
        ReflectionTestUtils.setField(tools, "contentMaxChars", 80);

        String response = tools.queryInternalDocs("needle");

        ArgumentCaptor<List<ChatMessage.RagReference>> referencesCaptor = ArgumentCaptor.forClass(List.class);
        verify(referenceCollector).collect(eq("assistant-1"), referencesCaptor.capture());
        assertTrue(response.contains("needle supported fact"));
        assertTrue(referencesCaptor.getValue().get(0).getChunkContent().contains("focused chunk contains needle"));
    }

    @Test
    void truncateContentPrefersMatchedHeadingBlock() throws Exception {
        InternalDocsTools tools = new InternalDocsTools(
                mock(VectorSearchService.class),
                mock(ChatReferenceCollector.class),
                mock(ChatMessageService.class)
        );
        ReflectionTestUtils.setField(tools, "contentMaxChars", 100);
        String content = """
                # 内存使用率过高告警处理方案
                ## 排查步骤
                这里是很长的通用排查说明。
                这里是很长的通用排查说明。
                这里是很长的通用排查说明。
                这里是很长的通用排查说明。
                这里是很长的通用排查说明。
                ## 联系方式
                - **运维团队**: ops-team@company.com
                - **紧急电话**: 400-xxx-xxxx
                ## 预防措施
                不应优先返回这一段。
                """;

        String truncated = truncateContent(
                tools,
                content,
                List.of("ops-team@company.com"),
                List.of("联系方式", "ops-team")
        );

        assertTrue(truncated.contains("## 联系方式"));
        assertTrue(truncated.contains("ops-team@company.com"));
        assertFalse(truncated.contains("## 排查步骤"));
    }

    @SuppressWarnings("unchecked")
    private String truncateContent(InternalDocsTools tools,
                                   String content,
                                   List<String> matchedSignals,
                                   List<String> matchedSectionSignals) throws Exception {
        Method method = InternalDocsTools.class.getDeclaredMethod(
                "truncateContent",
                String.class,
                List.class,
                List.class
        );
        method.setAccessible(true);
        return (String) method.invoke(tools, content, matchedSignals, matchedSectionSignals);
    }
}
