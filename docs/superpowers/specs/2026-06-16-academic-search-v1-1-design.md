# Academic Search v1.1 可演示摘要级论文助手设计

## 目标

把当前已经接入 Spring AI Alibaba 官方 Skills 机制的 `academic-search` 能力，打磨成一个可演示的摘要级论文搜索助手。

v1.1 聚焦用户主动在主聊天里用中文自然语言找论文，例如：

> 帮我找最近关于智能养殖行为识别的论文。

系统应能稳定识别学术搜索意图，读取 `academic-search` skill，调用 `searchAcademicPapers`，返回 5-8 篇近 5 年内的 arXiv 候选论文，并给出摘要级阅读建议和少量优先阅读推荐。

## 非目标

- 不引入子 Agent。
- 不接入 Semantic Scholar、OpenAlex、Crossref 等多源检索。
- 不下载 PDF，不做全文精读。
- 不把搜索结果导入会话 RAG。
- 不生成完整综述、论文审稿意见或研究计划。
- 不替换当前 Spring AI Alibaba Skills 机制。

## 用户体验边界

### 默认场景

用户用中文或英文描述研究主题时，助手直接搜索并返回论文结果。

默认策略：

- 结果数量：5-8 篇。
- 时间范围：近 5 年。
- 搜索源：arXiv。
- 输出语言：跟随用户语言，中文问题用中文回答。
- 结果排序：相关性优先，其次新近度，再考虑摘要可读性。
- 辅助阅读深度：摘要级，不声称已阅读 PDF 全文。

### 宽泛问题

当用户问题能提取出基本主题时，先搜索，再在结尾建议细化方向。

当用户问题过宽或无法形成有效关键词时，最多追问一次。例如：

> 你更关注计算机视觉里的目标检测、行为识别、医学影像，还是多模态理解？

### 中文和口语化查询

当用户输入为中文或口语化表达时，进行轻量查询改写，把用户问题转成适合 arXiv 的英文关键词。

示例：

用户问题：

> 帮我找最近关于智能养殖行为识别的论文

内部查询可改写为：

> smart livestock behavior recognition computer vision animal behavior monitoring precision livestock farming

如果用户已经提供英文关键词、论文标题或 arXiv 术语，则优先直接搜索，不强制改写。

## 输出格式

每篇论文展示：

1. 标题
2. 日期
3. 作者
4. arXiv 分类
5. 链接
6. 推荐理由
7. 一句话摘要级阅读建议
8. 一句可继续追问的提示

回答末尾给出：

- 最推荐先读的 2-3 篇论文。
- 推荐顺序的原因。
- 可继续追问的方向，例如方法对比、应用场景、实验指标或进一步缩小主题。

## 参考仓库借鉴

### Imbad0202/academic-research-skills

仓库地址：https://github.com/Imbad0202/academic-research-skills

v1.1 必须借鉴：

- 分阶段研究思路：先理解问题，再检索，再筛选，再组织答案。
- Socratic 式追问：问题太宽时追问一次，而不是盲目输出大量泛结果。
- 可信性边界：不编造论文、作者、日期、链接、引用量或全文阅读结论。
- 结果校验意识：回答要明确来自摘要和元数据，而不是声称完成全文研究。

后续可借鉴：

- 更完整的 research/write/review/revise/finalize 流程。
- 研究规划、综述生成和草稿修订。
- 多 Agent 或多阶段研究编排。
- 更严格的研究完整性检查。

不借鉴：

- v1.1 不实现完整深度研究 Agent。
- v1.1 不引入子 Agent。
- v1.1 不做论文写作、审稿或最终报告生成。

### ustc-ai4science/academic-search

仓库地址：https://github.com/ustc-ai4science/academic-search

v1.1 必须借鉴：

- 搜索结果需要筛选，而不是简单罗列。
- 查询可以轻量扩展或改写，以提高学术检索命中率。
- 结果要去重、排序，并给出结构化输出。
- 先给可快速浏览的候选结果，再给少量重点推荐。

后续可借鉴：

- 多源检索聚合。
- PDF/OA 可访问状态检查。
- Crossref、OpenAlex、Semantic Scholar 等来源的结果归一化。
- 更强的引用、作者、机构和开放获取信息整合。

不借鉴：

- v1.1 不实现多源聚合。
- v1.1 不实现 PDF 获取或开放获取状态判断。
- v1.1 不把外部项目的代码结构迁入 KnowOpsAgent。

### chtc66/academic-skills

仓库地址：https://github.com/chtc66/academic-skills

v1.1 必须借鉴：

- 把学术任务拆成 skill 化工作流。
- 用可读笔记而不是裸搜索结果承载论文信息。
- 让每篇论文都有简短 digest：适合谁读、为什么相关、后续可以问什么。

后续可借鉴：

- paper reading、survey writing、rebuttal drafting 等更完整学术任务。
- 周报、课题组汇报、文献综述等学术生产场景。
- 将论文搜索结果进一步转入阅读、对比和写作流程。

