package com.tron.chat;

import java.io.IOException;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import org.junit.Test;
import static org.junit.Assert.*;

public class ConnectionErrorsTest {
    @Test public void missingMessageStillIdentifiesFailureAndLocation() {
        Exception error = new Exception();
        String details = ConnectionErrors.diagnostic("Unlock password", error);
        assertTrue(details.contains("Unlock password"));
        assertTrue(details.contains("java.lang.Exception"));
        assertTrue(details.contains("ConnectionErrorsTest"));
        assertFalse(details.contains("null"));
    }
    @Test public void diagnosticOmitsSensitiveExceptionMessages() {
        Exception error = new Exception("private message or password", new IllegalStateException("secret"));
        String details = ConnectionErrors.diagnostic("HTTP request", error);
        assertTrue(details.contains("IllegalStateException"));
        assertFalse(details.contains("private message"));
        assertFalse(details.contains("secret"));
    }

    @Test public void androidPlaintextTlsErrorGetsActionableExplanation() {
        IOException error = new SSLException("Unable to parse TLS packet header");
        IOException explained = ConnectionErrors.explain(error);
        assertTrue(explained.getMessage().contains("This port serves HTTP"));
        assertSame(error, explained.getCause());
    }
    @Test public void nestedTlsMismatchIsRecognized() {
        IOException error = new SSLException("Connection failed", new IOException("error: WRONG_VERSION_NUMBER"));
        assertNotSame(error, ConnectionErrors.explain(error));
    }
    @Test public void certificateErrorsArePreserved() {
        IOException error = new SSLHandshakeException("Trust anchor for certification path not found");
        assertSame(error, ConnectionErrors.explain(error));
    }
    @Test public void networkErrorsArePreserved() {
        IOException error = new IOException("Connection refused");
        assertSame(error, ConnectionErrors.explain(error));
    }
}
