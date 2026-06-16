package org.yun.document.event;

import org.springframework.context.ApplicationEvent;

public class DocumentUploadedEvent extends ApplicationEvent {

    private final Long documentId;
    private final String pdfUrl;

    public DocumentUploadedEvent(Object source, Long documentId, String pdfUrl) {
        super(source);
        this.documentId = documentId;
        this.pdfUrl = pdfUrl;
    }

    public Long getDocumentId() {
        return documentId;
    }

    public String getPdfUrl() {
        return pdfUrl;
    }
}
