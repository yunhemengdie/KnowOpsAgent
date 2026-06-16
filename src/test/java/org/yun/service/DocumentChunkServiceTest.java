package org.yun.service;

import org.yun.config.DocumentChunkConfig;
import org.yun.constant.MetadataKeys;
import org.yun.dto.DocumentChunk;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DocumentChunkServiceTest {

    @Test
    void splitsMarkdownByHeadersWithMetadata() {
        DocumentChunkService service = service(200, 20);

        List<DocumentChunk> chunks = service.chunkDocument("""
                # CPU Runbook
                intro
                ## Check Load
                use top
                """, "cpu.md");

        assertEquals(1, chunks.size());
        assertEquals("CPU Runbook", chunks.get(0).getMetadata().get(MetadataKeys.TITLE));
        assertFalse(chunks.get(0).getMetadata().containsKey(MetadataKeys.SUBTITLE));
        assertTrue(chunks.get(0).getContent().contains("## Check Load"));
        assertTrue(chunks.get(0).getContent().contains("use top"));
        assertEquals(0, chunks.get(0).getSkipEmbedding());
        assertNull(chunks.get(0).getParentChunkId());
    }

    @Test
    void createsParentAndChildrenForLongSection() {
        DocumentChunkService service = service(20, 5);

        List<DocumentChunk> chunks = service.chunkDocument("# A\n"
                + "第一句。" + "第二句。" + "第三句。" + "第四句。" + "第五句。", "long.md");

        assertFalse(chunks.isEmpty());
        DocumentChunk parent = chunks.get(0);
        assertEquals(1, parent.getSkipEmbedding());
        assertNotNull(parent.getChunkId());
        assertNull(parent.getParentChunkId());

        List<DocumentChunk> children = chunks.stream()
                .filter(chunk -> chunk.getSkipEmbedding() == 0)
                .toList();
        assertTrue(children.size() > 1);
        assertTrue(children.stream().allMatch(chunk -> parent.getChunkId().equals(chunk.getParentChunkId())));
        assertTrue(children.stream().allMatch(chunk -> parent.getChunkId().equals(chunk.getMetadata().get(MetadataKeys.PARENT_CHUNK_ID))));
        assertTrue(children.stream().allMatch(chunk -> chunk.getContent().startsWith("# A")));
    }

    @Test
    void ignoresHeadersInsideFencedCodeBlock() {
        DocumentChunkService service = service(500, 20);

        List<DocumentChunk> chunks = service.chunkDocument("""
                # Real Title
                ```text
                # Not A Header
                ```
                after
                """, "code.md");

        assertEquals(1, chunks.size());
        assertEquals("Real Title", chunks.get(0).getMetadata().get(MetadataKeys.TITLE));
        assertTrue(chunks.get(0).getContent().contains("# Not A Header"));
        assertFalse(chunks.get(0).getMetadata().containsValue("Not A Header"));
    }

    @Test
    void keepsFencedCodeBlockIntactWhenSectionIsLong() {
        DocumentChunkService service = service(90, 10);

        List<DocumentChunk> chunks = service.chunkDocument("""
                # Code Runbook
                before paragraph has enough content to make this section long.
                ```bash
                echo start
                # still not a title
                echo done
                ```
                after paragraph has enough content to force another semantic chunk.
                """, "code-long.md");

        List<DocumentChunk> children = embeddedChildren(chunks);
        assertTrue(children.size() > 1);
        DocumentChunk codeChunk = children.stream()
                .filter(chunk -> chunk.getContent().contains("echo start"))
                .findFirst()
                .orElseThrow();

        assertTrue(codeChunk.getContent().contains("```bash"));
        assertTrue(codeChunk.getContent().contains("# still not a title"));
        assertTrue(codeChunk.getContent().contains("```"));
        assertEquals("Code Runbook", codeChunk.getMetadata().get(MetadataKeys.TITLE));
    }

    @Test
    void keepsMarkdownTableRowsTogetherWhenSectionIsLong() {
        DocumentChunkService service = service(130, 10);

        List<DocumentChunk> chunks = service.chunkDocument("""
                # Table Runbook
                intro text that makes the section longer than one small chunk.
                | 告警 | 原因 | 处理 |
                | --- | --- | --- |
                | CPU High | 进程占用高 | 使用 top 定位进程 |
                | Disk High | 日志增长快 | 清理并检查 logrotate |
                outro text that should be placed in another semantic block.
                """, "table.md");

        List<DocumentChunk> children = embeddedChildren(chunks);
        DocumentChunk tableChunk = children.stream()
                .filter(chunk -> chunk.getContent().contains("| CPU High |"))
                .findFirst()
                .orElseThrow();

        assertTrue(tableChunk.getContent().contains("| 告警 | 原因 | 处理 |"));
        assertTrue(tableChunk.getContent().contains("| CPU High | 进程占用高 | 使用 top 定位进程 |"));
        assertTrue(tableChunk.getContent().contains("| Disk High | 日志增长快 | 清理并检查 logrotate |"));
    }

    @Test
    void splitsRunbookBySemanticBlocksAndAddsHeadingContext() {
        DocumentChunkService service = service(120, 20);

        List<DocumentChunk> chunks = service.chunkDocument("""
                # CPU 使用率过高告警处理方案
                ## 排查步骤
                ### 步骤1: 获取当前时间
                使用 `get_current_time` 确认告警窗口。
                ### 步骤2: 查询系统日志
                使用 `query_logs` 查询 CPU 相关日志，关注进程名称和请求路径。
                ### 步骤3: 分析 CPU 消耗进程
                如果是单个进程占用高，先扩容再保留现场。
                """, "cpu.md");

        List<DocumentChunk> children = embeddedChildren(chunks);
        assertTrue(children.size() > 1);
        assertTrue(children.stream().anyMatch(chunk -> chunk.getContent().startsWith("""
                # CPU 使用率过高告警处理方案
                ## 排查步骤
                ### 步骤2: 查询系统日志""")));
        assertTrue(children.stream().allMatch(chunk -> chunk.getContent().contains("# CPU 使用率过高告警处理方案")));
    }

    @Test
    void packsCpuRunbookStepsAndPreservesListNewlines() {
        DocumentChunkService service = service(1200, 120);

        List<DocumentChunk> chunks = service.chunkDocument("""
                # CPU使用率过高告警处理方案

                ## 告警名称
                - **告警名**: `HighCPUUsage`
                - **告警级别**: 严重
                - **触发条件**: CPU使用率持续5分钟超过80%

                ## 问题描述
                当服务器或容器的CPU使用率持续超过80%时，可能导致：
                - 应用响应变慢
                - 请求超时增加
                - 系统负载过高

                ## 排查步骤

                ### 步骤1: 获取当前时间
                **工具**: `get_current_time`
                **目的**: 确定告警发生的时间范围，用于后续日志查询

                ### 步骤2: 查询系统日志
                **工具**: `query_logs`
                **参数要求**:
                - **地域**: `ap-shanghai` (上海)
                - **日志主题**: `system-metrics`
                - **时间范围**: 最近30分钟

                ### 步骤3: 分析CPU消耗进程
                查看日志中的进程信息，重点关注：
                - 进程名称和PID
                - CPU占用百分比

                ### 步骤4: 查询应用日志
                **工具**: `query_logs`
                **参数要求**:
                - **日志主题**: `application-logs`
                - **时间范围**: 与告警时间一致
                """, "cpu.md");

        assertTrue(chunks.stream().noneMatch(chunk -> containsOnlyMarkdownHeadings(chunk.getContent())));
        assertTrue(chunks.get(0).getContent().contains("- **告警名**: `HighCPUUsage`"));
        assertTrue(chunks.get(0).getContent().contains("可能导致：\n- 应用响应变慢\n- 请求超时增加"));

        DocumentChunk stepsChunk = chunks.stream()
                .filter(chunk -> chunk.getContent().contains("## 排查步骤"))
                .findFirst()
                .orElseThrow();
        assertTrue(stepsChunk.getContent().contains("### 步骤1: 获取当前时间"));
        assertTrue(stepsChunk.getContent().contains("### 步骤2: 查询系统日志"));
        assertTrue(stepsChunk.getContent().contains("### 步骤3: 分析CPU消耗进程"));
        assertTrue(stepsChunk.getContent().contains("### 步骤4: 查询应用日志"));
        assertEquals("CPU使用率过高告警处理方案", stepsChunk.getMetadata().get(MetadataKeys.TITLE));
        assertFalse(stepsChunk.getMetadata().containsKey(MetadataKeys.SUBSUBTITLE));
    }

    @Test
    void realCpuRunbookDoesNotCreateTitleOnlyChunksAndKeepsStepsTogether() throws IOException {
        DocumentChunkService service = service(1200, 120);
        String content = Files.readString(Path.of("aiops-docs", "cpu_high_usage.md"));

        List<DocumentChunk> chunks = service.chunkDocument(content, "cpu_high_usage.md");

        assertTrue(chunks.stream().noneMatch(chunk -> containsOnlyMarkdownHeadings(chunk.getContent())));
        assertTrue(chunks.stream().anyMatch(chunk -> chunk.getContent().contains("可能导致：\n- 应用响应变慢\n- 请求超时增加")));

        DocumentChunk stepsChunk = chunks.stream()
                .filter(chunk -> chunk.getContent().contains("## 排查步骤"))
                .findFirst()
                .orElseThrow();
        assertTrue(stepsChunk.getContent().contains("### 步骤1: 获取当前时间"));
        assertTrue(stepsChunk.getContent().contains("### 步骤2: 查询系统日志"));
        assertTrue(stepsChunk.getContent().contains("### 步骤3: 分析CPU消耗进程"));
        assertTrue(stepsChunk.getContent().contains("### 步骤4: 查询应用日志"));
    }

    private DocumentChunkService service(int maxSize, int overlap) {
        DocumentChunkConfig config = new DocumentChunkConfig();
        config.setMaxSize(maxSize);
        config.setOverlap(overlap);
        return new DocumentChunkService(config);
    }

    private List<DocumentChunk> embeddedChildren(List<DocumentChunk> chunks) {
        return chunks.stream()
                .filter(chunk -> chunk.getSkipEmbedding() == 0)
                .toList();
    }

    private boolean containsOnlyMarkdownHeadings(String content) {
        if (content == null || content.isBlank()) {
            return true;
        }
        for (String line : content.split("\\R")) {
            String stripped = line.trim();
            if (stripped.isEmpty()) {
                continue;
            }
            if (!stripped.matches("#{1,6}(?:\\s+.*)?")) {
                return false;
            }
        }
        return true;
    }
}
