package org.yun.service;

import com.alibaba.cloud.ai.graph.agent.hook.skills.SkillsAgentHook;
import com.alibaba.cloud.ai.graph.skills.registry.classpath.ClasspathSkillRegistry;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcademicSearchSkillWiringTest {

    @Test
    void skillsApiClassesAreAvailable() {
        assertNotNull(SkillsAgentHook.class);
        assertNotNull(ClasspathSkillRegistry.class);
    }

    @Test
    void academicSkillMarkdownExistsOnClasspath() {
        assertNotNull(getClass().getClassLoader().getResource("skills/academic-search/SKILL.md"));
    }

    @Test
    void academicSearchSkillDescribesSearchOnlyMultiSourceBehavior() throws Exception {
        try (InputStream inputStream = getClass().getClassLoader()
                .getResourceAsStream("skills/academic-search/SKILL.md")) {
            assertNotNull(inputStream);
            String text = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);

            assertTrue(text.contains("5-8"));
            assertTrue(text.contains("last 5 years"));
            assertTrue(text.contains("relevance first, then recency, then source priority"));
            assertTrue(text.contains("Authors if available"));
            assertTrue(text.toLowerCase(Locale.ROOT).contains("categories or concepts"));
            assertTrue(text.contains("configured academic metadata sources"));
            assertTrue(text.contains("arXiv"));
            assertTrue(text.contains("OpenAlex"));
            assertTrue(text.toLowerCase(Locale.ROOT).contains("ask at most one clarifying question"));
            assertTrue(text.contains("Do not claim to have read the full PDF"));
            assertTrue(text.contains("Preserve the exact order returned by `searchAcademicPapers`"));
            assertTrue(text.contains("Do not re-rank, regroup, or reorder the returned papers"));
            assertTrue(text.contains("maxResults=1"));
            assertTrue(text.contains("one representative paper"));

            assertFalse(text.contains("readAcademicPaperFromLastSearch"));
            assertFalse(text.contains("Full-reading"));
            assertFalse(text.contains("MinerU"));
            assertFalse(text.contains("fullTextRead=true"));
        }
    }
}
