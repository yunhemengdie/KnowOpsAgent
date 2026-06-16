# 养殖智能化论文推送功能实现计划

## 目标

1. **论文聚合推送**：从 arXiv + GitHub 拉取最近 7 天内与"养殖智能化"相关的论文/仓库，前端弹窗展示，支持"再来10篇"。
2. **导入到会话**：用户可勾选多篇文献，批量导入到已有会话或新建会话中（摘要文本走已有的文档处理管道向量化，后续可在该会话内 RAG 检索）。

---

## 与 Auto206Agent 的差异和优化

| 对比点 | Auto206Agent | KnowOpsAgent（本次） |
|--------|-------------|---------------------|
| 会话池存储 | 纯内存 ConcurrentHashMap，重启丢失，无主动回收 | **Redis 缓存**，带 TTL 自动过期（项目已有 Redis），重启不丢 |
| 去重范围 | 仅同一会话内不重复 | 同上（跨会话不重复属于用户级功能，暂不做） |
| HTTP 客户端 | OkHttp（需额外依赖） | **Spring WebClient**（spring-boot-starter-web 已有，异步非阻塞） |
| 关键词 | 自动驾驶 | **养殖智能化**（智慧养殖/precision livestock/aquaculture/IoT + farming 等） |
| 导入到会话 | 无 | ✅ 批量勾选 → 选目标会话或新建 → 摘要文本走 DocumentProcessService 向量化 |
| 前端 | 内嵌同一 SPA 弹窗 | 同样侧栏按钮 + 弹窗，增加 checkbox 和会话选择器 |

---

## 核心设计

### 一、后端 — ResearchFeedService

#### 1.1 配置 `ResearchFeedProperties`

```yaml
research-feed:
  enabled: true
  github-token: ""                 # 可选 PAT
  connect-timeout-ms: 15000
  read-timeout-ms: 30000
  session-ttl-seconds: 86400        # Redis key TTL（1天）
  arxiv-categories: "cs.AI,cs.CV,cs.SY,cs.RO"
  arxiv-max-results: 50
  github-per-page: 30
```

对应 Java 配置类 `ResearchFeedProperties`（`@ConfigurationProperties(prefix = "research-feed")`）。

#### 1.2 核心类 `ResearchFeedService`

```
fetchArxiv()  → 解析 Atom XML
fetchGithub() → 解析 JSON
dedupeAndFilter() → URL去重 + 时间窗口 + 关键词
```

**关键词列表（养殖智能化）**：
- 中文相关：智慧养殖、智能养殖、精准养殖、水产养殖、畜牧、禽类
- 英文相关：precision livestock, smart farming, aquaculture, poultry, IoT farming, animal husbandry, livestock monitoring, automated feeding, disease detection + livestock/poultry/fish

**arXiv query**：
```
(cat:cs.AI OR cat:cs.CV OR cat:cs.SY) AND (all:"precision livestock" OR all:"smart farming" OR all:"aquaculture" OR all:"livestock monitoring" OR all:"poultry" OR all:"animal husbandry")
```

**GitHub query**：
```
(smart farming OR precision livestock OR aquaculture OR livestock monitoring OR IoT farming) pushed:>{weekStart}
```

#### 1.3 会话池 — Redis 存储

用 `StringRedisTemplate` 代替 `ConcurrentHashMap`：

- Key: `research-feed:session:{sessionId}`
- Value: JSON（pool 列表 + servedUrls 集合 + weekStart/weekEnd）
- TTL: 30 分钟（`research-feed.session-ttl-seconds`）

好处：
- 重启后不丢失
- 天然过期回收，无内存泄漏
- 多实例部署 `more` 接口不会找不到 session

#### 1.4 DTO

```java
public class ResearchFeedItemDto {
    private String source;      // "arXiv" / "GitHub"
    private String title;
    private String url;
    private String summary;     // 摘要（截取 320 字符）
    private String publishedAt; // ISO instant
}
```

### 二、后端 — ResearchFeedController

```
POST /api/research-feed/start        → 首批 10 条
POST /api/research-feed/more         → {sessionId} → 再来 10 条
POST /api/research-feed/import       → {sessionId?, items[], conversationId?} → 批量导入到会话
```

#### 2.1 `/import` 接口设计

请求体：
```json
{
  "items": [
    { "title": "...", "url": "...", "summary": "..." },
    ...
  ],
  "conversationId": "xxx"   // 可空：空则新建会话
}
```

