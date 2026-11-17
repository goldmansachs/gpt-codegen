package org.rj.modelgen.llm.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ErrorMessagesTest {

    @Test
    void joinsTheMessageWithItsCauses() {
        Throwable error = new RuntimeException("outer", new IllegalStateException("middle", new IllegalArgumentException("root")));

        assertEquals("outer: middle: root", ErrorMessages.describe(error));
    }

    @Test
    void skipsCausesThatRepeatAnEarlierMessage() {
        Throwable error = new RuntimeException("failed: root", new IllegalArgumentException("root"));

        assertEquals("failed: root", ErrorMessages.describe(error));
    }

    @Test
    void usesTheCauseWhenTheErrorHasNoMessage() {
        assertEquals("root", ErrorMessages.describe(new RuntimeException(null, new IllegalArgumentException("root"))));
    }

    @Test
    void fallsBackToTheClassNameWhenNothingHasAMessage() {
        assertEquals("IllegalStateException", ErrorMessages.describe(new IllegalStateException()));
    }

    @Test
    void collapsesWhitespaceAndCapsTheLength() {
        String description = ErrorMessages.describe(new RuntimeException("line one\n   line two " + "x".repeat(2000)));

        assertTrue(description.startsWith("line one line two "));
        assertEquals(1000, description.length());
    }

    @Test
    void survivesACauseCycle() {
        RuntimeException first = new RuntimeException("first");
        RuntimeException second = new RuntimeException("second", first);
        first.initCause(second);

        assertEquals("first: second", ErrorMessages.describe(first));
    }

    @Test
    void returnsNullForNull() {
        assertNull(ErrorMessages.describe(null));
    }
}
