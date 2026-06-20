package org.yun.service.mineru;

import org.yun.service.FileStorageService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PdfParseServiceTest {

    @Test
    void usesPresignedMinioUrlWhenSubmittingPdfToMineru() throws Exception {
        MineruCloudApiClient mineruClient = mock(MineruCloudApiClient.class);
        FileStorageService fileStorageService = mock(FileStorageService.class);
        ImageDescriptionService imageDescriptionService = mock(ImageDescriptionService.class);
        PdfParseService service = new PdfParseService(mineruClient, fileStorageService, imageDescriptionService);
        RuntimeException submitFailure = new RuntimeException("stop after submit");

        when(fileStorageService.extractObjectName("http://minio.example/mineru-data/docs/global/pdf/51/demo.pdf"))
                .thenReturn("docs/global/pdf/51/demo.pdf");
        when(fileStorageService.createPresignedGetUrl("docs/global/pdf/51/demo.pdf"))
                .thenReturn("http://minio.example/mineru-data/docs/global/pdf/51/demo.pdf?X-Amz-Signature=abc");
        when(mineruClient.submitTask("http://minio.example/mineru-data/docs/global/pdf/51/demo.pdf?X-Amz-Signature=abc"))
                .thenThrow(submitFailure);

        RuntimeException thrown = assertThrows(RuntimeException.class, () ->
                service.parsePdfToMarkdown(
                        "http://minio.example/mineru-data/docs/global/pdf/51/demo.pdf",
                        51L,
                        null
                ));

        assertSame(submitFailure, thrown);
        verify(mineruClient).submitTask("http://minio.example/mineru-data/docs/global/pdf/51/demo.pdf?X-Amz-Signature=abc");
    }

    @Test
    void replacesImagesWithTextDescriptionWithoutUploadingToMinio() throws Exception {
        MineruCloudApiClient mineruClient = mock(MineruCloudApiClient.class);
        FileStorageService fileStorageService = mock(FileStorageService.class);
        ImageDescriptionService imageDescriptionService = mock(ImageDescriptionService.class);
        PdfParseService service = new PdfParseService(mineruClient, fileStorageService, imageDescriptionService);

        when(mineruClient.submitTask("https://example.com/demo.pdf")).thenReturn("task-1");
        when(mineruClient.pollTaskResult("task-1"))
                .thenReturn(new MineruCloudApiClient.TaskResult("done", "https://example.com/result.zip", null));
        when(mineruClient.downloadZip("https://example.com/result.zip")).thenReturn(zipBytes());
        when(imageDescriptionService.generateDescriptionFromFile(any(Path.class)))
                .thenReturn("一张系统架构图，包含 API 网关和数据库");

        String markdown = service.parsePdfToMarkdown("https://example.com/demo.pdf", 51L, "conversation-1");

        assertTrue(markdown.contains("[图片描述: 一张系统架构图，包含 API 网关和数据库]"));
        assertFalse(markdown.contains("minio-object://"));
        assertFalse(markdown.contains("!["));
        // 不应上传图片到 MinIO
        verify(fileStorageService, never()).uploadFile(any(), any(byte[].class), any());
    }

    @Test
    void fallsBackToAltTextWhenDescriptionIsEmpty() throws Exception {
        MineruCloudApiClient mineruClient = mock(MineruCloudApiClient.class);
        FileStorageService fileStorageService = mock(FileStorageService.class);
        ImageDescriptionService imageDescriptionService = mock(ImageDescriptionService.class);
        PdfParseService service = new PdfParseService(mineruClient, fileStorageService, imageDescriptionService);

        when(mineruClient.submitTask("https://example.com/demo.pdf")).thenReturn("task-1");
        when(mineruClient.pollTaskResult("task-1"))
                .thenReturn(new MineruCloudApiClient.TaskResult("done", "https://example.com/result.zip", null));
        when(mineruClient.downloadZip("https://example.com/result.zip")).thenReturn(zipBytesWithAlt());
        when(imageDescriptionService.generateDescriptionFromFile(any(Path.class)))
                .thenReturn("");

        String markdown = service.parsePdfToMarkdown("https://example.com/demo.pdf", 51L, null);

        assertTrue(markdown.contains("[图片描述: 架构图]"));
    }

    @Test
    void capsImageDescriptionsPerDocumentToAvoidRateLimit() throws Exception {
        MineruCloudApiClient mineruClient = mock(MineruCloudApiClient.class);
        FileStorageService fileStorageService = mock(FileStorageService.class);
        ImageDescriptionService imageDescriptionService = mock(ImageDescriptionService.class);
        PdfParseService service = new PdfParseService(mineruClient, fileStorageService, imageDescriptionService);
        ReflectionTestUtils.setField(service, "maxImagesPerDocument", 1);

        when(mineruClient.submitTask("https://example.com/demo.pdf")).thenReturn("task-1");
        when(mineruClient.pollTaskResult("task-1"))
                .thenReturn(new MineruCloudApiClient.TaskResult("done", "https://example.com/result.zip", null));
        when(mineruClient.downloadZip("https://example.com/result.zip")).thenReturn(zipBytesWithThreeImages());
        when(imageDescriptionService.generateDescriptionFromFile(any(Path.class))).thenReturn("模型生成的图片描述");

        String markdown = service.parsePdfToMarkdown("https://example.com/demo.pdf", 51L, null);

        verify(imageDescriptionService, times(1)).generateDescriptionFromFile(any(Path.class));
        assertFalse(markdown.contains("!["));
        assertTrue(markdown.contains("[图片描述:"));
    }

    private byte[] zipBytes() throws Exception {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(outputStream, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry("result/demo.md"));
            zip.write("这里有一张图：![figure](images/figure.png)".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("result/images/figure.png"));
            zip.write(new byte[]{1, 2, 3});
            zip.closeEntry();
        }
        return outputStream.toByteArray();
    }

    private byte[] zipBytesWithAlt() throws Exception {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(outputStream, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry("result/demo.md"));
            zip.write("这里有一张图：![架构图](images/arch.png)".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("result/images/arch.png"));
            zip.write(new byte[]{4, 5, 6});
            zip.closeEntry();
        }
        return outputStream.toByteArray();
    }

    private byte[] zipBytesWithThreeImages() throws Exception {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(outputStream, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry("result/demo.md"));
            zip.write("""
                    图1：![图1](images/one.png)
                    图2：![图2](images/two.png)
                    图3：![图3](images/three.png)
                    """.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("result/images/one.png"));
            zip.write(new byte[]{1});
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("result/images/two.png"));
            zip.write(new byte[]{2});
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("result/images/three.png"));
            zip.write(new byte[]{3});
            zip.closeEntry();
        }
        return outputStream.toByteArray();
    }
}
