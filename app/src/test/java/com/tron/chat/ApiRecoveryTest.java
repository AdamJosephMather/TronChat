package com.tron.chat;

import org.junit.Test;
import static org.junit.Assert.*;
import java.net.*;
import java.io.*;
import java.util.concurrent.*;

public class ApiRecoveryTest {
    @Test public void stalledAttemptRetriesBeforeOverallDeadline() throws Exception {
        long oldAttempt = Api.attemptTimeoutMs;
        ExecutorService server = Executors.newSingleThreadExecutor();
        try (ServerSocket listener = new ServerSocket(0)) {
            Api.attemptTimeoutMs = 1500;
            Future<?> handled = server.submit(() -> {
                try (Socket stalled = listener.accept()) {
                    // Leave the first connection unanswered, but serve the retry.
                    try (Socket retry = listener.accept()) {
                        BufferedReader request = new BufferedReader(new InputStreamReader(retry.getInputStream()));
                        while (!request.readLine().isEmpty()) { }
                        retry.getOutputStream().write(("HTTP/1.0 200 OK\r\nContent-Length: 2\r\n\r\nOK").getBytes("UTF-8"));
                        retry.getOutputStream().flush();
                    }
                } catch (IOException e) { throw new RuntimeException(e); }
            });
            byte[] result = Api.request("http://127.0.0.1:" + listener.getLocalPort(), "test", "/v1/status", null);
            assertEquals("OK", new String(result, "UTF-8"));
            handled.get(3, TimeUnit.SECONDS);
        } finally {
            Api.attemptTimeoutMs = oldAttempt;
            server.shutdownNow();
        }
    }
}

