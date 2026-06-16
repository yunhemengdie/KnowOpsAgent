# KnowOpsAgent

> 面向知识问答、智能运维和研究资料检索的 AI Agent 平台。

## 项目简介

KnowOpsAgent 基于 Spring Boot、Spring AI Alibaba、DashScope 和 Milvus 构建，提供一个统一的对话入口，把企业知识库问答、AIOps 运维诊断、文档处理、论文搜索和多工具调用整合到同一个 Agent 工作台中。

项目当前聚焦三类场景：

1. **知识问答与 RAG**
   - 支持 Markdown/Text 文档上传、切分、向量化和检索增强问答。
   - 使用 Milvus 保存向量索引，DashScope 提供对话模型和 Embedding。
   - 支持多轮对话、流式输出、会话历史和引用结果。

2. **AIOps 智能运维**
   - 基于 Planner-Executor-Replanner 思路编排运维分析流程。
   - 支持告警分析、日志查询、指标查询、Runbook 检索和 Markdown 报告生成。
   - 可通过 mock 配置完成本地演示，也可接入 Prometheus、CLS、MCP 等真实工具。

3. **研究资料与论文搜索**
   - 内置 `academic-search` skill，可在主聊天中识别学术搜索意图。
   - 支持 arXiv 论文候选检索、摘要级阅读建议和结果导入工作流的演进。
   - 配套 research feed 能力，用于批量获取和导入研究资料。

## 核心特性

- **统一聊天入口**：`/api/chat` 与 `/api/chat_stream` 承载普通问答、RAG、工具调用和学术搜索。
- **Agent 工具体系**：通过 Spring AI Alibaba ReactAgent 接入时间、文档检索、指标、日志、论文搜索等工具。
- **文档知识库流水线**：上传文件后异步完成转换、切分、向量化、入库和会话级检索。
- **AIOps 流程编排**：Supervisor 调度 planner/executor 子 Agent，产出可读的运维诊断报告。
- **可演示本地环境**：提供 Docker Compose、Makefile、mock 数据和 RESTful API，便于快速启动。

## 技术栈

| 技术 | 版本 | 用途 |
| --- | --- | --- |
| Java | 21 | 后端开发语言 |
| Spring Boot | 3.2.0 | 应用框架 |
| Spring AI / Spring AI Alibaba | 1.1.x | ChatModel、Agent、MCP、Skills |
| DashScope | 2.17.0 | 对话模型、Embedding、重排 |
| Milvus | 2.6.10 | 向量数据库 |
| MySQL / MyBatis Plus | 8.x / 3.5.x | 会话、文档和分段元数据 |
| Redis | 7.x | 会话缓存、研究流缓存 |
| MinIO | 8.5.x SDK | 文档和解析产物对象存储 |

## 项目结构

```text
KnowOpsAgent/
├── src/main/java/org/yun/
│   ├── Main.java                         # Spring Boot 入口
│   ├── controller/                       # REST 与 SSE 接口
│   ├── service/                          # Chat、RAG、AIOps、向量、论文搜索服务
│   ├── agent/tool/                       # Agent 工具集
│   ├── document/                         # 文档实体、事件、处理流水线
│   ├── chat/                             # 会话、消息、引用响应
│   ├── intent/                           # 意图识别
│   ├── config/                           # Spring、Milvus、Redis、MinIO、MCP 配置
│   └── dto/                              # API 与工具 DTO
├── src/main/resources/
│   ├── static/                           # Web 调试界面
│   ├── skills/academic-search/SKILL.md   # 学术搜索 skill
│   ├── prompts/                          # 提示词模板
│   ├── application.example.yml           # 脱敏配置示例
│   ├── application.yml                   # 本地配置（不提交）
│   └── schema.sql                        # 数据库初始化脚本
├── aiops-docs/                           # 运维 Runbook 示例知识库
├── docs/superpowers/                     # 设计与实施文档
├── vector-database.yml                   # Milvus 相关容器
└── Makefile                              # 本地启动、停止、上传知识库脚本
```

## 核心接口

### 智能问答

```http
POST /api/chat_stream
Content-Type: application/json

{
  "Id": "session-123",
  "Question": "帮我分析这份运维文档里的 CPU 告警处理流程"
}
```

`/api/chat_stream` 使用 SSE 流式输出，适合前端聊天体验。`/api/chat` 返回一次性完整响应，适合脚本调用和调试。

### AIOps 报告

```http
POST /api/ai_ops
```

执行智能运维诊断流程，调用指标、日志和内部文档工具，最终生成 Markdown 运维报告。

### 文件与知识库

- `POST /api/upload`：上传文档并进入处理流水线。
- `GET /milvus/health`：检查 Milvus 连接和集合状态。
- `POST /api/chat/clear`：清理指定会话历史。
- `GET /api/chat/session/{sessionId}`：查看会话状态。

### 研究资料流

