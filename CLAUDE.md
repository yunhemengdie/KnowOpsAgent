# CLAUDE.md

本文件为 Claude Code (claude.ai/code) 在本仓库中处理代码时提供指引。

## 常用命令

### 构建与运行
```bash
mvn clean install                    # 构建项目
mvn spring-boot:run                  # 前台运行（端口 9900）
make init                            # 一键启动：通过 docker compose 启动 Milvus，启动应用，等待 /milvus/health，然后导入 aiops-docs/*.md
make start / make stop / make restart # 后台生命周期管理（写入 server.pid、server.log）
make up / make down                  # 仅启动 vector-database.yml 中的 Milvus 栈（Milvus + etcd + MinIO + Attu UI，端口 8000）
make upload                          # 将所有 aiops-docs/*.md POST 到 /api/upload（重新索引知识库）
```

本项目没有测试套件 —— `pom.xml` 未声明任何测试依赖，也没有 `src/test` 目录。请勿运行 `mvn test`。

### 必需的环境变量
```bash
export DASHSCOPE_API_KEY=<your-key>  # 同时被 spring.ai.dashscope.api-key 和 dashscope.api.key 读取（用于两条不同的代码路径）
```
如果该变量缺失或仍为 `your-api-key-here`，应用会在 `VectorEmbeddingService.init()` 中快速失败。

## 架构

### 两条并行的 AI 流程共用一个 Controller

`ChatController`（`/api/*`）是唯一入口，但会路由到两套截然不同的技术栈：

1. **对话式聊天**（`/api/chat`、`/api/chat_stream`）→ `ChatService` 构建一个单一的 `ReactAgent`（Spring AI Alibaba 的 `com.alibaba.cloud.ai.graph.agent`），它一次性可访问*所有*工具。历史消息保存在 `ChatController.SessionInfo` 中（内存中的 `ConcurrentHashMap`，最多保留 6 对用户/助手消息，自动裁剪）。系统提示词在每次请求时都会重建，并将裁剪后的历史以纯文本形式嵌入，而不是以带角色标签的消息形式传递。

2. **AIOps**（`/api/ai_ops`）→ `AiOpsService` 构建一个 `SupervisorAgent`，用于编排两个子 `ReactAgent`：
   - `planner_agent`（outputKey 为 `planner_plan`）—— 决定 PLAN/EXECUTE/FINISH，并撰写最终的 Markdown 报告
   - `executor_agent`（outputKey 为 `executor_feedback`）—— 仅执行 planner 给出的第一步
   Supervisor 在 planner ↔ executor 之间循环，直到 decision=FINISH。最终的 Markdown 报告通过 `state.value("planner_plan")` 从 `OverAllState` 中读取，并以每段 50 字符的 SSE 块流式推送给客户端。

planner 必须遵循的 Markdown 模板在 `AiOpsService.buildPlannerPrompt()` 中逐字定义 —— 修改输出格式时请编辑该提示词。

### 工具装配存在 Mock/Real 分支

每个 agent 会获得两类工具：
- `methodTools` —— `DateTimeTools`、`InternalDocsTools`、`QueryMetricsTools`、`QueryLogsTools` 上以 `@Tool` 注解的 Java 方法
- `tools` —— 由 `ToolCallbackProvider` 提供的 `ToolCallback[]`（由 Spring AI 的 MCP starter 提供，当前配置指向腾讯云 SSE MCP 服务器）

`QueryLogsTools` 通过 `@Autowired(required = false)` 注入，工具数组在 `ChatService.buildMethodToolsArray()` / `AiOpsService.buildMethodToolsArray()` 中构建。当 MCP 提供日志工具时，`QueryLogsTools` 会被跳过以避免重复；处于 mock 模式时则会被包含。两个开关控制此行为：
- `prometheus.mock-enabled` —— `QueryMetricsTools` 返回 3 条硬编码告警（HighCPUUsage、HighMemoryUsage、SlowResponse），而不调用 Prometheus
- `cls.mock-enabled` —— `QueryLogsTools` 根据查询字符串生成合成的日志条目，而不调用 CLS

`QueryMetricsTools.buildMockAlerts()` 中的 mock 告警刻意与 `aiops-docs/` 中的 runbook 对齐，使得 `make init` + `/api/ai_ops` 在不依赖任何外部服务的情况下就能产出一个连贯的演示。

### RAG 流水线

`FileUploadController` → `VectorIndexService.indexSingleFile()`：
1. 读取文件，调用 `deleteExistingData()` 通过 `metadata["_source"] == "<normalized path>"` 删除先前的分块（路径会被规范化为正斜杠以保证跨平台安全）
2. `DocumentChunkService.chunkDocument()` 将文档切分为 ≤800 字符的分块，重叠 100 字符
3. 每个分块通过 `VectorEmbeddingService`（DashScope 的 `text-embedding-v4`，1024 维）进行向量化并插入到 Milvus

`InternalDocsTools.queryInternalDocs` 和 `RagService.queryStream` 都会针对同一个集合调用 `VectorSearchService.searchSimilarDocuments(query, topK=3)`。聊天侧路径（通过 `InternalDocsTools`）返回原始 JSON 供 LLM 消费；`RagService` 是独立的顶层 RAG 流程，它构建自己的 DashScope `Generation` 客户端，目前并未通过 `ChatController` 暴露 —— 请注意这是两条独立的代码路径，访问的却是同一个向量存储。

### Milvus 集合契约

集合名为 `biz`（在 `MilvusConstants` 中以常量定义）。Schema 在首次启动时由 `MilvusClientFactory.createBizCollection()` 创建：
- `id` VARCHAR(256) 主键 —— 由 `_source + chunkIndex` 派生的 UUID（保证重新索引的幂等性）
- `vector` FloatVector(1024)，IVF_FLAT 索引，L2 度量，`nlist=128`
- `content` VARCHAR(8192)
- `metadata` JSON —— 必须包含 `_source`、`_extension`、`_file_name`、`chunkIndex`、`totalChunks`

如果修改了 `VECTOR_DIM`、嵌入模型或 schema，请删除该集合（`org.yun.tool` 中的 `DropCollection.java` 是辅助工具）—— `MilvusClientFactory` 仅在集合不存在时才会创建它。

### DashScope 被刻意配置了两次

- `spring.ai.dashscope.api-key` —— 由 Spring AI Alibaba starter 使用（chat 模型、ReactAgent）
- `dashscope.api.key` —— 由 `VectorEmbeddingService` 和 `RagService` 使用，它们直接调用原生 `com.alibaba.dashscope` SDK，并全局设置 `Constants.apiKey`

两者都默认取自 `${DASHSCOPE_API_KEY}`。在合并它们之前，请先验证两条代码路径仍能正常工作。

### 值得了解的配置开关

| 属性 | 作用 |
|---|---|
| `rag.top-k` | `InternalDocsTools` 和 `RagService` 返回给 LLM 的分块数量 |
| `rag.model` | 旧版 `RagService` 使用的模型名（chat/agent 路径使用 `DashScopeChatModel.DEFAULT_MODEL_NAME`） |
| `document.chunk.max-size` / `overlap` | `DocumentChunkService` 在索引阶段使用的分块参数 |
| `spring.ai.mcp.client.sse.connections.tencent-cls.*` | MCP 服务器 URL + SSE 端点。`application.yml` 中的 SSE 端点是占位符（`/sse/92XXXXXXXXb4`）—— 在依赖真实 CLS 查询前请先设置好 |
| `file.upload.allowed-extensions` | 当前仅支持 `txt,md` |
