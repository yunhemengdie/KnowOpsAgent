package org.yun.service;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.service.vector.request.DeleteReq;
import io.milvus.v2.service.vector.request.InsertReq;
import io.milvus.v2.service.vector.response.DeleteResp;
import io.milvus.v2.service.vector.response.InsertResp;
import org.yun.client.MilvusClientFactory;
import lombok.Getter;
import lombok.Setter;
import org.yun.constant.MilvusConstants;
import org.yun.document.service.DocumentProcessService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 向量索引服务
 * 负责读取文件、生成向量、存储到 Milvus
 */
@Service
public class VectorIndexService {

    private static final Logger logger = LoggerFactory.getLogger(VectorIndexService.class);
    private static final Gson GSON = new Gson();

    @Autowired
    private MilvusClientV2 milvusClient;

    @Autowired
    private MilvusClientFactory milvusClientFactory;

    @Autowired
    @Lazy
    private DocumentProcessService documentProcessService;

    @Value("${file.upload.path}")
    private String uploadPath;

    /**
     * 索引指定目录下的所有文件
     * 
     * @param directoryPath 目录路径（可选，默认使用配置的上传目录）
     * @return 索引结果  这里可以优化：定时重建目录下所有文件的索引
     */
    public IndexingResult indexDirectory(String directoryPath) {
        IndexingResult result = new IndexingResult();
        result.setStartTime(LocalDateTime.now());

        try {
            // 使用指定目录或默认上传目录
            String targetPath = (directoryPath != null && !directoryPath.trim().isEmpty()) 
                    ? directoryPath : uploadPath;
                    
            Path dirPath = Paths.get(targetPath).normalize();
            File directory = dirPath.toFile();
            
            if (!directory.exists() || !directory.isDirectory()) {
                throw new IllegalArgumentException("目录不存在或不是有效目录: " + targetPath);
            }

            result.setDirectoryPath(directory.getAbsolutePath());

            // 获取所有支持的文件
            File[] files = directory.listFiles((dir, name) -> 
                name.endsWith(".txt") || name.endsWith(".md")
            );

            if (files == null || files.length == 0) {
                logger.warn("目录中没有找到支持的文件: {}", targetPath);
                result.setTotalFiles(0);
                result.setSuccess(true);
                result.setEndTime(LocalDateTime.now());
                return result;
            }

            result.setTotalFiles(files.length);
            logger.info("开始索引目录: {}, 找到 {} 个文件", targetPath, files.length);

            // 遍历并索引每个文件
            for (File file : files) {
                try {
                    indexSingleFile(file.getAbsolutePath());
                    result.incrementSuccessCount();
                    logger.info("✓ 文件索引成功: {}", file.getName());
                } catch (Exception e) {
                    result.incrementFailCount();
                    result.addFailedFile(file.getAbsolutePath(), e.getMessage());
                    logger.error("✗ 文件索引失败: {}", file.getName(), e);
                }
            }

            result.setSuccess(result.getFailCount() == 0);
            result.setEndTime(LocalDateTime.now());

            logger.info("目录索引完成: 总数={}, 成功={}, 失败={}", 
                result.getTotalFiles(), result.getSuccessCount(), result.getFailCount());

            return result;

        } catch (Exception e) {
            logger.error("索引目录失败", e);
            result.setSuccess(false);
            result.setErrorMessage(e.getMessage());
            result.setEndTime(LocalDateTime.now());
            return result;
        }
    }

    /**
     * 索引单个文件
     * 
     * @param filePath 文件路径
     * @throws Exception 索引失败时抛出异常
     */
    public void indexSingleFile(String filePath) throws Exception {
        Path path = Paths.get(filePath).normalize();
        File file = path.toFile();
        
        if (!file.exists() || !file.isFile()) {
            throw new IllegalArgumentException("文件不存在: " + filePath);
        }

        try {
            documentProcessService.upload(new PathMultipartFile(path));
            logger.info("文件已提交文档异步处理链路: {}", path);
        } catch (IOException e) {
            throw new RuntimeException("读取文件失败: " + filePath, e);
        }
    }

    /**
     * 删除文件的旧数据（根据 metadata._source）
     */
    public void deleteExistingData(String filePath) {
        try {
            ensureCollectionReady();
            DeleteResp response = deleteExistingDataOnce(filePath);

            logger.info("✓ 已删除文件的旧数据: {}, 删除记录数: {}", normalizeSource(filePath), response.getDeleteCnt());

        } catch (Exception e) {
            if (!isCollectionMissing(e)) {
                logger.warn("删除旧数据失败（可能是首次索引）: {}", e.getMessage());
                return;
            }

            try {
                logger.warn("删除旧数据时发现 collection 不存在，准备自动创建后重试: {}", e.getMessage());
                rebuildCollectionReadyState();
                DeleteResp response = deleteExistingDataOnce(filePath);
                logger.info("✓ 已删除文件的旧数据: {}, 删除记录数: {}", normalizeSource(filePath), response.getDeleteCnt());
            } catch (Exception retryException) {
                logger.warn("自动创建 collection 后删除旧数据仍失败（可能是首次索引）: {}", retryException.getMessage());
            }
        }
    }

    public String normalizeSource(String filePath) {
        if (filePath == null || filePath.isBlank()) {
            return "";
        }
        if (filePath.startsWith("http://") || filePath.startsWith("https://")) {
            return filePath;
        }
        Path path = Paths.get(filePath).normalize();
        return path.toString().replace(File.separator, "/");
    }

