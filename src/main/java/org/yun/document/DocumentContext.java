package org.yun.document;

import java.util.List;

public record DocumentContext(boolean hasSessionDocuments,
                              boolean hasSearchableDocuments,
                              List<String> documentTitles) {

    public DocumentContext {
        documentTitles = documentTitles == null ? List.of() : List.copyOf(documentTitles);
    }

    public static DocumentContext empty() {
        return new DocumentContext(false, false, List.of());
    }

    public String toPromptText() {
        if (!hasSessionDocuments) {
            return "当前会话没有上传文档。";
        }
        String searchable = hasSearchableDocuments ? "是" : "否";
        String titles = documentTitles.isEmpty() ? "未记录标题" : String.join("、", documentTitles);
        return "当前会话已有上传文档；可检索：" + searchable + "；文档标题：" + titles + "。";
    }
}
