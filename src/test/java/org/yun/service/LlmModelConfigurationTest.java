package org.yun.service;

import org.yun.intent.IntentRecognitionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Value;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LlmModelConfigurationTest {

    @Test
    void llmModelNamesAreInjectedFromConfigurationWithoutJavaDefaults() throws Exception {
        assertValueExpression(ChatService.class, "titleSummaryModel", "${title-summary.model}");
        assertValueExpression(ChatService.class, "standardChatModelName", "${chat.model}");
        assertValueExpression(ChatService.class, "openAiStandardChatModelName", "${openai.chat.model}");
        assertValueExpression(IntentRecognitionService.class, "model", "${intent-recognition.model}");
        assertValueExpression(RagQueryRewriteService.class, "llmRewriteModel", "${rag.query-rewrite.llm.model}");
        assertValueExpression(RagService.class, "model", "${rag.model}");
        assertValueExpression(DashScopeRerankService.class, "model", "${rag.rerank.model}");
    }

    @Test
    void applicationConfigurationDefaultsLlmProviderToOpenAi() throws Exception {
        String applicationYaml = Files.readString(Path.of("src/main/resources/application.example.yml"));

        org.assertj.core.api.Assertions.assertThat(applicationYaml)
                .contains("provider: ${LLM_PROVIDER:openai}");
    }

    @Test
    void applicationConfigurationUsesNvidiaCompatibleModelIdsForOpenAiDefaults() throws Exception {
        String applicationYaml = Files.readString(Path.of("src/main/resources/application.example.yml"));

        org.assertj.core.api.Assertions.assertThat(applicationYaml)
                .contains("base-url: ${OPENAI_BASE_URL:https://integrate.api.nvidia.com/v1}")
                .contains("model: ${OPENAI_CHAT_MODEL:z-ai/glm-5.1}")
                .contains("model: ${TITLE_SUMMARY_MODEL:deepseek-ai/deepseek-v4-flash}")
                .contains("model: ${INTENT_RECOGNITION_MODEL:deepseek-ai/deepseek-v4-flash}")
                .contains("model: ${RAG_QUERY_REWRITE_MODEL:deepseek-ai/deepseek-v4-flash}");
    }

    @Test
    void applicationExampleDoesNotContainPrivateDefaults() throws Exception {
        String applicationYaml = Files.readString(Path.of("src/main/resources/application.example.yml"));

        org.assertj.core.api.Assertions.assertThat(applicationYaml)
                .doesNotContain("sk-")
                .doesNotContain("nvapi-")
                .doesNotContain("ghp_")
                .contains("topic-id: ${CLS_TOPIC_ID:}")
                .contains("github-token: ${GITHUB_TOKEN:}");
    }

    @Test
    void liveIntentRecognitionTestRunsOnlyWhenExplicitlyEnabled() throws Exception {
        EnabledIfEnvironmentVariable annotation = Class.forName("org.yun.intent.IntentRecognitionLiveTest")
                .getAnnotation(EnabledIfEnvironmentVariable.class);

        org.assertj.core.api.Assertions.assertThat(annotation).isNotNull();
        org.assertj.core.api.Assertions.assertThat(annotation.named()).isEqualTo("RUN_LIVE_LLM_TESTS");
        org.assertj.core.api.Assertions.assertThat(annotation.matches()).isEqualTo("true");
    }

    private void assertValueExpression(Class<?> type, String fieldName, String expected) throws Exception {
        Field field = type.getDeclaredField(fieldName);
        Value value = field.getAnnotation(Value.class);
        assertEquals(expected, value.value());
    }
}
