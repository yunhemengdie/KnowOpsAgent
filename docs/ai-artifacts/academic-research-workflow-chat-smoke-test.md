# Academic Research Workflow Chat Smoke Test

Date: 2026-06-19

## Goal

Verify Phase 2.2 routing through ordinary `/api/chat`:

```text
/api/chat
  -> SkillsAgentHook
      -> academic-research-workflow
          -> startAcademicResearchWorkflow
              -> AcademicResearchService
```

This smoke test checks that broad multi-paper research requests can enter the workflow from the main chat path while preserving the numbered confirmation and evidence-boundary rules.

## Runtime

- Existing service on port `9900` was used.
- The service process was not killed or restarted.
- `GET /api/research-feed/cached` returned `404`, matching the current code where research-feed has been removed.
- `POST /api/academic_research` returned the current `AcademicResearchResponse` structure.
- `target/classes` contained both:
  - `org/yun/agent/tool/AcademicResearchTools.class`
  - `skills/academic-research-workflow/SKILL.md`

## Verification Commands

Focused tests:

```text
mvn "-Dtest=AcademicSearchToolsTest,AcademicPaperReadingToolsTest,AcademicResearchToolsTest,AcademicResearchServiceTest,AcademicResearchPromptLoaderTest,AcademicResearchControllerTest,AcademicSearchSkillWiringTest,AcademicPaperReadingSkillWiringTest,AcademicResearchWorkflowSkillWiringTest,ChatServiceTest,AcademicPaperReadingServiceTest,OpenAlexAcademicSearchProviderTest,LlmModelConfigurationTest,OpenAiCompatibleApiFactoryTest,ChatControllerHistoryCacheTest" test
```

Result:

```text
Tests run: 94, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

Compilation:

```text
mvn -DskipTests test-compile
BUILD SUCCESS
```

## Scenario 1: Main Chat Multi-Paper Request

Request:

```json
{
  "conversationId": "smoke-chat-academic-research-20260619",
  "Question": "帮我做 RAG for medical question answering 的 related work，找 3 篇并按方法分类",
  "userId": "user_001"
}
```

Result:

- `POST /api/chat` returned `code=200`.
- The answer listed 3 numbered candidate papers.
- The answer explicitly said the candidates were abstract-level information.
- The answer asked the user to confirm indexes, for example `精读 1, 2, 3`.
- The answer did not claim full-text reading.

Observed preview:

```text
已找到 3 篇与 RAG for medical question answering 高度相关的候选论文，当前为摘要级信息。
请先确认是否需要精读...
```

## Scenario 2: Numbered Confirmation And Synthesis

Request:

```json
{
  "conversationId": "smoke-chat-academic-research-20260619",
  "Question": "精读 1, 2，生成方法、数据集、指标对比表和 related work 草稿",
  "userId": "user_001"
}
```

Result:

- `POST /api/chat` returned `code=200`.
- The answer included a method/dataset/metric comparison table.
- The answer included a related work draft.
- MinerU full-text parsing failed for both selected papers.
- The answer correctly downgraded the result to abstract and metadata evidence.
- The answer offered retry as a future user-confirmed action instead of retrying automatically.

Observed preview:

```text
两篇论文的 MinerU 全文解析均暂时失败，当前只能基于摘要和元数据为您生成对比表与 related work 草稿。
```

## Follow-Up Observation

The manually supplied `conversationId` allowed the two chat turns and academic tool state to work, but:

```text
GET /api/chat/session/smoke-chat-academic-research-20260619
```

returned:

```json
{
  "code": 500,
  "message": "会话不存在",
  "data": null
}
```

This indicates a half-state when callers provide a conversation id that does not yet have a conversation metadata row. A follow-up fix should either create the conversation row for external ids or reject unknown ids before saving messages and tool state.

## Workspace

After verification:

```text
git status --short
```

returned no changes.
