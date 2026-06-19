package org.yun.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcademicResearchPromptLoaderTest {

    @Test
    void loadsResearchPlannerPromptFromMarkdownResource() {
        AcademicResearchPromptLoader loader = new AcademicResearchPromptLoader();

        String prompt = loader.load("research-planner");

        assertTrue(prompt.contains("research_planner_agent"));
        assertTrue(prompt.contains("NEEDS_CONFIRMATION"));
        assertTrue(prompt.contains("read only explicitly confirmed numbered papers"));
    }

    @Test
    void loadsPaperReadingPromptWithFullTextBoundary() {
        AcademicResearchPromptLoader loader = new AcademicResearchPromptLoader();

        String prompt = loader.load("paper-reading");

        assertTrue(prompt.contains("readAcademicPaperFromLastSearch"));
        assertTrue(prompt.contains("fullTextRead=true"));
        assertTrue(prompt.contains("Do not retry MinerU automatically"));
        assertTrue(prompt.contains("Do not choose papers by title, DOI, arXiv ID, URL, PDF URL, keyword, or natural-language description"));
    }

    @Test
    void missingPromptFailsClearly() {
        AcademicResearchPromptLoader loader = new AcademicResearchPromptLoader();

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> loader.load("missing-agent"));

        assertTrue(error.getMessage().contains("missing-agent"));
    }
}
