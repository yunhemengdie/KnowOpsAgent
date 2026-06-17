package org.yun.dto;

import java.util.ArrayList;
import java.util.List;

public class AcademicPaperReadingResultDto {

    private String status;
    private boolean fullTextRead;
    private boolean retryable;
    private Long documentId;
    private String title;
    private String source;
    private String arxivId;
    private String url;
    private String pdfUrl;
    private String evidenceMarkdown;
    private String downgradeNote;
    private String errorMessage;
    private List<String> stageMessages = new ArrayList<>();

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public boolean isFullTextRead() {
        return fullTextRead;
    }

    public void setFullTextRead(boolean fullTextRead) {
        this.fullTextRead = fullTextRead;
    }

    public boolean isRetryable() {
        return retryable;
    }

    public void setRetryable(boolean retryable) {
        this.retryable = retryable;
    }

    public Long getDocumentId() {
        return documentId;
    }

    public void setDocumentId(Long documentId) {
        this.documentId = documentId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getArxivId() {
        return arxivId;
    }

    public void setArxivId(String arxivId) {
        this.arxivId = arxivId;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public String getPdfUrl() {
        return pdfUrl;
    }

    public void setPdfUrl(String pdfUrl) {
        this.pdfUrl = pdfUrl;
    }

    public String getEvidenceMarkdown() {
        return evidenceMarkdown;
    }

    public void setEvidenceMarkdown(String evidenceMarkdown) {
        this.evidenceMarkdown = evidenceMarkdown;
    }

    public String getDowngradeNote() {
        return downgradeNote;
    }

    public void setDowngradeNote(String downgradeNote) {
        this.downgradeNote = downgradeNote;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public List<String> getStageMessages() {
        return stageMessages;
    }

    public void setStageMessages(List<String> stageMessages) {
        this.stageMessages = stageMessages == null ? new ArrayList<>() : new ArrayList<>(stageMessages);
    }
}
