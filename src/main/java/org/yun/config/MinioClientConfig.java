package org.yun.config;

import io.minio.MinioClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class MinioClientConfig {

    private static final Logger logger = LoggerFactory.getLogger(MinioClientConfig.class);

    @Bean
    public MinioClient minioClient(MinioConfig minioConfig) {
        logger.info("Creating MinIO client: endpoint={}, bucket={}", minioConfig.getEndpoint(), minioConfig.getBucketName());
        return MinioClient.builder()
                .endpoint(minioConfig.getEndpoint())
                .credentials(minioConfig.getAccessKey(), minioConfig.getSecretKey())
                .build();
    }
}
