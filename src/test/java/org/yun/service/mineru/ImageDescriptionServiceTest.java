package org.yun.service.mineru;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class ImageDescriptionServiceTest {

    @Test
    void createsOpenAiCompatibleChatModelFromImageDescriptionConfig() {
        ImageDescriptionService service = service();

        ChatModel chatModel = service.createImageDescriptionChatModel();

        assertInstanceOf(OpenAiChatModel.class, chatModel);
    }

    @Test
    void normalizesOpenAiCompatibleBaseUrlAndPath() {
        ImageDescriptionService service = service();
        ReflectionTestUtils.setField(service, "baseUrl", "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions");

        assertThat(service.normalizedBaseUrl()).isEqualTo("https://dashscope.aliyuncs.com/compatible-mode/v1");
        assertThat(service.chatCompletionsPath()).isEqualTo("/chat/completions");
    }

    private ImageDescriptionService service() {
        ImageDescriptionService service = new ImageDescriptionService();
        ReflectionTestUtils.setField(service, "apiKey", "test-key");
        ReflectionTestUtils.setField(service, "baseUrl", "https://dashscope.aliyuncs.com/compatible-mode/v1");
        ReflectionTestUtils.setField(service, "model", "qwen3-vl-plus");
        ReflectionTestUtils.setField(service, "temperature", 0.2);
        ReflectionTestUtils.setField(service, "maxTokens", 512);
        ReflectionTestUtils.setField(service, "topP", 0.8);
        return service;
    }
}
