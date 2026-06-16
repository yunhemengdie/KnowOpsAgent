package org.yun.service.mineru;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.content.Media;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

@Service
public class ImageDescriptionService {

    private static final Logger logger = LoggerFactory.getLogger(ImageDescriptionService.class);

    @Value("${image-description.api-key}")
    private String apiKey;

    @Value("${image-description.base-url}")
    private String baseUrl;

    @Value("${image-description.model}")
    private String model;

    @Value("${image-description.temperature:0.2}")
    private double temperature;

    @Value("${image-description.max-tokens:512}")
    private int maxTokens;

    @Value("${image-description.top-p:0.8}")
    private double topP;

    public String generateDescription(String imageUrl) {
        try {
            Media imageMedia = new Media(org.springframework.util.MimeTypeUtils.IMAGE_PNG, URI.create(imageUrl));
            UserMessage userMessage = UserMessage.builder()
                    .text("请描述这张图片的内容，包括场景、对象、布局、颜色、文字信息，直接输出纯文本描述，不要多余说明")
                    .media(imageMedia)
                    .build();
            var response = createImageDescriptionChatModel().call(new Prompt(userMessage));
            return response.getResult().getOutput().getText();
        } catch (Exception e) {
            logger.warn("Failed to generate image description for {}: {}", imageUrl, e.getMessage());
            return "";
        }
    }

    /**
     * 从本地文件生成图片描述，不依赖 MinIO。
     * 将图片读取为 base64 data URI 传给 VL 模型。
     */
    public String generateDescriptionFromFile(Path localImageFile) {
        try {
            byte[] imageBytes = Files.readAllBytes(localImageFile);
            String mimeType = guessMimeType(localImageFile.getFileName().toString());
            String base64Data = Base64.getEncoder().encodeToString(imageBytes);
            String dataUri = "data:" + mimeType + ";base64," + base64Data;

            Media imageMedia = new Media(
                    org.springframework.util.MimeTypeUtils.parseMimeType(mimeType),
                    URI.create(dataUri));
            UserMessage userMessage = UserMessage.builder()
                    .text("请描述这张图片的内容，包括场景、对象、布局、颜色、文字信息，直接输出纯文本描述，不要多余说明")
                    .media(imageMedia)
                    .build();
            var response = createImageDescriptionChatModel().call(new Prompt(userMessage));
            return response.getResult().getOutput().getText();
        } catch (Exception e) {
            logger.warn("Failed to generate image description from file : {}", localImageFile, e.getMessage());
            return "";
        }
    }

    private String guessMimeType(String fileName) {
        String lower = fileName.toLowerCase();
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".bmp")) return "image/bmp";
        return "image/png";
    }

    ChatModel createImageDescriptionChatModel() {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("请设置 IMAGE_DESCRIPTION_API_KEY 或配置 image-description.api-key");
        }
        OpenAiApi openAiApi = OpenAiApi.builder()
                .apiKey(apiKey)
                .baseUrl(normalizedBaseUrl())
                .completionsPath(chatCompletionsPath())
                .build();
        OpenAiChatOptions options = OpenAiChatOptions.builder()
                .model(model)
                .temperature(temperature)
                .maxTokens(maxTokens)
                .topP(topP)
                .build();
        return OpenAiChatModel.builder()
                .openAiApi(openAiApi)
                .defaultOptions(options)
                .build();
    }

    String chatCompletionsPath() {
        String normalized = normalizedBaseUrl();
        if (normalized.endsWith("/v1")) {
            return "/chat/completions";
        }
        return "/v1/chat/completions";
    }

    String normalizedBaseUrl() {
        String normalized = baseUrl == null ? "" : baseUrl.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.endsWith("/chat/completions")) {
            normalized = normalized.substring(0, normalized.length() - "/chat/completions".length());
        }
        return normalized;
    }
}
