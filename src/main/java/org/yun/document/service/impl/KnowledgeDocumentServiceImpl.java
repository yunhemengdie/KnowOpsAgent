package org.yun.document.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.yun.document.entity.KnowledgeDocument;
import org.yun.document.mapper.KnowledgeDocumentMapper;
import org.yun.document.service.KnowledgeDocumentService;
import org.springframework.stereotype.Service;

@Service
public class KnowledgeDocumentServiceImpl
        extends ServiceImpl<KnowledgeDocumentMapper, KnowledgeDocument>
        implements KnowledgeDocumentService {
}
