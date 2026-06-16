package org.yun.document.event;

import org.springframework.context.ApplicationEvent;

public class DocumentConvertedEvent extends ApplicationEvent {

    private final Long documentId;

    public DocumentConvertedEvent(Object source, Long documentId) {
        super(source);
        this.documentId = documentId;
    }

    public Long getDocumentId() {
        return documentId;
    }
}
