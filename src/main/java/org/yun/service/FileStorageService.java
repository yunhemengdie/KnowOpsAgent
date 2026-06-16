package org.yun.service;

import io.minio.*;
import io.minio.http.Method;
import org.yun.config.MinioConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.util.concurrent.TimeUnit;

@Service
public class FileStorageService {

    private static final Logger logger = LoggerFactory.getLogger(FileStorageService.class);
    public static final String MINIO_OBJECT_URI_PREFIX = "minio-object://";

    private final MinioClient minioClient;
    private final MinioConfig minioConfig;

    public FileStorageService(MinioClient minioClient, MinioConfig minioConfig) {
        this.minioClient = minioClient;
        this.minioConfig = minioConfig;
    }

    private void createBucketIfNotExists() throws Exception {
        String bucketName = minioConfig.getBucketName();
        if (!minioClient.bucketExists(BucketExistsArgs.builder().bucket(bucketName).build())) {
            minioClient.makeBucket(MakeBucketArgs.builder().bucket(bucketName).build());
            String policy = """
                    {"Version":"2012-10-17","Statement":[{"Effect":"Allow","Principal":{"AWS":["*"]},"Action":["s3:GetObject"],"Resource":["arn:aws:s3:::%s/*"]}]}
                    """.formatted(bucketName).trim();
            minioClient.setBucketPolicy(
                    SetBucketPolicyArgs.builder().bucket(bucketName).config(policy).build());
        }
    }

    public String uploadFile(String objectName, byte[] content, String contentType) throws Exception {
        createBucketIfNotExists();
        try (InputStream stream = new ByteArrayInputStream(content)) {
            minioClient.putObject(
                    PutObjectArgs.builder()
                            .bucket(minioConfig.getBucketName())
                            .object(objectName)
                            .stream(stream, content.length, -1)
                            .contentType(contentType)
                            .build());
            return buildUrl(objectName);
        }
    }

    public String uploadFile(MultipartFile file, String objectName) throws Exception {
        createBucketIfNotExists();
        minioClient.putObject(
                PutObjectArgs.builder()
                        .bucket(minioConfig.getBucketName())
                        .object(objectName)
                        .stream(file.getInputStream(), file.getSize(), -1)
                        .contentType(file.getContentType())
                        .build());
        return buildUrl(objectName);
    }

    public InputStream downloadFile(String objectName) throws Exception {
        return minioClient.getObject(
                GetObjectArgs.builder()
                        .bucket(minioConfig.getBucketName())
                        .object(objectName)
                        .build());
    }

    public String createPresignedGetUrl(String objectName) throws Exception {
        return minioClient.getPresignedObjectUrl(
                GetPresignedObjectUrlArgs.builder()
                        .method(Method.GET)
                        .bucket(minioConfig.getBucketName())
                        .object(objectName)
                        .expiry(1, TimeUnit.HOURS)
                        .build());
    }

    /**
     * 删除 MinIO 中的文件对象。
     * @param objectName 对象名称（MinIO 中的路径）
     */
    public void deleteFile(String objectName) throws Exception {
        if (objectName == null || objectName.isBlank()) {
            return;
        }
        minioClient.removeObject(
                RemoveObjectArgs.builder()
                        .bucket(minioConfig.getBucketName())
                        .object(objectName)
                        .build());
        logger.info("MinIO 文件已删除: bucket={}, object={}", minioConfig.getBucketName(), objectName);
    }

    /**
     * 从完整的 MinIO URL 中提取 objectName。
     * URL 格式: {endpoint}/{bucketName}/{objectName}
     * 返回 objectName 部分，或 null（URL 格式不匹配时）。
     */
    public String extractObjectName(String fileUrl) {
        if (fileUrl == null || fileUrl.isBlank()) {
            return null;
        }
        String prefix = minioConfig.getEndpoint() + "/" + minioConfig.getBucketName() + "/";
        if (fileUrl.startsWith(prefix)) {
            return fileUrl.substring(prefix.length());
        }
        return null;
    }

    public String normalizeObjectName(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.startsWith(MINIO_OBJECT_URI_PREFIX)) {
            return trimmed.substring(MINIO_OBJECT_URI_PREFIX.length());
        }
        String extracted = extractObjectName(trimmed);
        if (extracted != null && !extracted.isBlank()) {
            return stripQuery(extracted);
        }
        try {
            URI uri = URI.create(trimmed);
            if (uri.getScheme() != null && uri.getHost() != null) {
                String path = uri.getPath();
                String bucketPrefix = "/" + minioConfig.getBucketName() + "/";
                int bucketIndex = path == null ? -1 : path.indexOf(bucketPrefix);
                if (bucketIndex >= 0) {
                    return path.substring(bucketIndex + bucketPrefix.length());
                }
                return null;
            }
        } catch (Exception ignored) {
            // Treat non-URI values as already-normalized object names.
        }
        return stripQuery(trimmed);
    }

    public String toMinioObjectUri(String objectName) {
        if (objectName == null || objectName.isBlank()) {
            return null;
        }
        return MINIO_OBJECT_URI_PREFIX + objectName;
    }

    private String buildUrl(String objectName) {
        return String.format("%s/%s/%s", minioConfig.getEndpoint(), minioConfig.getBucketName(), objectName);
    }

    private String stripQuery(String value) {
        int queryIndex = value.indexOf('?');
        return queryIndex >= 0 ? value.substring(0, queryIndex) : value;
    }
}
