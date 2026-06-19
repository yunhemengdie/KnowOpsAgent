package org.yun.service;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.web.client.RestClient;

import java.io.IOException;

/**
 * Builds Spring AI OpenAI clients for OpenAI-compatible providers that may return
 * provider-specific enum values not yet known to Spring AI.
 */
public final class OpenAiCompatibleApiFactory {

    private OpenAiCompatibleApiFactory() {
    }

    public static OpenAiApi create(String apiKey, String baseUrl, String completionsPath) {
        return create(apiKey, baseUrl, completionsPath, RestClient.builder());
    }

    static OpenAiApi create(String apiKey,
                            String baseUrl,
                            String completionsPath,
                            RestClient.Builder restClientBuilder) {
        return OpenAiApi.builder()
                .apiKey(apiKey)
                .baseUrl(baseUrl)
                .completionsPath(completionsPath)
                .restClientBuilder(withTolerantOpenAiResponseMapper(restClientBuilder))
                .build();
    }

    private static RestClient.Builder withTolerantOpenAiResponseMapper(RestClient.Builder restClientBuilder) {
        ObjectMapper objectMapper = new ObjectMapper();
        SimpleModule module = new SimpleModule();
        module.addDeserializer(OpenAiApi.ChatCompletionFinishReason.class, new ChatCompletionFinishReasonDeserializer());
        objectMapper.registerModule(module);

        return restClientBuilder.messageConverters(converters -> converters.stream()
                .filter(MappingJackson2HttpMessageConverter.class::isInstance)
                .map(MappingJackson2HttpMessageConverter.class::cast)
                .forEach(converter -> converter.setObjectMapper(objectMapper)));
    }

    private static final class ChatCompletionFinishReasonDeserializer
            extends JsonDeserializer<OpenAiApi.ChatCompletionFinishReason> {

        @Override
        public OpenAiApi.ChatCompletionFinishReason deserialize(JsonParser parser,
                                                                DeserializationContext context) throws IOException {
            String value = parser.getValueAsString();
            if (value == null || value.isBlank()) {
                return OpenAiApi.ChatCompletionFinishReason.UNKNOWN;
            }
            for (OpenAiApi.ChatCompletionFinishReason reason : OpenAiApi.ChatCompletionFinishReason.values()) {
                if (reason.name().equalsIgnoreCase(value) || reason.name().replace('_', '-').equalsIgnoreCase(value)) {
                    return reason;
                }
            }
            return OpenAiApi.ChatCompletionFinishReason.UNKNOWN;
        }
    }
}
