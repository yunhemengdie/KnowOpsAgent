package org.yun.document.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import org.yun.document.constant.DocumentStatus;

@Getter
@Setter
@TableName("knowledge_document")
public class KnowledgeDocument extends BaseEntity {

    @TableId(type = IdType.AUTO)
    private Long docId;

    private String docTitle;

    private String uploadUser;

    private String docUrl;

    private String convertedDocUrl;

    private DocumentStatus status;

    private String description;

    private String extension;

    /** 关联的会话 ID（nullable）；非空表示该文档属于某次对话上传，仅该会话可检索 */
    private String conversationId;
}