    /**
     * 删除指定会话的所有向量数据（metadata._session_id == conversationId）。
     * 用于会话删除时清理关联的会话级文档向量。
     */
    public void deleteByConversationId(String conversationId) {
        if (conversationId == null || conversationId.isBlank()) {
            return;
        }
        String escaped = conversationId.replace("\\", "\\\\").replace("\"", "\\\"");
        String expr = String.format("metadata[\"_session_id\"] == \"%s\"", escaped);
        try {
            ensureCollectionReady();
            DeleteResp response = milvusClient.delete(DeleteReq.builder()
                    .collectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                    .filter(expr)
                    .build());
            logger.info("删除会话关联向量: conversationId={}, deleteExpr={}, deleteCnt={}",
                    conversationId, expr, response.getDeleteCnt());
        } catch (Exception e) {
            logger.warn("删除会话关联向量失败: conversationId={}, error={}", conversationId, e.getMessage(), e);
        }
    }

    /**
     * 插入向量到 Milvus
     */
    public void insertToMilvus(String id, String content, List<Float> vector, Map<String, Object> metadata) throws Exception {
        try {
            ensureCollectionReady();
            InsertResp insertResponse = insertToMilvusOnce(id, content, vector, metadata);

            logger.debug("向量插入成功: id={}, source={}, chunk={}, insertCnt={}",
                    id, metadata.get("_source"), metadata.get("chunkIndex"), insertResponse.getInsertCnt());

        } catch (Exception e) {
            if (isCollectionMissing(e)) {
                logger.warn("插入向量时发现 collection 不存在，准备自动创建后重试: {}", e.getMessage());
                rebuildCollectionReadyState();
                InsertResp insertResponse = insertToMilvusOnce(id, content, vector, metadata);
                logger.debug("向量插入成功: id={}, source={}, chunk={}, insertCnt={}",
                        id, metadata.get("_source"), metadata.get("chunkIndex"), insertResponse.getInsertCnt());
                return;
            }

            logger.error("插入向量到 Milvus 失败", e);
            throw e;
        }
    }

    private void ensureCollectionReady() {
        milvusClientFactory.ensureBizCollectionReady(milvusClient);
    }

    private void rebuildCollectionReadyState() {
        milvusClientFactory.invalidateBizCollectionReady();
        milvusClientFactory.ensureBizCollectionReady(milvusClient);
    }

    private DeleteResp deleteExistingDataOnce(String filePath) {
        String normalizedPath = normalizeSource(filePath);

        // 构建删除表达式：metadata["_source"] == "xxx"
        String expr = String.format("metadata[\"_source\"] == \"%s\"", normalizedPath);

        logger.info("准备删除旧数据，路径: {}, 表达式: {}", normalizedPath, expr);

        return milvusClient.delete(DeleteReq.builder()
                .collectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                .filter(expr)
                .build());
    }

    private InsertResp insertToMilvusOnce(String id, String content, List<Float> vector, Map<String, Object> metadata) {
        JsonObject row = new JsonObject();
        row.addProperty(MilvusConstants.ID_FIELD, id);
        row.addProperty(MilvusConstants.CONTENT_FIELD, content);
        row.add(MilvusConstants.DENSE_VECTOR_FIELD, GSON.toJsonTree(vector));
        row.add(MilvusConstants.METADATA_FIELD, GSON.toJsonTree(metadata).getAsJsonObject());

        return milvusClient.insert(InsertReq.builder()
                .collectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                .data(Collections.singletonList(row))
                .build());
    }

    private boolean isCollectionMissing(Exception e) {
        String message = e.getMessage();
        if (message == null) {
            return false;
        }
        String lowerMessage = message.toLowerCase(Locale.ROOT);
        return lowerMessage.contains("collection")
                && (lowerMessage.contains("not found")
                || lowerMessage.contains("not exist")
                || lowerMessage.contains("doesn't exist")
                || lowerMessage.contains("does not exist"));
    }

    /**
     * 索引结果类
     */
    @Getter
    public static class IndexingResult {
        @Setter
        private boolean success;
        @Setter
        private String directoryPath;
        @Setter
        private int totalFiles;
        private int successCount;
        private int failCount;
        @Setter
        private LocalDateTime startTime;
        @Setter
        private LocalDateTime endTime;
        @Setter
        private String errorMessage;
        private Map<String, String> failedFiles = new HashMap<>();

        public void incrementSuccessCount() {
            this.successCount++;
        }

        public void incrementFailCount() {
            this.failCount++;
        }

        public long getDurationMs() {
            if (startTime != null && endTime != null) {
                return java.time.Duration.between(startTime, endTime).toMillis();
            }
            return 0;
        }

        public void addFailedFile(String filePath, String error) {
            this.failedFiles.put(filePath, error);
        }
    }

    private static class PathMultipartFile implements MultipartFile {

        private final Path path;
        private final byte[] bytes;
        private final String contentType;

        private PathMultipartFile(Path path) throws IOException {
            this.path = path;
            this.bytes = Files.readAllBytes(path);
            this.contentType = Files.probeContentType(path);
        }

        @Override
        public String getName() {
            return "file";
        }

        @Override
        public String getOriginalFilename() {
            Path fileName = path.getFileName();
            return fileName == null ? "" : fileName.toString();
        }

        @Override
        public String getContentType() {
            return contentType;
        }

        @Override
        public boolean isEmpty() {
            return bytes.length == 0;
        }

        @Override
        public long getSize() {
            return bytes.length;
        }

        @Override
        public byte[] getBytes() throws IOException {
            return bytes;
        }

        @Override
        public InputStream getInputStream() throws IOException {
            return new ByteArrayInputStream(bytes);
        }

        @Override
        public void transferTo(File dest) throws IOException, IllegalStateException {
            Files.copy(path, dest.toPath());
        }
    }
}
