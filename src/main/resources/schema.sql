CREATE TABLE IF NOT EXISTS `knowledge_document` (
    `doc_id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '文档ID',
    `doc_title` VARCHAR(1024) NOT NULL COMMENT '文档标题',
    `upload_user` VARCHAR(255) NULL COMMENT '上传用户',
    `doc_url` VARCHAR(2048) NULL COMMENT '文档URL',
    `converted_doc_url` VARCHAR(2048) NULL COMMENT '转换后的文档URL',
    `status` VARCHAR(32) NOT NULL COMMENT '状态',
    `description` VARCHAR(512) NULL COMMENT '文档描述',
    `extension` JSON NULL COMMENT '扩展字段',
    `conversation_id` VARCHAR(64) NULL COMMENT '关联会话ID（非空表示会话级文档，仅该会话可检索）',
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
    `lock_version` INT NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '是否删除：0-未删除，1-已删除',
    PRIMARY KEY (`doc_id`),
    INDEX `idx_doc_title_deleted` (`doc_title`, `deleted`),
    INDEX `idx_status_doc_id` (`status`, `doc_id`),
    INDEX `idx_conversation_id` (`conversation_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识文档表';

CREATE TABLE IF NOT EXISTS `knowledge_segment` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '片段ID',
    `text` LONGTEXT NOT NULL COMMENT '文本内容',
    `chunk_id` VARCHAR(255) NOT NULL COMMENT '分片ID',
    `metadata` JSON NULL COMMENT '元数据',
    `document_id` BIGINT NOT NULL COMMENT '所属文档ID',
    `chunk_order` INT NOT NULL COMMENT '顺序',
    `embedding_id` VARCHAR(255) NULL COMMENT '嵌入ID',
    `status` VARCHAR(32) NULL COMMENT '状态',
    `skip_embedding` INT NOT NULL DEFAULT 0 COMMENT '是否跳过嵌入生成',
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
    `lock_version` INT NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '是否删除：0-未删除，1-已删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_chunk_id` (`chunk_id`),
    INDEX `idx_document_id` (`document_id`),
    INDEX `idx_document_id_chunk_order` (`document_id`, `chunk_order`),
    INDEX `idx_document_status_skip` (`document_id`, `status`, `skip_embedding`),
    INDEX `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识片段表';

CREATE TABLE IF NOT EXISTS `chat_conversation` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `conversation_id` VARCHAR(64) NOT NULL COMMENT '会话唯一标识',
    `user_id` VARCHAR(64) NOT NULL COMMENT '用户ID',
    `title` VARCHAR(512) NULL COMMENT '会话标题',
    `status` VARCHAR(32) NOT NULL DEFAULT 'active' COMMENT '状态：active/deleted',
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
    `lock_version` INT NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '是否删除：0-未删除，1-已删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_conversation_id` (`conversation_id`),
    INDEX `idx_user_status_updated` (`user_id`, `status`, `updated_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI对话会话表';

CREATE TABLE IF NOT EXISTS `chat_message` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `message_id` VARCHAR(64) NOT NULL COMMENT '消息唯一标识',
    `conversation_id` VARCHAR(64) NOT NULL COMMENT '所属会话ID',
    `type` VARCHAR(32) NOT NULL COMMENT '角色：USER/ASSISTANT',
    `content` LONGTEXT NULL COMMENT '消息内容',
    `transform_content` LONGTEXT NULL COMMENT '改写后的查询内容',
    `token_count` INT NULL COMMENT 'Token数量',
    `model_name` VARCHAR(128) NULL COMMENT '使用的模型名称',
    `rag_references` JSON NULL COMMENT 'RAG引用信息',
    `metadata` JSON NULL COMMENT '扩展元数据',
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
    `lock_version` INT NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '是否删除：0-未删除，1-已删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_message_id` (`message_id`),
    INDEX `idx_conversation_created` (`conversation_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI对话消息表';
