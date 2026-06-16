package org.yun.service.mineru;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "mineru.cloud")
public class MineruCloudProperties {

    private boolean enabled = true;
    private String baseUrl = "https://mineru.net";
    private String token = "";
    private String modelVersion = "vlm";
    private long pollIntervalMs = 3000;
    private long pollTimeoutMs = 300000;
}
