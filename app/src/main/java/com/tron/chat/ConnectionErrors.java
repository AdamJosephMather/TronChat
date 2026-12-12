package com.tron.chat;

import java.io.IOException;
import java.util.Locale;

final class ConnectionErrors {
    static IOException explain(IOException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            String message = String.valueOf(cause.getMessage()).toLowerCase(Locale.ROOT);
            if (message.contains("unable to parse tls packet header") || message.contains("wrong_version_number")
                    || message.contains("unsupported or unrecognized ssl message") || message.contains("not an ssl/tls record")) {
                return new IOException("This port serves HTTP, but your URL uses HTTPS. "
                    + "Connect to an HTTPS-enabled port on your server. "
                    + "For a trusted local-network test, use http:// instead of https://.", error);
            }
        }
        return error;
    }
}
