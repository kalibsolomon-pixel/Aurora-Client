package com.aurora.client.diagnostics;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CallbackFailuresTest {
    private final CallbackFailures failures = new CallbackFailures();

    @Test void repeatsDoNotExtendTheReportingWindow() {
        var error = new IllegalStateException();
        assertEquals("", failures.report("armor", error, 0));
        for (int i = 1; i <= 1000; i++) assertNull(failures.report("armor", error, i * 9_000_000L));
        assertTrue(failures.report("armor", error, 10_000_000_000L).contains("1000"));
        assertNull(failures.report("armor", error, 10_000_000_001L));
        assertTrue(failures.report("armor", error, 20_000_000_000L).startsWith(" (1 "));
    }

    @Test void otherModulesAndNewExceptionTypesAreReportedImmediately() {
        assertEquals("", failures.report("scoreboard", new IllegalArgumentException(), 1));
        assertNull(failures.report("scoreboard", new IllegalArgumentException("another frame"), 2));
        assertEquals("", failures.report("armor", new IllegalArgumentException(), 3));
        assertNotNull(failures.report("scoreboard", new NullPointerException(), 4));
    }
}
