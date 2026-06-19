package org.yun.agent.tool;

import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.yun.dto.AcademicPaperReadingResultDto;
import org.yun.service.academic.AcademicPaperReadingService;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AcademicPaperReadingToolsTest {

    @Test
    void springCanInstantiateToolWithReadingServiceDependency() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(AcademicPaperReadingService.class, () -> mock(AcademicPaperReadingService.class));
            context.register(AcademicPaperReadingTools.class);
            context.refresh();

            assertNotNull(context.getBean(AcademicPaperReadingTools.class));
        }
    }

    @Test
    void readToolDelegatesToReadingServiceWithBoundConversation() {
        AcademicPaperReadingService readingService = mock(AcademicPaperReadingService.class);
        AcademicPaperReadingResultDto expected = new AcademicPaperReadingResultDto();
        when(readingService.readFromLastSearch("conversation-1", 2)).thenReturn(expected);

        AcademicPaperReadingTools tools = new AcademicPaperReadingTools(readingService)
                .scopedToConversation("conversation-1");

        assertEquals(expected, tools.readAcademicPaperFromLastSearch(2));
        verify(readingService).readFromLastSearch("conversation-1", 2);
    }

    @Test
    void readToolThrowsWhenNoConversationIsBound() {
        AcademicPaperReadingTools tools = new AcademicPaperReadingTools(mock(AcademicPaperReadingService.class));

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> tools.readAcademicPaperFromLastSearch(1));

        assertTrue(exception.getMessage().contains("当前会话未绑定"));
    }

    @Test
    void readToolBlocksAutomaticRetryWithinSameScopedToolInstance() {
        AcademicPaperReadingService readingService = mock(AcademicPaperReadingService.class);
        AcademicPaperReadingResultDto failed = new AcademicPaperReadingResultDto();
        failed.setStatus("FAILED");
        failed.setFullTextRead(false);
        failed.setRetryable(true);
        failed.setTitle("Attention Is All You Need");
        failed.setStageMessages(List.of("MinerU 精读链路失败"));
        when(readingService.readFromLastSearch("conversation-1", 1)).thenReturn(failed);

        AcademicPaperReadingTools tools = new AcademicPaperReadingTools(readingService)
                .scopedToConversation("conversation-1");

        assertEquals(failed, tools.readAcademicPaperFromLastSearch(1));
        AcademicPaperReadingResultDto blocked = tools.readAcademicPaperFromLastSearch(1);

        assertEquals("FAILED", blocked.getStatus());
        assertEquals("Attention Is All You Need", blocked.getTitle());
        assertTrue(blocked.isRetryable());
        assertTrue(blocked.getStageMessages().contains("已阻止本轮自动重试，请等待用户明确要求重试。"));
        verify(readingService, times(1)).readFromLastSearch("conversation-1", 1);
    }

    @Test
    void readToolDescriptionMentionsOpenAlexOpenPdfSupport() throws Exception {
        Method method = AcademicPaperReadingTools.class.getMethod("readAcademicPaperFromLastSearch", Integer.class);
        String description = method.getAnnotation(Tool.class).description();

        assertTrue(description.contains("V1.4"));
        assertTrue(description.contains("OpenAlex"));
        assertTrue(description.contains("open-access PDF"));
    }
}
