# 会话文件隔离（Session-Scoped RAG）实现计划

## 目标

让用户通过对话上传的文件**只在对应会话内可检索到**，不同会话之间互不可见。
全局知识库（管理端上传 / 批量索引）的文档所有会话共享。

---

## 与 Auto206Agent 参考方案的差异

KnowOpsAgent 的文档处理架构更"正规"：有 `KnowledgeDocument` + `KnowledgeSegment` DB 表、异步事件流水线（upload → split → embed）。
Auto206Agent 则比较直接：上传 → 立即切片 → 写 Milvus，没有 DB 中间层。

因此不照搬 Auto206Agent 的 `session-rag-store` 物理隔离目录方案，而是基于 KnowOpsAgent 已有的 DB + Milvus 管道做更优雅的实现。

---

## 核心设计

### 一、数据模型层（打标签）

1. `MetadataKeys` 新增两个常量：
   - `KB_SCOPE = "_kb_scope"`（值为 `"global"` 或 `"session"`）
   - `SESSION_ID = "_session_id"`（会话 ID）

2. `KnowledgeDocument` 新增字段：
   - `conversationId`（nullable，关联哪个会话；null = 全局）

3. `DocumentProcessServiceImpl.split()` 构建 metadata 时，如果 document 有 conversationId，则写入：
   ```java
   metadata.put(MetadataKeys.KB_SCOPE, "session");
   metadata.put(MetadataKeys.SESSION_ID, document.getConversationId());
   ```
   否则：
   ```java
   metadata.put(MetadataKeys.KB_SCOPE, "global");
   ```

### 二、上传入口（接收 conversationId）

4. `FileUploadController.upload()` 新增可选参数 `@RequestParam(value = "conversationId", required = false)`
5. `DocumentProcessService.upload(file, conversationId)` 新增重载
6. `DocumentProcessServiceImpl.upload()` 将 `conversationId` 写进 `KnowledgeDocument` 实体

### 三、检索过滤（按 conversationId 过滤）

7. `VectorSearchService` 所有搜索方法接受 `@Nullable String conversationId` 参数，内部构建 filter 表达式：
   ```
   (metadata["_kb_scope"] == "global") or (metadata["_kb_scope"] == "session" and metadata["_session_id"] == "<cid>")
   ```
   当 conversationId 为空时不加 filter（当前行为不变，全部可见——保持向后兼容）。

8. 在 `SearchReq.builder()`、`HybridSearchReq.builder()`、`AnnSearchReq.builder()` 上加 `.filter(expr)` 参数。

### 四、工具层（焊死 conversationId，解决跨线程问题）

9. `InternalDocsTools` 新增 `@Nullable String boundConversationId` 字段（同 Auto206Agent 的 `boundRagSessionId` 设计）

10. 新增方法 `scopedToConversation(String conversationId)` 返回带 conversationId 的副本

11. `queryInternalDocs` 调用检索时传入 `boundConversationId`

12. `ChatService.buildMethodToolsArray()` 接受 `@Nullable String conversationId` 参数，在绑定 assistantMessageId 的同时调用 `scopedToConversation(conversationId)` 进行作用域绑定

13. `ChatService.createReactAgent()` 新增 `conversationId` 参数一路透传

### 五、Controller 层（传入 conversationId）

14. `ChatController.prepareConversation()` 已有 `conversationId`，传给 `createReactAgent`
15. `chatStream` 同理

### 六、配置开关

16. 在 `application.yml` 新增配置：
    ```yaml
    rag:
      session-scoped-search: true   # 是否启用会话隔离过滤
    ```
    如果 false，搜索时不加 filter（全量可见），方便开发调试。

---

## 删除/清理

17. `ChatController.deleteConversation()` 已有删除逻辑。新增：在删除会话时，清除该会话关联的 `KnowledgeDocument`、`KnowledgeSegment` 数据，以及 Milvus 中对应 `_session_id` 的向量。

---

## 改动文件清单

| 文件 | 改动 |
|------|------|
| `MetadataKeys.java` | +2 常量 |
| `KnowledgeDocument.java` | +conversationId 字段 |
| DB schema（data.sql/migration） | knowledge_document 加 conversation_id 列 |
| `DocumentProcessService.java` | upload 接口新增重载 |
| `DocumentProcessServiceImpl.java` | upload 保存 conversationId；split 打标签 |
| `FileUploadController.java` | 接收 conversationId 参数 |
| `VectorSearchService.java` | 搜索方法加 filter 逻辑 |
| `InternalDocsTools.java` | +boundConversationId、scopedToConversation、resolveConversationId |
| `ChatService.java` | buildMethodToolsArray / createReactAgent 透传 conversationId |
| `ChatController.java` | prepareConversation 传 conversationId |
| `application.yml` | 新增 rag.session-scoped-search 配置 |
| `VectorIndexService.java` | deleteByConversationId 方法（清理用） |
| `ChatController.java` | deleteConversation 调清理 |

---

## 相比 Auto206Agent 的优化

1. **不需要物理隔离目录** — KnowOpsAgent 有 DB 管道，标签+过滤足矣，省去了文件复制和目录管理。
2. **不需要 ThreadLocal 兜底** — 直接在 `buildMethodToolsArray` 时焊死 conversationId 到工具副本，单一来源，逻辑更清晰。流式线程里不会出问题。
3. **有开关** — `session-scoped-search` 方便本地开发时关掉隔离，全库可见便于调试。
4. **有清理** — 删除会话时连带清理 Milvus 向量，Auto206Agent 没做这个。
5. **DB 可追溯** — `KnowledgeDocument.conversationId` 留下关联关系，方便后续做"会话附件管理"UI。

---

## 不做（排除项）

- 不做 `RagRequestContext` ThreadLocal —— 单一来源（焊死字段）比双保险更易维护。
- 不做物理目录隔离 —— DB 层面的隔离更干净。
- 不改 Milvus collection schema —— filter 表达式直接作用于 metadata JSON 字段，无需加 scalar 列。
