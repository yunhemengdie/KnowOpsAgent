package org.yun.service;

import org.yun.document.service.KnowledgeSegmentService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class VectorSearchServiceTest {

    @Test
    void expandsSameParentChunkWithSingleServiceLookup() throws Exception {
        KnowledgeSegmentService knowledgeSegmentService = mock(KnowledgeSegmentService.class);
        when(knowledgeSegmentService.getTextByChunkId("parent-1")).thenReturn("full parent text");
        VectorSearchService service = service(knowledgeSegmentService);

        List<VectorSearchService.SearchResult> results = List.of(
                result("child-1", "child text 1", "{\"parentChunkId\":\"parent-1\"}"),
                result("child-2", "child text 2", "{\"parentChunkId\":\"parent-1\"}")
        );

        List<VectorSearchService.SearchResult> expanded = expandParentChunks(service, results);

        assertEquals("full parent text", expanded.get(0).getContent());
        assertEquals("full parent text", expanded.get(1).getContent());
        assertEquals("child text 1", expanded.get(0).getFocusedContent());
        assertEquals("child text 2", expanded.get(1).getFocusedContent());
        assertEquals("parent-1", expanded.get(0).getExpandedParentChunkId());
        assertEquals("parent-1", expanded.get(1).getExpandedParentChunkId());
        verify(knowledgeSegmentService, times(1)).getTextByChunkId("parent-1");
    }

    @Test
    void cachesMissingParentChunkWithinSingleSearch() throws Exception {
        KnowledgeSegmentService knowledgeSegmentService = mock(KnowledgeSegmentService.class);
        when(knowledgeSegmentService.getTextByChunkId("missing-parent")).thenReturn(null);
        VectorSearchService service = service(knowledgeSegmentService);

        List<VectorSearchService.SearchResult> results = List.of(
                result("child-1", "child text 1", "{\"parentChunkId\":\"missing-parent\"}"),
                result("child-2", "child text 2", "{\"parentChunkId\":\"missing-parent\"}")
        );

        List<VectorSearchService.SearchResult> expanded = expandParentChunks(service, results);

        assertEquals("child text 1", expanded.get(0).getContent());
        assertEquals("child text 2", expanded.get(1).getContent());
        assertNull(expanded.get(0).getExpandedParentChunkId());
        assertNull(expanded.get(1).getExpandedParentChunkId());
        verify(knowledgeSegmentService, times(1)).getTextByChunkId("missing-parent");
    }

    @Test
    void selectsSignalRescueCandidatesFromQueryCoverage() throws Exception {
        VectorSearchService service = service(mock(KnowledgeSegmentService.class));
        RagQueryRewriteService.RewrittenQuery rewrittenQuery = new RagQueryRewriteService.RewrittenQuery(
                "/var/log logrotate rotate compress",
                "/var/log logrotate rotate compress 日志轮转",
                "/var/log logrotate rotate compress 日志轮转",
                List.of("/var/log", "logrotate", "rotate", "compress"),
                null,
                List.of()
        );
        List<VectorSearchService.SearchResult> candidates = List.of(
                result("logrotate", """
                        ### 日志轮转配置
                        /var/log/myapp/app.log {
                            rotate 7
                            compress
                        }
                        """, "{\"chunkId\":\"slow-param\",\"_file_name\":\"slow_response.md\",\"subtitle\":\"排查步骤\",\"subsubtitle\":\"步骤3: 查询数据库慢查询日志\"}"),
                result("generic", "## 告警名称\n- **告警名**: `HighDiskUsage`", "{\"chunkId\":\"generic\",\"_file_name\":\"disk_high_usage.md\",\"subtitle\":\"告警名称\"}")
        );
        List<String> signals = querySignals(service, rewrittenQuery.getOriginalQuery(), rewrittenQuery);
        applySignalCoverage(service, candidates, signals);

        List<VectorSearchService.SearchResult> rescued = selectSignalRescueCandidates(
                service,
                rewrittenQuery,
                candidates,
                signals
        );

        assertEquals(1, rescued.size());
        assertEquals("logrotate", rescued.get(0).getId());
        assertTrue(rescued.get(0).isRescueCandidate());
        assertTrue(rescued.get(0).getSignalCoverageScore() > 0);
    }

    @Test
    void matchesCompactQuestionSignalAgainstSpacedHeadingForRescue() throws Exception {
        VectorSearchService service = service(mock(KnowledgeSegmentService.class));
        RagQueryRewriteService.RewrittenQuery rewrittenQuery = new RagQueryRewriteService.RewrittenQuery(
                "question1 示例图片",
                "question1 示例图片",
                "question1 示例图片",
                List.of("question1", "示例图片"),
                null,
                List.of()
        );
        VectorSearchService.SearchResult questionOne = result("question-1", """
                ## Question 1

                使用 HTML 表格制作课程表。
                """, "{\"chunkId\":\"question-1\",\"_file_name\":\"Lab 9.pdf\"}");
        VectorSearchService.SearchResult questionTwo = result("question-2", """
                ## Question 2

                使用 HTML 表单制作登录页面。
                """, "{\"chunkId\":\"question-2\",\"_file_name\":\"Lab 9.pdf\"}");
        List<VectorSearchService.SearchResult> candidates = List.of(questionTwo, questionOne);
        List<String> signals = querySignals(service, rewrittenQuery.getOriginalQuery(), rewrittenQuery);

        applySignalCoverage(service, candidates, signals);
        List<VectorSearchService.SearchResult> rescued = selectSignalRescueCandidates(
                service,
                rewrittenQuery,
                candidates,
                signals
        );

        assertEquals(1, rescued.size());
        assertEquals("question-1", rescued.get(0).getId());
        assertTrue(rescued.get(0).isRescueCandidate());
        assertTrue(rescued.get(0).getMatchedSignals().contains("question1"));
    }

    @Test
    void prepareCandidatesKeepsRescueCandidateAheadOfGenericHighScore() throws Exception {
        VectorSearchService service = service(mock(KnowledgeSegmentService.class));
        RagQueryRewriteService.RewrittenQuery rewrittenQuery = new RagQueryRewriteService.RewrittenQuery(
                "HighDiskUsage 缓存 LRU Redis",
                "HighDiskUsage 磁盘使用率过高 缓存 LRU Redis",
                "HighDiskUsage 缓存 LRU Redis",
                List.of("HighDiskUsage", "缓存", "LRU", "Redis"),
                "HighDiskUsage",
                List.of("disk_high_usage.md")
        );
        VectorSearchService.SearchResult rescue = result("cache", "限制缓存大小，实现LRU淘汰策略，使用Redis等外部缓存",
                "{\"chunkId\":\"cache\",\"_file_name\":\"disk_high_usage.md\",\"subtitle\":\"原因5: 应用缓存文件过多\"}");
        rescue.setScore(0.1f);
        rescue.setRescueCandidate(true);
        VectorSearchService.SearchResult generic = result("generic", "## 告警名称\n- **告警名**: `HighDiskUsage`",
                "{\"chunkId\":\"generic\",\"_file_name\":\"disk_high_usage.md\",\"subtitle\":\"告警名称\"}");
        generic.setScore(0.9f);

        List<VectorSearchService.SearchResult> candidates = prepareCandidates(
                service,
                List.of(generic),
                List.of(rescue),
                List.of(rescue),
                rewrittenQuery,
                5
        );

        assertEquals("cache", candidates.get(0).getId());
        assertTrue(candidates.get(0).isRescueCandidate());
    }

    @Test
    void sectionMatchBoostsRequestedHeadingAheadOfGenericHighScore() throws Exception {
        VectorSearchService service = service(mock(KnowledgeSegmentService.class));
        RagQueryRewriteService.RewrittenQuery rewrittenQuery = new RagQueryRewriteService.RewrittenQuery(
                "HighMemoryUsage 运维团队 联系方式",
                "HighMemoryUsage 运维团队 联系方式",
                "HighMemoryUsage 运维团队 联系方式",
                List.of("HighMemoryUsage", "联系方式"),
                "HighMemoryUsage",
                List.of()
        );
        VectorSearchService.SearchResult contact = result("contact", """
                # 内存使用率过高告警处理方案
                ## 联系方式
                - **运维团队**: ops-team@company.com
                """, "{\"chunkId\":\"contact\",\"_file_name\":\"memory.md\",\"subtitle\":\"联系方式\"}");
        contact.setScore(0.1f);
        VectorSearchService.SearchResult generic = result("generic", """
                # 内存使用率过高告警处理方案
                ## 告警名称
                - **告警名**: `HighMemoryUsage`
                """, "{\"chunkId\":\"generic\",\"_file_name\":\"memory.md\",\"subtitle\":\"告警名称\"}");
        generic.setScore(0.9f);

        List<String> sectionSignals = querySectionSignals(service, rewrittenQuery.getOriginalQuery(), rewrittenQuery);
        applySectionMatch(service, List.of(contact, generic), sectionSignals);

        List<VectorSearchService.SearchResult> candidates = prepareCandidates(
                service,
                List.of(generic, contact),
                List.of(),
                List.of(),
                rewrittenQuery,
                2
        );

        assertEquals("contact", candidates.get(0).getId());
        assertTrue(candidates.get(0).getSectionMatchScore() > 0);
    }

    @SuppressWarnings("unchecked")
    private List<VectorSearchService.SearchResult> expandParentChunks(VectorSearchService service,
                                                                      List<VectorSearchService.SearchResult> results)
            throws Exception {
        Method method = VectorSearchService.class.getDeclaredMethod("expandParentChunks", List.class);
        method.setAccessible(true);
        return (List<VectorSearchService.SearchResult>) method.invoke(service, results);
    }

    @SuppressWarnings("unchecked")
    private List<VectorSearchService.SearchResult> selectSignalRescueCandidates(
            VectorSearchService service,
            RagQueryRewriteService.RewrittenQuery rewrittenQuery,
            List<VectorSearchService.SearchResult> candidates,
            List<String> signals
    ) throws Exception {
        Method method = VectorSearchService.class.getDeclaredMethod(
                "selectSignalRescueCandidates",
                RagQueryRewriteService.RewrittenQuery.class,
                List.class,
                List.class
        );
        method.setAccessible(true);
        return (List<VectorSearchService.SearchResult>) method.invoke(service, rewrittenQuery, candidates, signals);
    }

    @SuppressWarnings("unchecked")
    private List<String> querySignals(VectorSearchService service,
                                      String query,
                                      RagQueryRewriteService.RewrittenQuery rewrittenQuery) throws Exception {
        Method method = VectorSearchService.class.getDeclaredMethod(
                "querySignals",
                String.class,
                RagQueryRewriteService.RewrittenQuery.class
        );
        method.setAccessible(true);
        return (List<String>) method.invoke(service, query, rewrittenQuery);
    }

    private void applySignalCoverage(VectorSearchService service,
                                     List<VectorSearchService.SearchResult> candidates,
                                     List<String> signals) throws Exception {
        Method method = VectorSearchService.class.getDeclaredMethod(
                "applySignalCoverage",
                List.class,
                List.class
        );
        method.setAccessible(true);
        method.invoke(service, candidates, signals);
    }

    @SuppressWarnings("unchecked")
    private List<String> querySectionSignals(VectorSearchService service,
                                             String query,
                                             RagQueryRewriteService.RewrittenQuery rewrittenQuery) throws Exception {
        Method method = VectorSearchService.class.getDeclaredMethod(
                "querySectionSignals",
                String.class,
                RagQueryRewriteService.RewrittenQuery.class
        );
        method.setAccessible(true);
        return (List<String>) method.invoke(service, query, rewrittenQuery);
    }

    private void applySectionMatch(VectorSearchService service,
                                   List<VectorSearchService.SearchResult> candidates,
                                   List<String> signals) throws Exception {
        Method method = VectorSearchService.class.getDeclaredMethod(
                "applySectionMatch",
                List.class,
                List.class
        );
        method.setAccessible(true);
        method.invoke(service, candidates, signals);
    }

    @SuppressWarnings("unchecked")
    private List<VectorSearchService.SearchResult> prepareCandidates(
            VectorSearchService service,
            List<VectorSearchService.SearchResult> vectorCandidates,
            List<VectorSearchService.SearchResult> bm25Candidates,
            List<VectorSearchService.SearchResult> rescueCandidates,
            RagQueryRewriteService.RewrittenQuery rewrittenQuery,
            int effectiveCandidateTopK
    ) throws Exception {
        Method method = VectorSearchService.class.getDeclaredMethod(
                "prepareCandidates",
                List.class,
                List.class,
                List.class,
                RagQueryRewriteService.RewrittenQuery.class,
                int.class
        );
        method.setAccessible(true);
        return (List<VectorSearchService.SearchResult>) method.invoke(
                service,
                vectorCandidates,
                bm25Candidates,
                rescueCandidates,
                rewrittenQuery,
                effectiveCandidateTopK
        );
    }

    private VectorSearchService service(KnowledgeSegmentService knowledgeSegmentService) {
        VectorSearchService service = new VectorSearchService();
        ReflectionTestUtils.setField(service, "knowledgeSegmentService", knowledgeSegmentService);
        return service;
    }

    private VectorSearchService.SearchResult result(String id, String content, String metadata) {
        VectorSearchService.SearchResult result = new VectorSearchService.SearchResult();
        result.setId(id);
        result.setContent(content);
        result.setMetadata(metadata);
        return result;
    }
}
