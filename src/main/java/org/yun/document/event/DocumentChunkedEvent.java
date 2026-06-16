package org.yun.document.event;

import org.springframework.context.ApplicationEvent;

public class DocumentChunkedEvent extends ApplicationEvent {

    private final Long documentId;
    private final int segmentCount;

    public DocumentChunkedEvent(Object source, Long documentId, int segmentCount) {
        super(source);
        this.documentId = documentId;
        this.segmentCount = segmentCount;
    }

    public Long getDocumentId() {
        return documentId;
    }

    public int getSegmentCount() {
        return segmentCount;
    }
}