- `POST /api/research-feed/start`：获取首批研究资料。
- `POST /api/research-feed/more`：继续拉取更多结果。
- `POST /api/research-feed/import`：将选中的研究资料导入当前会话。

## 配置

### 配置文件

项目不提交真实 `application.yml`，该文件已在 `.gitignore` 中忽略。首次运行前，复制脱敏示例：

```bash
cp src/main/resources/application.example.yml src/main/resources/application.yml
```

然后在 `application.yml` 中填写本地数据库、对象存储、模型服务和第三方 API 密钥。开源提交时只保留 `application.example.yml`，不要把真实密钥写入 example、README 或 Java 代码。

### 必需配置项

`DASHSCOPE_API_KEY` 是核心配置，同时供 Spring AI Alibaba ChatModel 和原生 DashScope SDK 使用。可以直接写在本地 `application.yml`：

```yaml
spring:
  ai:
    dashscope:
      api-key: your-dashscope-api-key

dashscope:
  api:
    key: your-dashscope-api-key
```

也可以用环境变量覆盖：

```bash
export DASHSCOPE_API_KEY=your-dashscope-api-key
```

### 常用可选配置

```bash
export OPENAI_API_KEY=your-openai-compatible-key
export OPENAI_BASE_URL=https://your-openai-compatible-endpoint/v1
export GITHUB_TOKEN=your-github-token
export MINERU_TOKEN=your-mineru-token
export MINIO_ENDPOINT=http://localhost:9000
export MYSQL_PASSWORD=root
export REDIS_PASSWORD=root
export CLS_TOPIC_ID=your-cls-topic-id
export MCP_TENCENT_CLS_URL=http://localhost:3000
export MCP_TENCENT_CLS_SSE_ENDPOINT=/sse
```

### application.example.yml

完整脱敏配置见 `src/main/resources/application.example.yml`。关键结构如下：

```yaml
server:
  port: 9900

spring:
  datasource:
    url: ${MYSQL_URL:jdbc:mysql://localhost:3306/testdb?useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true}
    username: ${MYSQL_USERNAME:root}
    password: ${MYSQL_PASSWORD:root}
  data:
    redis:
      host: ${REDIS_HOST:127.0.0.1}
      port: ${REDIS_PORT:6380}
      password: ${REDIS_PASSWORD:root}
  ai:
    dashscope:
      api-key: ${DASHSCOPE_API_KEY:}

llm:
  provider: ${LLM_PROVIDER:openai}

openai:
  api-key: ${OPENAI_API_KEY:}
  base-url: ${OPENAI_BASE_URL:https://integrate.api.nvidia.com/v1}
  chat:
    model: ${OPENAI_CHAT_MODEL:z-ai/glm-5.1}

dashscope:
  api:
    key: ${DASHSCOPE_API_KEY:}
    base-url: ${DASHSCOPE_API_BASE_URL:https://dashscope.aliyuncs.com/api/v1}

milvus:
  host: ${MILVUS_HOST:localhost}
  port: ${MILVUS_PORT:19530}

minio:
  endpoint: ${MINIO_ENDPOINT:http://localhost:9000}
  access-key: ${MINIO_ACCESS_KEY:minioadmin}
  secret-key: ${MINIO_SECRET_KEY:minioadmin}

rag:
  top-k: ${RAG_TOP_K:5}
  model: ${RAG_MODEL:${CHAT_MODEL:glm-5.1}}

document:
  chunk:
    max-size: ${DOCUMENT_CHUNK_MAX_SIZE:1200}
    overlap: ${DOCUMENT_CHUNK_OVERLAP:120}
```

Markdown/Text 知识库文档会优先按标题、代码块、表格、列表和段落边界切分；中文 runbook 推荐 `max-size: 1200`，`overlap` 约为 10%。

## 快速开始

### 1. 启动向量数据库

```bash
docker compose -f vector-database.yml up -d
```

### 2. 启动应用

```bash
mvn clean install
mvn spring-boot:run
```

应用默认运行在：

```text
http://localhost:9900
```

### 3. 一键初始化

```bash
make init
```

`make init` 会启动 Milvus，启动应用，等待 `/milvus/health` 可用，然后上传 `aiops-docs/*.md` 作为演示知识库。

## 调用示例

```bash
# 上传文档
curl -X POST http://localhost:9900/api/upload \
  -F "file=@document.md"

# 普通问答
curl -X POST http://localhost:9900/api/chat \
  -H "Content-Type: application/json" \
  -d '{"Id":"test","Question":"什么是向量数据库？"}'

# 健康检查
curl http://localhost:9900/milvus/health
```

## 命名约定

- 项目名：`KnowOpsAgent`
- Maven 坐标：`org.yun:know-ops-agent`
- Java 根包名：`org.yun`
- Redis 缓存前缀：`know-ops-agent:*`

## 许可证

MIT
