package org.yun.service;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Component
public class AcademicResearchPromptLoader {

    private static final String BASE_PATH = "prompts/academic-research/agents/";

    public String load(String agentName) {
        if (agentName == null || agentName.isBlank()) {
            throw new IllegalArgumentException("agentName 不能为空");
        }
        String resourcePath = BASE_PATH + agentName.trim() + ".md";
        ClassPathResource resource = new ClassPathResource(resourcePath);
        if (!resource.exists()) {
            throw new IllegalArgumentException("Academic research agent prompt not found: " + agentName);
        }
        try {
            return resource.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load academic research agent prompt: " + agentName, e);
        }
    }
}
