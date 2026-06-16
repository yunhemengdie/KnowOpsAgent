package org.yun.chat.service;

import com.baomidou.mybatisplus.extension.service.IService;
import org.yun.chat.entity.ChatConversation;

import java.util.List;

public interface ChatConversationService extends IService<ChatConversation> {

    List<ChatConversation> getConversationsByUserId(String userId);

    ChatConversation getByConversationId(String conversationId);

    String createConversation(String userId, String title);

    boolean updateTitle(String conversationId, String title);

    boolean touchConversation(String conversationId);

    boolean deleteConversation(String conversationId);
}
