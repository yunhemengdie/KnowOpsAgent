package org.yun.chat.service;

import com.baomidou.mybatisplus.extension.service.IService;
import org.yun.chat.entity.ChatMessage;

import java.util.List;
import java.util.Map;

public interface ChatMessageService extends IService<ChatMessage> {

    List<ChatMessage> getMessagesByConversationId(String conversationId);

    List<ChatMessage> getRecentMessages(String conversationId, int pairLimit);

    String saveUserMessage(String conversationId, String content);

    String saveUserMessage(String conversationId, String content, Map<String, Object> metadata);

    String saveAssistantMessage(String conversationId);

    String saveAssistantMessage(String conversationId, String content, List<ChatMessage.RagReference> ragReferences);

    String saveAssistantMessage(String conversationId, String content, List<ChatMessage.RagReference> ragReferences,
                                Map<String, Object> metadata);

    void updateAssistantMessage(String messageId, String content, List<ChatMessage.RagReference> ragReferences);

    void updateAssistantMessage(String messageId, String content, List<ChatMessage.RagReference> ragReferences,
                                Integer tokenCount, String modelName);

    void updateAssistantMessage(String messageId, String content, List<ChatMessage.RagReference> ragReferences,
                                Integer tokenCount, String modelName, Map<String, Object> metadata);

    void updateTransformContent(String messageId, String transformContent);

    boolean deleteMessagesByConversationId(String conversationId);

    List<Map<String, String>> toPromptHistory(List<ChatMessage> messages);
}
