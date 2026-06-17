# Academic Search v1.3 Reading Loop Smoke Test

## Goal

Verify the user-selected arXiv full-paper reading loop:

```text
searchAcademicPapers -> latest result store -> readAcademicPaperFromLastSearch -> MinerU -> current conversation indexing
```

## Reference Repository Borrowing

- `Imbad0202/academic-research-skills`: borrowed the trust boundary: ask clarifying questions only when necessary, do not claim full-text reading before parsing succeeds, and keep abstract-level guidance explicit when evidence is limited.
- `ustc-ai4science/academic-search`: borrowed the multi-source search pattern: aggregate sources, deduplicate/rank results, present numbered results, and allow the user to select a result for the next workflow step.
- `chtc66/academic-skills`: borrowed the Chinese digest style: give a reading-priority recommendation, section-oriented reading-card material, and practical follow-up guidance after paper search or reading.

## Test Prompt

```text
帮我找最近 5 年关于智能养殖行为识别、动物行为识别、计算机视觉监测的论文，给出 5 篇并说明优先读哪几篇。
```

Then:

```text
精读第 1 篇
```

## Automated Verification

- Latest search store: verified by `mvn -Dtest=AcademicSearchSessionStoreTest test`.
- Academic PDF registration/indexing path: verified by `mvn -Dtest=DocumentProcessServiceImplAcademicPdfTest test`.
- Reading service selection and MinerU orchestration: verified by `mvn -Dtest=AcademicPaperReadingServiceTest test`.
- Chat skill binding and reading tool: verified by `mvn "-Dtest=AcademicSearchToolsTest,ChatServiceTest" test`.
- Frontend button API controller: verified by `mvn -Dtest=AcademicPaperReadingControllerTest test`.
- Skill wording and prompt boundary: verified by `mvn "-Dtest=AcademicSearchSkillWiringTest,ChatServiceTest" test`.
- Combined focused regression: `mvn "-Dtest=AcademicSearchSessionStoreTest,DocumentProcessServiceImplAcademicPdfTest,AcademicPaperReadingServiceTest,AcademicSearchToolsTest,ChatServiceTest,AcademicPaperReadingControllerTest,AcademicSearchSkillWiringTest" test`.
- Combined focused result: `Tests run: 38, Failures: 0, Errors: 0, Skipped: 0`.
- Compile: `mvn -DskipTests test-compile`.
- Compile result: `BUILD SUCCESS`.
- JavaScript syntax: `node --check src/main/resources/static/app.js`.
- Full tests: not run because `AGENTS.md` says not to run `mvn test`.

## Runtime Smoke Status

- API / frontend live smoke: not re-run in this worktree during implementation.
- Prior v1.2 observation: `searchAcademicPapers` reached OpenAlex and returned metadata, but final model generation was blocked by HTTPS `bad_record_mac / Tag mismatch`.
- v1.3 live path to verify next: search papers, confirm numbered result buttons appear, click `精读`, and confirm the response is one of `READY`, `ABSTRACT_ONLY`, or `FAILED` with retry/downgrade notes.

## Acceptance Notes

- Full-text reading is claimed only if MinerU parsing succeeded and `fullTextRead=true`.
- OpenAlex remains metadata-only.
- Failed MinerU parsing returns `FAILED`, `retryable=true`, and an abstract-level downgrade note.
- Non-arXiv or no-PDF selected papers return `ABSTRACT_ONLY`.
- Sync academic PDF indexing suppresses `DocumentChunkedEvent` to avoid duplicate async embedding.
- Model HTTPS errors are recorded as model-channel blockers, not provider, store, or MinerU failures.