处理逻辑：
1. 如果 `conversationId` 为空 → 调 `chatConversationService.createConversation(userId, "论文导入-" + LocalDate.now())`，得到新 conversationId。
2. 对每篇文献，将"标题 + URL + 摘要"拼成一份 `.md` 文本文件，调用 `DocumentProcessService.upload(virtualFile, conversationId)`。
   - 不需要真的从 arXiv 下载 PDF（太大、太慢）；只把结构化摘要当作文本文档，足以支撑 RAG 对话。
   - 多篇合并成一份文档或逐篇单独？→ **逐篇单独**，便于后续删除/追踪单篇。
3. 返回 `{ ok: true, conversationId, importedCount }` 给前端，前端可跳转到该会话。

#### 2.2 虚拟文件上传

`DocumentProcessService.upload` 接受 `MultipartFile`。为了不改接口签名，构造一个 `MockMultipartFile`（Spring 测试包有，但生产不引入）。

更优方案：新增一个内部方法 `uploadFromText(String fileName, String content, String conversationId)` 走同一管道（save KnowledgeDocument → publish event → 异步 split + embed）。

### 三、前端

#### 3.1 侧栏新增按钮

在 `index.html` 的 `.sidebar-content` 里，在"新建对话"按钮下面加一个"论文推送"按钮。

#### 3.2 弹窗结构

```html
<div id="researchFeedModal" class="modal" aria-hidden="true">
  <div class="modal-backdrop" id="researchFeedBackdrop"></div>
  <div class="modal-panel">
    <header>最近一周 · 养殖智能化相关论文与项目</header>
    <p id="researchFeedHint">...</p>
    <ul id="researchFeedList"><!-- 动态渲染 --></ul>
    <footer>
      <button id="researchFeedFetchBtn">获取最新</button>
      <button id="researchFeedMoreBtn" disabled>再来10篇</button>
      <button id="researchFeedImportBtn" disabled>导入到会话 (0)</button>
    </footer>
    <!-- 会话选择器（点导入后显示） -->
    <div id="researchFeedConvPicker" style="display:none">
      <select id="researchFeedConvSelect">
        <option value="">-- 新建会话 --</option>
        <!-- 动态填充已有会话 -->
      </select>
      <button id="researchFeedConfirmImport">确认导入</button>
    </div>
  </div>
</div>
```

#### 3.3 交互逻辑（app.js）

- 每条渲染时带 `<input type="checkbox" data-url="...">`。
- 勾选时更新"导入到会话 (N)"按钮计数。
- 点"导入到会话" → 显示会话选择器，拉取 `/api/chat/history?userId=xxx` 填充下拉。
- 点"确认导入" → `POST /api/research-feed/import`。
- 导入成功后 toast 提示 + 可选跳转到目标会话。

---

## 改动文件清单

| 文件 | 改动 |
|------|------|
| `pom.xml` | 不需要新依赖（Spring WebClient 用 RestTemplate 替代即可，或用 java.net.http.HttpClient） |
| **新增** `config/ResearchFeedProperties.java` | 配置类 |
| **新增** `dto/ResearchFeedItemDto.java` | DTO |
| **新增** `service/ResearchFeedService.java` | arXiv + GitHub 拉取、去重过滤、Redis 会话管理 |
| **新增** `controller/ResearchFeedController.java` | 3 个接口（start / more / import） |
| `document/service/DocumentProcessService.java` | 新增 `uploadFromText(String fileName, String content, String conversationId)` 方法 |
| `document/service/impl/DocumentProcessServiceImpl.java` | 实现 `uploadFromText` |
| `application.yml` | 新增 `research-feed` 配置段 |
| `static/index.html` | 侧栏按钮 + 弹窗 HTML |
| `static/app.js` | 论文推送弹窗交互逻辑 |
| `static/styles.css`（如有）| 弹窗样式 |

---

## 相比 Auto206Agent 的优化总结

1. **Redis 替代内存** — 自动 TTL 回收（1 天），无泄漏；重启不丢；天然多实例友好。
2. **uploadFromText 内部方法** — 利用已有 DB + 事件管道（split → embed），无需构造 MultipartFile hack。
3. **会话隔离天然适配** — `conversationId` 已打入 metadata 标签（你刚做的 PLAN-session-isolation），导入的文献自动只在目标会话可检索。
4. **批量勾选 + 会话选择器** — 比 Auto206Agent（纯展示无导入）多了闭环的"看 → 选 → 用"。
5. **Java 标准 HttpClient** — 不引入 OkHttp 新依赖，用 `java.net.http.HttpClient`（JDK 11+，项目是 JDK 21）。

---

## 不做（排除项）

- 不下载论文 PDF 原文：arXiv PDF 大且解析复杂；摘要已够 RAG 对话定位价值。
- 不做定时推送到飞书/邮箱：本次只做前端手动获取。
- 不做用户级跨会话去重：需要持久化用户阅读记录，属于后续优化。
- 不做全文翻译：摘要保持原文（英文），用户在对话中可以问 Agent 翻译。