不借鉴：

- v1.1 不扩展成完整学术技能包。
- v1.1 不做综述写作、rebuttal 或周报生成。
- v1.1 不把摘要搜索结果自动转成 RAG 文档。

## 架构设计

当前链路保持不变：

```text
主聊天 ReactAgent
  -> SkillsAgentHook
  -> classpath academic-search skill
  -> searchAcademicPapers tool
  -> AcademicSearchService
  -> arXiv Atom API
```

v1.1 不新增子 Agent。原因：

- 当前主目标是可演示和稳定。
- 官方 Skills 机制已经能表达“何时搜索、如何输出、边界是什么”。
- 子 Agent 更适合后续多源检索、全文阅读或综述生成阶段。

## 组件职责

### academic-search skill

负责约束 Agent 行为：

- 何时触发学术搜索。
- 必须先调用 `searchAcademicPapers`。
- 何时追问，何时直接搜索。
- 如何输出 5-8 篇结果。
- 明确摘要级边界。
- 要求中文问题中文回答。

### AcademicSearchTools

负责向 Agent 暴露稳定工具接口。

v1.1 需要让工具参数能表达：

- 原始用户主题。
- 可选最大结果数。
- 可选时间范围。
- 可选改写后的英文查询。

如果当前工具接口不适合全部承载，优先保持接口简单，把默认策略放在 service 或 skill 约束里。

### AcademicSearchService

负责实际检索和结果整理：

- 构造 arXiv 查询。
- 解析 Atom XML。
- 过滤近 5 年结果。
- 基于标题、摘要、分类和日期做轻量排序。
- 去重。
- 返回 5-8 篇候选论文。

### AcademicSearchResultDto

负责承载展示需要的字段：

- title
- authors
- publishedDate 或 updatedDate
- source
- categories
- link
- summary
- relevanceReason 可由 Agent 基于摘要生成，也可后续在 service 层补充。

## 排序和筛选策略

v1.1 采用轻量可解释策略：

1. 过滤近 5 年内的论文。
2. 按标题和摘要是否命中查询关键词计算相关性。
3. 同等相关时优先较新的论文。
4. 去掉标题或 arXiv ID 重复的结果。
5. 返回 5-8 篇。

不做复杂 citation ranking，因为 arXiv Atom API 不提供可靠引用量。

## 错误处理

当 arXiv 请求失败时：

- 明确告知“当前 arXiv 检索失败”。
- 不编造替代论文。
- 建议用户稍后重试或缩小关键词。

当结果不足 5 篇时：

- 返回已有结果。
- 说明结果较少。
- 建议放宽关键词或时间范围。

当用户要求全文精读时：

- 明确说明当前只基于摘要和元数据。
- 可建议后续上传 PDF 或进入全文阅读/RAG 能力，但 v1.1 不实现该能力。

## 测试与验收

### 前端 smoke test 优先

启动服务后，在前端主聊天输入：

> 帮我找最近关于智能养殖行为识别的论文。

验收标准：

- 请求进入主聊天 Agent，而不是 AIOps。
- 意图识别为 `ACADEMIC_SEARCH` 或等效学术搜索路径。
- Agent 读取 `academic-search` skill。
- Agent 调用 `searchAcademicPapers`。
- 返回 5-8 篇论文，或在结果不足时明确说明。
- 回答为中文。
- 每篇包含标题、日期、作者、分类、链接、推荐理由和摘要级阅读建议。
- 末尾给出 2-3 篇优先阅读推荐。
- 不声称已经阅读 PDF 全文。

### 后端回归测试

保留并增强以下测试方向：

- Skills API 可用性。
- classpath skill 加载。
- `ChatService` skill hook 接线。
- academic intent 识别。
- arXiv XML 解析。
- arXiv 异常兜底。
- 近 5 年过滤。
- 去重。
- 默认 5-8 篇结果约束。
- 中文或口语化查询改写策略。

## 实施顺序

1. 更新 `academic-search/SKILL.md`，固化 v1.1 行为和输出格式。
2. 检查并调整 `AcademicSearchTools` 的工具描述和参数默认值。
3. 在 `AcademicSearchService` 中补齐近 5 年过滤、去重和轻量排序。
4. 如需要，增加轻量查询改写入口；优先使用 Agent 在调用工具前生成英文关键词，避免服务层依赖 LLM。
5. 补充或更新单元测试。
6. 启动本地应用，执行前端 smoke test。
7. 跑全量 `mvn test`。

## 后续路线

v1.2 可考虑：

- Semantic Scholar / OpenAlex / Crossref 多源检索。
- Provider 抽象正式化。
- 多源结果归一化和去重。
- 引入引用量、venue、OA 状态等排序信号。

v2 可考虑：

- PDF 下载和全文解析。
- 论文导入会话 RAG。
- 论文对比阅读。
- 主题综述生成。
- 子 Agent，例如 `PaperReadingAgent` 或 `ResearchPlanningAgent`。
