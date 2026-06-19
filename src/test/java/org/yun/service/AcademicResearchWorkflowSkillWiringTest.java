package org.yun.service;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcademicResearchWorkflowSkillWiringTest {

    @Test
    void classpathAcademicResearchWorkflowSkillDefinesMultiPaperBoundary() throws Exception {
        try (var stream = getClass().getClassLoader()
                .getResourceAsStream("skills/academic-research-workflow/SKILL.md")) {
            assertNotNull(stream);
            String text = new String(stream.readAllBytes());

            assertTrue(text.contains("name: academic-research-workflow"));
            assertTrue(text.contains("startAcademicResearchWorkflow"));
            assertTrue(text.contains("related work"));
            assertTrue(text.contains("multi-paper comparison"));
            assertTrue(text.contains("Do not use this skill for simple paper search"));
            assertTrue(text.contains("Do not use this skill for single-paper reading"));
            assertTrue(text.contains("NEEDS_CONFIRMATION"));
            assertTrue(text.contains("do not call any paper-reading tool yourself"));
        }
    }

    @Test
    void externalAcademicResearchWorkflowSkillMirrorsClasspathSkill() throws Exception {
        Path path = Path.of("skills", "skills", "academic-research-workflow", "SKILL.md");
        assertTrue(Files.exists(path));
        String text = Files.readString(path);

        assertTrue(text.contains("name: academic-research-workflow"));
        assertTrue(text.contains("startAcademicResearchWorkflow"));
        assertTrue(text.contains("broad multi-paper academic research tasks"));
        assertTrue(text.contains("academic-search"));
        assertTrue(text.contains("academic-paper-reading"));
    }
}
