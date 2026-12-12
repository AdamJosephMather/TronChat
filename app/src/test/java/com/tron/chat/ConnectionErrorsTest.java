package com.tron.chat;

import java.io.IOException;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import org.junit.Test;
import static org.junit.Assert.*;

public class ConnectionErrorsTest {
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
