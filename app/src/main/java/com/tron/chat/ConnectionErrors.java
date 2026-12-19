package com.tron.chat;

import java.io.IOException;
import java.util.Locale;

final class ConnectionErrors {
    // Exception messages may be null (including Android Keystore failures).
    // Record types and code locations without credentials, URLs or message bodies.
    static String diagnostic(String stage, Throwable error) {
        StringBuilder result = new StringBuilder(stage);
        for (int depth = 0; error != null && depth < 6; depth++, error = error.getCause()) {
            result.append("\n").append(error.getClass().getName());
            int count = 0;
            for (StackTraceElement frame : error.getStackTrace()) {
                if (count++ >= 5) break;
                result.append("\n  ").append(frame);
            }
        }
        return result.toString();
    }
    static IOException failure(String stage, Exception error) {
        return new IOException(diagnostic(stage, error), error);
    }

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
