package org.yun.service;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcademicPaperReadingSkillWiringTest {

    @Test
    void academicPaperReadingSkillMarkdownExistsOnClasspath() {
        assertNotNull(getClass().getClassLoader()
                .getResource("skills/academic-paper-reading/SKILL.md"));
    }

    @Test
    void academicPaperReadingSkillDescribesNumberedSelectionAndConfirmationBoundaries() throws Exception {
        try (InputStream inputStream = getClass().getClassLoader()
                .getResourceAsStream("skills/academic-paper-reading/SKILL.md")) {
            assertNotNull(inputStream);
            String text = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);

            assertTrue(text.contains("readAcademicPaperFromLastSearch"));
            assertTrue(text.contains("one-based"));
            assertTrue(text.contains("latest academic-search results"));
            assertTrue(text.contains("searchAcademicPapers"));
            assertTrue(text.contains("Always show numbered candidates"));
            assertTrue(text.contains("Do not automatically call `readAcademicPaperFromLastSearch`"));
            assertTrue(text.contains("Only call `readAcademicPaperFromLastSearch` when the user explicitly selects"));
            assertTrue(text.contains("fullTextRead=true"));
            assertTrue(text.contains("ABSTRACT_ONLY"));
            assertTrue(text.contains("FAILED"));
            assertTrue(text.contains("retryable=true"));
            assertTrue(text.contains("Do not retry automatically"));
            assertTrue(text.contains("MinerU"));
            assertTrue(text.contains("OpenAlex"));
            assertTrue(text.contains("open-access PDF"));
        }
    }
}
