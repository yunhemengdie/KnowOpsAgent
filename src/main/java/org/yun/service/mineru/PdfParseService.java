package org.yun.service.mineru;

import org.yun.service.FileStorageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Service
public class PdfParseService {

    private static final Logger logger = LoggerFactory.getLogger(PdfParseService.class);
    private static final Pattern IMAGE_PATTERN = Pattern.compile("!\\[([^]]*)\\]\\(([^)]+)\\)");
    private static final Set<String> IMAGE_EXTENSIONS = Set.of("png", "jpg", "jpeg", "gif", "webp", "bmp");

    private final MineruCloudApiClient mineruClient;
    private final FileStorageService fileStorageService;
    private final ImageDescriptionService imageDescriptionService;

    @Value("${image-description.max-images-per-document:3}")
    private int maxImagesPerDocument = 3;

    public PdfParseService(MineruCloudApiClient mineruClient,
                           FileStorageService fileStorageService,
                           ImageDescriptionService imageDescriptionService) {
        this.mineruClient = mineruClient;
        this.fileStorageService = fileStorageService;
        this.imageDescriptionService = imageDescriptionService;
    }

    /**
     * 完整 PDF 解析流程：提交 MinerU → 轮询 → 下载 ZIP → 提取 Markdown → 处理图片
     * @param conversationId 非 null 时表示会话级文档，用于构建 MinIO 存储路径
     * @return 处理后的 Markdown 内容
     */
    public String parsePdfToMarkdown(String pdfUrl, Long documentId, String conversationId) throws Exception {
        String taskId = mineruClient.submitTask(resolveMineruPdfUrl(pdfUrl));
        MineruCloudApiClient.TaskResult result = mineruClient.pollTaskResult(taskId);
        byte[] zipBytes = mineruClient.downloadZip(result.fullZipUrl());

        Path extractDir = extractZip(zipBytes);
        try {
            Path mdFile = findMarkdownFile(extractDir);
            if (mdFile == null) {
                throw new RuntimeException("No Markdown file found in MinerU result ZIP");
            }

            List<Path> imageFiles = findImageFiles(extractDir);
            String markdownContent = Files.readString(mdFile, StandardCharsets.UTF_8);

            if (!imageFiles.isEmpty()) {
                markdownContent = processImages(markdownContent, imageFiles, extractDir, documentId, conversationId);
            }

            return markdownContent;
        } finally {
            cleanupTempDir(extractDir);
        }
    }

    private String resolveMineruPdfUrl(String pdfUrl) throws Exception {
        String objectName = fileStorageService.extractObjectName(pdfUrl);
        if (objectName == null) {
            return pdfUrl;
        }
        return fileStorageService.createPresignedGetUrl(objectName);
    }

    private Path extractZip(byte[] zipBytes) throws IOException {
        Path extractDir = Files.createTempDirectory("mineru-pdf-");
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                Path entryPath = extractDir.resolve(entry.getName()).normalize();
                if (!entryPath.startsWith(extractDir)) {
                    logger.warn("Skipping unsafe ZIP entry: {}", entry.getName());
                    continue;
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(entryPath);
                } else {
                    Files.createDirectories(entryPath.getParent());
                    Files.copy(zis, entryPath, StandardCopyOption.REPLACE_EXISTING);
                }
                zis.closeEntry();
            }
        }
        return extractDir;
    }

    private Path findMarkdownFile(Path extractDir) throws IOException {
        try (Stream<Path> paths = Files.walk(extractDir)) {
            return paths.filter(p -> p.toString().endsWith(".md"))
                    .findFirst().orElse(null);
        }
    }

    private List<Path> findImageFiles(Path extractDir) throws IOException {
        try (Stream<Path> paths = Files.walk(extractDir)) {
            return paths.filter(p -> {
                String name = p.getFileName().toString().toLowerCase();
                int dot = name.lastIndexOf('.');
                return dot > 0 && IMAGE_EXTENSIONS.contains(name.substring(dot + 1));
            }).sorted().toList();
        }
    }

    private String processImages(String markdown, List<Path> imageFiles, Path extractDir, Long documentId, String conversationId) {
        Map<String, String> localToDescription = new HashMap<>();
        int maxDescriptions = Math.max(maxImagesPerDocument, 0);
        int attemptedDescriptions = 0;

        for (Path imageFile : imageFiles) {
            if (attemptedDescriptions >= maxDescriptions) {
                logger.debug("Skip image description after reaching per-document limit: {}", imageFile);
                continue;
            }
            attemptedDescriptions++;
            try {
                String relativePath = extractDir.relativize(imageFile).toString().replace("\\", "/");

                String description = imageDescriptionService.generateDescriptionFromFile(imageFile);
                localToDescription.put(relativePath, description);

                logger.debug("Image description generated: {} -> {}", relativePath,
                        description.length() > 50 ? description.substring(0, 50) + "..." : description);
            } catch (Exception e) {
                logger.warn("Failed to process image: {}", imageFile, e);
            }
        }

        Matcher matcher = IMAGE_PATTERN.matcher(markdown);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String originalPath = matcher.group(2);
            String normalizedPath = normalizeImagePath(originalPath);
            String description = findMatchingDescription(normalizedPath, localToDescription);

            if (description != null && !description.isBlank()) {
                matcher.appendReplacement(sb, Matcher.quoteReplacement("[图片描述: " + description + "]"));
            } else {
                // 无法生成描述时，保留原始 alt 文本作为描述
                String alt = matcher.group(1);
                if (alt != null && !alt.isBlank()) {
                    matcher.appendReplacement(sb, Matcher.quoteReplacement("[图片描述: " + alt + "]"));
                } else {
                    matcher.appendReplacement(sb, Matcher.quoteReplacement("[图片描述: 图片]"));
                }
            }
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private String normalizeImagePath(String path) {
        if (path.startsWith("./")) {
            path = path.substring(2);
        }
        return path.replace("\\", "/");
    }

    private String findMatchingDescription(String normalizedPath, Map<String, String> localToDescription) {
        if (localToDescription.containsKey(normalizedPath)) {
            return localToDescription.get(normalizedPath);
        }
        for (Map.Entry<String, String> entry : localToDescription.entrySet()) {
            if (entry.getKey().endsWith(normalizedPath) || normalizedPath.endsWith(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

    private void cleanupTempDir(Path dir) {
        Thread.startVirtualThread(() -> {
            try (Stream<Path> paths = Files.walk(dir)) {
                paths.sorted(Comparator.reverseOrder())
                        .forEach(p -> { try { Files.delete(p); } catch (IOException ignored) {} });
            } catch (IOException e) {
                logger.warn("Failed to cleanup temp dir: {}", dir, e);
            }
        });
    }
}
