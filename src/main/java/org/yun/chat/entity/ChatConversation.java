package org.yun.chat.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import org.yun.document.entity.BaseEntity;

@Getter
@Setter
@TableName("chat_conversation")
public class ChatConversation extends BaseEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String conversationId;

    private String userId;

    private String title;

    private String status;
}
