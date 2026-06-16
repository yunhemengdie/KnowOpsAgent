package org.yun.document.event;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Async;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DocumentEventListenerTest {

    @Test
    void documentConvertedListenerRunsAfterCommit() throws NoSuchMethodException {
        TransactionalEventListener annotation = listenerAnnotation(
                "onDocumentConverted",
                DocumentConvertedEvent.class
        );

        assertEquals(TransactionPhase.AFTER_COMMIT, annotation.phase());
        assertTrue(annotation.fallbackExecution());
    }

    @Test
    void documentChunkedListenerRunsAfterCommit() throws NoSuchMethodException {
        TransactionalEventListener annotation = listenerAnnotation(
                "onDocumentChunked",
                DocumentChunkedEvent.class
        );

        assertEquals(TransactionPhase.AFTER_COMMIT, annotation.phase());
        assertTrue(annotation.fallbackExecution());
    }

    @Test
    void documentCleanupListenerRunsAfterCommitAndAsync() throws NoSuchMethodException {
        Method method = DocumentEventListener.class.getDeclaredMethod(
                "onDocumentCleanupRequested",
                DocumentCleanupRequestedEvent.class
        );

        TransactionalEventListener eventListener = method.getAnnotation(TransactionalEventListener.class);
        Async async = method.getAnnotation(Async.class);

        assertEquals(TransactionPhase.AFTER_COMMIT, eventListener.phase());
        assertTrue(eventListener.fallbackExecution());
        assertEquals("eventListenerExecutor", async.value());
    }

    private TransactionalEventListener listenerAnnotation(String methodName, Class<?> eventType)
            throws NoSuchMethodException {
        Method method = DocumentEventListener.class.getDeclaredMethod(methodName, eventType);
        return method.getAnnotation(TransactionalEventListener.class);
    }
}
