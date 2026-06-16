package org.yun.chat.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.yun.chat.constant.ChatConversationStatus;
import org.yun.chat.entity.ChatConversation;
import org.yun.chat.mapper.ChatConversationMapper;
import org.yun.chat.service.ChatConversationService;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Service
public class ChatConversationServiceImpl
        extends ServiceImpl<ChatConversationMapper, ChatConversation>
        implements ChatConversationService {

    @Override
    public List<ChatConversation> getConversationsByUserId(String userId) {
        return list(new LambdaQueryWrapper<ChatConversation>()
                .eq(ChatConversation::getUserId, userId)
                .eq(ChatConversation::getStatus, ChatConversationStatus.ACTIVE)
                .orderByDesc(ChatConversation::getUpdatedAt));
    }

    @Override
    public ChatConversation getByConversationId(String conversationId) {
        return getOne(new LambdaQueryWrapper<ChatConversation>()
                .eq(ChatConversation::getConversationId, conversationId)
                .eq(ChatConversation::getStatus, ChatConversationStatus.ACTIVE));
    }

    @Override
    public String createConversation(String userId, String title) {
        ChatConversation conversation = new ChatConversation();
        conversation.setConversationId(UUID.randomUUID().toString().replace("-", ""));
        conversation.setUserId(userId);
        conversation.setTitle(title == null || title.isBlank() ? "新对话" : title);
        conversation.setStatus(ChatConversationStatus.ACTIVE);
        save(conversation);
        return conversation.getConversationId();
    }

    @Override
    public boolean updateTitle(String conversationId, String title) {
        if (title == null || title.isBlank()) {
            return false;
        }
        return update(new LambdaUpdateWrapper<ChatConversation>()
                .eq(ChatConversation::getConversationId, conversationId)
                .eq(ChatConversation::getStatus, ChatConversationStatus.ACTIVE)
                .set(ChatConversation::getTitle, title)
                .set(ChatConversation::getUpdatedAt, LocalDateTime.now()));
    }

    @Override
    public boolean touchConversation(String conversationId) {
        return update(new LambdaUpdateWrapper<ChatConversation>()
                .eq(ChatConversation::getConversationId, conversationId)
                .eq(ChatConversation::getStatus, ChatConversationStatus.ACTIVE)
                .set(ChatConversation::getUpdatedAt, LocalDateTime.now()));
    }

    @Override
    public boolean deleteConversation(String conversationId) {
        return update(new LambdaUpdateWrapper<ChatConversation>()
                .eq(ChatConversation::getConversationId, conversationId)
                .set(ChatConversation::getStatus, ChatConversationStatus.DELETED)
                .set(ChatConversation::getUpdatedAt, LocalDateTime.now()));
    }
}
