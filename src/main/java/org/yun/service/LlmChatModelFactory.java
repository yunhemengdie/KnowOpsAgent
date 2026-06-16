package org.yun.service;

import com.alibaba.cloud.ai.dashscope.api.DashScopeApi;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Creates provider-specific ChatModel instances behind the Spring AI ChatModel interface.
 */
@Service
public class LlmChatModelFactory {

    private static final String PROVIDER_DASHSCOPE = "dashscope";
    private static final String PROVIDER_OPENAI = "openai";

    @Value("${llm.provider}")
    private String provider;

    @Value("${spring.ai.dashscope.api-key}")
    private String dashScopeApiKey;

    @Value("${openai.api-key}")
    private String openAiApiKey;

    @Value("${openai.base-url}")
    private String openAiBaseUrl;

    @Value("${spring.ai.dashscope.chat.multimodal-models:}")
    private String dashScopeMultimodalModels;

    @Value("${spring.ai.dashscope.chat.thinking-enabled-models:}")
    private String dashScopeThinkingEnabledModels;

    public ChatModel createChatModel(String modelName, double temperature, int maxToken, double topP) {
        String normalizedProvider = provider == null || provider.isBlank() ? PROVIDER_OPENAI : provider.trim().toLowerCase();
        return switch (normalizedProvider) {
            case PROVIDER_OPENAI -> createOpenAiChatModel(modelName, temperature, maxToken, topP);
            case PROVIDER_DASHSCOPE, "" -> createDashScopeChatModel(modelName, temperature, maxToken, topP);
            default -> throw new IllegalArgumentException("Unsupported llm.provider: " + provider);
        };
    }

    private ChatModel createDashScopeChatModel(String modelName, double temperature, int maxToken, double topP) {
        DashScopeChatOptions options = DashScopeChatOptions.builder()
                .withModel(modelName)
                .withTemperature(temperature)
                .withMaxToken(maxToken)
                .withTopP(topP)
                .build();
        if (requiresMultimodalEndpoint(modelName)) {
            options.setMultiModel(true);
        }
        if (requiresThinkingEnabled(modelName)) {
            options.setEnableThinking(true);
        }
        DashScopeApi dashScopeApi = DashScopeApi.builder()
                .apiKey(dashScopeApiKey)
                .build();
        return DashScopeChatModel.builder()
                .dashScopeApi(dashScopeApi)
                .defaultOptions(options)
                .build();
    }

    private ChatModel createOpenAiChatModel(String modelName, double temperature, int maxToken, double topP) {
        if (openAiApiKey == null || openAiApiKey.isBlank()) {
            throw new IllegalStateException("请设置 OPENAI_API_KEY 或配置 openai.api-key");
        }
        OpenAiApi openAiApi = OpenAiApi.builder()
                .apiKey(openAiApiKey)
                .baseUrl(normalizedOpenAiBaseUrl())
                .completionsPath(openAiChatCompletionsPath())
                .build();
        OpenAiChatOptions options = OpenAiChatOptions.builder()
                .model(modelName)
                .temperature(temperature)
                .maxTokens(maxToken)
                .topP(topP)
                .build();
        return OpenAiChatModel.builder()
                .openAiApi(openAiApi)
                .defaultOptions(options)
                .build();
    }

    private boolean requiresMultimodalEndpoint(String modelName) {
        return configuredModels(dashScopeMultimodalModels).contains(modelName);
    }

    private boolean requiresThinkingEnabled(String modelName) {
        return configuredModels(dashScopeThinkingEnabledModels).contains(modelName);
    }

    private Set<String> configuredModels(String models) {
        if (models == null || models.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(models.split(","))
                .map(String::trim)
                .filter(model -> !model.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    String openAiChatCompletionsPath() {
        String normalizedBaseUrl = normalizedOpenAiBaseUrl();
        if (normalizedBaseUrl.endsWith("/v1")) {
            return "/chat/completions";
        }
        return "/v1/chat/completions";
    }

    String normalizedOpenAiBaseUrl() {
        String normalizedBaseUrl = openAiBaseUrl == null ? "" : openAiBaseUrl.trim();
        while (normalizedBaseUrl.endsWith("/")) {
            normalizedBaseUrl = normalizedBaseUrl.substring(0, normalizedBaseUrl.length() - 1);
        }
        if (normalizedBaseUrl.endsWith("/chat/completions")) {
            normalizedBaseUrl = normalizedBaseUrl.substring(0,
                    normalizedBaseUrl.length() - "/chat/completions".length());
        }
        return normalizedBaseUrl;
    }
}
