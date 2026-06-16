package org.yun.document.event;

import org.springframework.context.ApplicationEvent;

import java.util.List;

public class DocumentCleanupRequestedEvent extends ApplicationEvent {

    private final String conversationId;
    private final List<Long> documentIds;

    public DocumentCleanupRequestedEvent(Object source, String conversationId, List<Long> documentIds) {
        super(source);
        this.conversationId = conversationId;
        this.documentIds = List.copyOf(documentIds);
    }

    public String getConversationId() {
        return conversationId;
    }

    public List<Long> getDocumentIds() {
        return documentIds;
    }
}
