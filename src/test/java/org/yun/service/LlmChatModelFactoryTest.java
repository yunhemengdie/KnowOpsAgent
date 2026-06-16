package org.yun.service;

import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class LlmChatModelFactoryTest {

    @Test
    void createsDashScopeChatModelByDefault() {
        LlmChatModelFactory factory = factory("dashscope");

        ChatModel chatModel = factory.createChatModel("qwen-turbo", 0.2, 128, 0.8);

        assertInstanceOf(DashScopeChatModel.class, chatModel);
    }

    @Test
    void createsOpenAiChatModelWhenProviderIsNotSet() {
        LlmChatModelFactory factory = factory(null);

        ChatModel chatModel = factory.createChatModel("gpt-4.1-mini", 0.2, 128, 0.8);

        assertInstanceOf(OpenAiChatModel.class, chatModel);
    }

    @Test
    void createsOpenAiChatModelForOpenAiProvider() {
        LlmChatModelFactory factory = factory("openai");

        ChatModel chatModel = factory.createChatModel("gpt-4.1-mini", 0.2, 128, 0.8);

        assertInstanceOf(OpenAiChatModel.class, chatModel);
    }

    @Test
    void usesChatCompletionsPathWhenOpenAiBaseUrlAlreadyContainsV1() {
        LlmChatModelFactory factory = factory("openai");
        ReflectionTestUtils.setField(factory, "openAiBaseUrl", "https://example.test/compatible-mode/v1");

        org.assertj.core.api.Assertions.assertThat(factory.openAiChatCompletionsPath())
                .isEqualTo("/chat/completions");
    }

    @Test
    void normalizesOpenAiBaseUrlWhenItContainsChatCompletionsEndpoint() {
        LlmChatModelFactory factory = factory("openai");
        ReflectionTestUtils.setField(factory, "openAiBaseUrl", "https://example.test/v1/chat/completions");

        org.assertj.core.api.Assertions.assertThat(factory.normalizedOpenAiBaseUrl())
                .isEqualTo("https://example.test/v1");
        org.assertj.core.api.Assertions.assertThat(factory.openAiChatCompletionsPath())
                .isEqualTo("/chat/completions");
    }

    private LlmChatModelFactory factory(String provider) {
        LlmChatModelFactory factory = new LlmChatModelFactory();
        ReflectionTestUtils.setField(factory, "provider", provider);
        ReflectionTestUtils.setField(factory, "dashScopeApiKey", "test-dashscope-key");
        ReflectionTestUtils.setField(factory, "openAiApiKey", "test-openai-key");
        ReflectionTestUtils.setField(factory, "openAiBaseUrl", "https://example.test/v1");
        return factory;
    }
}
