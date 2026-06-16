package org.yun.chat.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.yun.chat.constant.ChatMessageType;
import org.yun.chat.entity.ChatMessage;
import org.yun.chat.mapper.ChatMessageMapper;
import org.yun.chat.service.ChatMessageService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class ChatMessageServiceImpl
        extends ServiceImpl<ChatMessageMapper, ChatMessage>
        implements ChatMessageService {

    @Override
    public List<ChatMessage> getMessagesByConversationId(String conversationId) {
        return list(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getConversationId, conversationId)
                .orderByAsc(ChatMessage::getCreatedAt)
                .orderByAsc(ChatMessage::getId));
    }

    @Override
    public List<ChatMessage> getRecentMessages(String conversationId, int pairLimit) {
        int limit = Math.max(pairLimit, 0) * 2;
        if (limit == 0) {
            return List.of();
        }

        Page<ChatMessage> page = page(new Page<>(1, limit), new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getConversationId, conversationId)
                .orderByDesc(ChatMessage::getCreatedAt)
                .orderByDesc(ChatMessage::getId));
        List<ChatMessage> records = new ArrayList<>(page.getRecords());
        Collections.reverse(records);
        return records;
    }

    @Override
    public String saveUserMessage(String conversationId, String content) {
        return saveUserMessage(conversationId, content, null);
    }

    @Override
    public String saveUserMessage(String conversationId, String content, Map<String, Object> metadata) {
        ChatMessage message = new ChatMessage();
        message.setMessageId(newMessageId());
        message.setConversationId(conversationId);
        message.setType(ChatMessageType.USER);
        message.setContent(content);
        message.setMetadata(metadata);
        save(message);
        return message.getMessageId();
    }

    @Override
    public String saveAssistantMessage(String conversationId) {
        return saveAssistantMessage(conversationId, null, null);
    }

    @Override
    public String saveAssistantMessage(String conversationId, String content, List<ChatMessage.RagReference> ragReferences) {
        return saveAssistantMessage(conversationId, content, ragReferences, null);
    }

    @Override
    public String saveAssistantMessage(String conversationId, String content, List<ChatMessage.RagReference> ragReferences,
                                       Map<String, Object> metadata) {
        ChatMessage message = new ChatMessage();
        message.setMessageId(newMessageId());
        message.setConversationId(conversationId);
        message.setType(ChatMessageType.ASSISTANT);
        message.setContent(content);
        message.setRagReferences(ragReferences);
        message.setMetadata(metadata);
        save(message);
        return message.getMessageId();
    }

    @Override
    public void updateAssistantMessage(String messageId, String content, List<ChatMessage.RagReference> ragReferences) {
        updateAssistantMessage(messageId, content, ragReferences, null, null);
    }

    @Override
    public void updateAssistantMessage(String messageId, String content, List<ChatMessage.RagReference> ragReferences,
                                       Integer tokenCount, String modelName) {
        updateAssistantMessage(messageId, content, ragReferences, tokenCount, modelName, null);
    }

    @Override
    public void updateAssistantMessage(String messageId, String content, List<ChatMessage.RagReference> ragReferences,
                                       Integer tokenCount, String modelName, Map<String, Object> metadata) {
        ChatMessage update = new ChatMessage();
        update.setContent(content);
        update.setRagReferences(ragReferences);
        update.setTokenCount(tokenCount);
        update.setModelName(modelName);
        update.setMetadata(metadata);
        update(update, new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getMessageId, messageId)
                .eq(ChatMessage::getType, ChatMessageType.ASSISTANT));
    }

    @Override
    public void updateTransformContent(String messageId, String transformContent) {
        ChatMessage update = new ChatMessage();
        update.setTransformContent(transformContent);
        update(update, new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getMessageId, messageId)
                .eq(ChatMessage::getType, ChatMessageType.ASSISTANT));
    }

    @Override
    public boolean deleteMessagesByConversationId(String conversationId) {
        return remove(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getConversationId, conversationId));
    }

    @Override
    public List<Map<String, String>> toPromptHistory(List<ChatMessage> messages) {
        List<Map<String, String>> history = new ArrayList<>();
        for (ChatMessage message : messages) {
            if (message.getContent() == null || message.getContent().isBlank()) {
                continue;
            }

            Map<String, String> item = new HashMap<>();
            if (ChatMessageType.USER.equals(message.getType())) {
                item.put("role", "user");
            } else if (ChatMessageType.ASSISTANT.equals(message.getType())) {
                item.put("role", "assistant");
            } else {
                continue;
            }
            item.put("content", message.getContent());
            history.add(item);
        }
        return history;
    }

    private String newMessageId() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
