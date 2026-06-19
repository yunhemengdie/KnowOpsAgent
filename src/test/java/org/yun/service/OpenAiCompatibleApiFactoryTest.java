package org.yun.service;

import org.junit.jupiter.api.Test;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class OpenAiCompatibleApiFactoryTest {

    @Test
    void mapsProviderSpecificRepetitionFinishReasonToUnknown() {
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restClientBuilder).build();
        server.expect(requestTo("https://compatible.example/v1/chat/completions"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withSuccess("""
                        {
                          "id": "chatcmpl-test",
                          "object": "chat.completion",
                          "created": 1710000000,
                          "model": "qwen3-vl-plus",
                          "choices": [
                            {
                              "index": 0,
                              "message": {
                                "role": "assistant",
                                "content": "A system architecture diagram."
                              },
                              "finish_reason": "repetition"
                            }
                          ],
                          "usage": {
                            "prompt_tokens": 1,
                            "completion_tokens": 2,
                            "total_tokens": 3
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        OpenAiApi api = OpenAiCompatibleApiFactory.create(
                "test-key",
                "https://compatible.example",
                "/v1/chat/completions",
                restClientBuilder);

        var response = api.chatCompletionEntity(new OpenAiApi.ChatCompletionRequest(
                List.of(new OpenAiApi.ChatCompletionMessage("Describe this image",
                        OpenAiApi.ChatCompletionMessage.Role.USER)),
                "qwen3-vl-plus",
                0.2));

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().choices().getFirst().finishReason())
                .isEqualTo(OpenAiApi.ChatCompletionFinishReason.UNKNOWN);
    }
}
