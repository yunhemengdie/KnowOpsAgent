package org.yun.intent;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class IntentRecognitionResultTest {

    @Test
    void normalizesUnknownIntentToGeneralChat() {
        IntentRecognitionResult result = new IntentRecognitionResult();
        result.setReasoning("unknown");
        result.setRelated(true);
        result.setIntent("UNKNOWN");
        result.setSecondaryIntents(java.util.List.of("INTERNAL_DOCS", "UNKNOWN", "INTERNAL_DOCS"));
        result.setConfidence(2.0);
        result.setEntities(null);

        result.normalize();

        assertEquals(IntentType.GENERAL_CHAT.name(), result.getIntent());
        assertFalse(result.isRelated());
        assertEquals(java.util.List.of(IntentType.INTERNAL_DOCS.name()), result.getSecondaryIntents());
        assertEquals(1.0, result.getConfidence());
        assertNotNull(result.getEntities());
    }

    @Test
    void preservesAcademicSearchIntent() {
        IntentRecognitionResult result = new IntentRecognitionResult();
        result.setReasoning("academic");
        result.setRelated(false);
        result.setIntent(IntentType.ACADEMIC_SEARCH.name());
        result.setConfidence(0.92);

        result.normalize();

        assertEquals(IntentType.ACADEMIC_SEARCH.name(), result.getIntent());
        assertFalse(result.isRelated());
    }

    @Test
    void fallbackUsesCompleteSafeSchema() {
        IntentRecognitionResult result = IntentRecognitionResult.fallback("failed");

        assertEquals("failed", result.getReasoning());
        assertFalse(result.isRelated());
        assertEquals(IntentType.GENERAL_CHAT.name(), result.getIntent());
        assertEquals(0.0, result.getConfidence());
        assertNotNull(result.getEntities());
        assertNotNull(result.getEntities().getExtra());
    }
}
