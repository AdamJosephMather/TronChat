package com.tron.chat;

import org.junit.Test;
import static org.junit.Assert.*;

public class ApiTimeoutTest {
    @Test public void requestDeadlineGrowsWithUploadAndIsBounded() {
        long small = Api.timeoutFor(0);
        long image = Api.timeoutFor(2 * 1024 * 1024);
        long huge = Api.timeoutFor(Integer.MAX_VALUE >> 1);
        assertTrue(small > 0);
        assertTrue(image >= small);
        assertTrue(huge <= Api.baseTimeoutMs + Api.uploadAllowanceMs);
    }
}
