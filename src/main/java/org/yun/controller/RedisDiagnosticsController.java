package org.yun.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.annotation.PostConstruct;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/redis")
public class RedisDiagnosticsController {

    private static final Logger logger = LoggerFactory.getLogger(RedisDiagnosticsController.class);

    private final StringRedisTemplate stringRedisTemplate;

    @Value("${spring.data.redis.host:127.0.0.1}")
    private String redisHost;

    @Value("${spring.data.redis.port:6379}")
    private int redisPort;

    @Value("${spring.data.redis.database:0}")
    private int redisDatabase;

    @Value("${spring.data.redis.password:}")
    private String redisPassword;

    public RedisDiagnosticsController(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    @PostConstruct
    public void logRedisConfig() {
        logger.info("Redis 配置: host={}, port={}, database={}, passwordConfigured={}",
                redisHost, redisPort, redisDatabase, StringUtils.hasText(redisPassword));
    }

    @GetMapping("/ping")
    public ResponseEntity<Map<String, Object>> ping() {
        Map<String, Object> result = new LinkedHashMap<>();
        try {
            String pong = stringRedisTemplate.getConnectionFactory().getConnection().ping();
            result.put("status", "ok");
            result.put("reply", pong);
            result.put("host", redisHost);
            result.put("port", redisPort);
            result.put("database", redisDatabase);
            result.put("passwordConfigured", StringUtils.hasText(redisPassword));
            result.put("passwordLength", redisPassword == null ? 0 : redisPassword.length());
            result.put("passwordSha256Prefix", sha256Prefix(redisPassword));
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            result.put("status", "error");
            result.put("message", e.getMessage());
            result.put("host", redisHost);
            result.put("port", redisPort);
            result.put("database", redisDatabase);
            result.put("passwordConfigured", StringUtils.hasText(redisPassword));
            result.put("passwordLength", redisPassword == null ? 0 : redisPassword.length());
            result.put("passwordSha256Prefix", sha256Prefix(redisPassword));
            Throwable cause = e.getCause();
            if (cause != null) {
                result.put("cause", cause.getClass().getName() + ": " + cause.getMessage());
            }
            return ResponseEntity.status(503).body(result);
        }
    }

    private String sha256Prefix(String value) {
        if (value == null) {
            return "";
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < Math.min(6, hash.length); i++) {
                builder.append(String.format("%02x", hash[i]));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException e) {
            return "unavailable";
        }
    }
}
