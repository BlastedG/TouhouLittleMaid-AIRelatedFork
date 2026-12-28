package com.github.tartaricacid.touhoulittlemaid.ai.service;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import org.junit.Test;

import java.net.ConnectException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class ErrorCodeSanitizeTest {
    @Test
    public void sanitizeMessageHandlesNullBlankAndOversizedStrings() {
        assertEquals("Unknown error", ErrorCode.sanitizeMessage(null));
        assertEquals("Unknown error", ErrorCode.sanitizeMessage("   "));

        String huge = "x".repeat(100_000);
        String sanitized = ErrorCode.sanitizeMessage(huge);
        assertNotNull(sanitized);
        assertTrue(sanitized.length() <= 1000);
    }

    @Test
    public void describeThrowableFallsBackToClassAndCause() {
        assertEquals("Unknown error", LLMCallback.describeThrowable(null));
        assertEquals("ConnectException", LLMCallback.describeThrowable(new ConnectException()));
        assertEquals("IllegalStateException: ConnectException",
                LLMCallback.describeThrowable(new IllegalStateException(null, new ConnectException())));
        assertEquals("boom", LLMCallback.describeThrowable(new IllegalStateException("boom")));
    }
}
