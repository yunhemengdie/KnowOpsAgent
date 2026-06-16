package org.yun.dto;

import lombok.Getter;
import lombok.Setter;

@Setter
@Getter
public class FileUploadRes {

    private String fileName;
    private String filePath;
    private Long fileSize;
    private Long docId;
    private String status;

    public FileUploadRes() {
    }

    public FileUploadRes(String fileName, String filePath, Long fileSize) {
        this.fileName = fileName;
        this.filePath = filePath;
        this.fileSize = fileSize;
    }

    public FileUploadRes(String fileName, String filePath, Long fileSize, Long docId, String status) {
        this.fileName = fileName;
        this.filePath = filePath;
        this.fileSize = fileSize;
        this.docId = docId;
        this.status = status;
    }
}
