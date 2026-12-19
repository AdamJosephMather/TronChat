package com.tron.chat;

import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.json.*;
import android.content.Context;

final class Api {
    static volatile long baseTimeoutMs = 45000;
    static volatile long attemptTimeoutMs = 32000;
    static volatile long uploadAllowanceMs = 120000;
    static final int ATTEMPTS = 3;
    static final long RETRY_PAUSE_MS = 400;
    static final int CONNECT_TIMEOUT_MS = 12000;
    static final int READ_TIMEOUT_MS = 32000;
    private static final ExecutorService WORKERS = Executors.newCachedThreadPool(r -> {
        Thread thread = new Thread(r, "tron-request");
        thread.setDaemon(true);
        return thread;
    });

    /** Total time one request may take, across all attempts: a floor plus an upload allowance. */
    static long timeoutFor(int bodyBytes) {
        long extra = bodyBytes <= 0 ? 0 : Math.min(uploadAllowanceMs, bodyBytes / 60L);
        return baseTimeoutMs + extra;
    }

    /** A refusal from the server (bad password, HTTP error); never retried. */
    static final class Fatal extends IOException {
        Fatal(String message) { super(message); }
    }

    /** Handle the UI can use to abandon an in-flight request (tapping send again cancels). */
    static final class Job {
        private volatile HttpURLConnection connection;
        private volatile boolean cancelled;
        void cancel() { cancelled = true; HttpURLConnection c = connection; if (c != null) c.disconnect(); }
        boolean isCancelled() { return cancelled; }
        void attach(HttpURLConnection value) { connection = value; if (cancelled) value.disconnect(); }
    }

    static byte[] request(String base, String password, String path, JSONObject body) throws Exception {
        return request(base, password, path, body, null);
    }

    static byte[] request(String base, String password, String path, JSONObject body, Job job) throws Exception {
        final byte[] data = body == null ? null : body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        final long budget = timeoutFor(data == null ? 0 : data.length);
        final long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(budget);
        Exception last = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            if (job != null && job.isCancelled()) throw new IOException("Send cancelled");
            final AtomicReference<HttpURLConnection> open = new AtomicReference<>();
            final Future<byte[]> task = WORKERS.submit(() -> exchange(base, password, path, data, open, job));
            long left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            if (left <= 0) { abandon(task, open); break; }
            try {
                return task.get(Math.min(left, attemptTimeoutMs + budget - baseTimeoutMs), TimeUnit.MILLISECONDS);
            } catch (TimeoutException timeout) {
                abandon(task, open);
                last = new SocketTimeoutException("The server did not answer in time");
                if (attempt == ATTEMPTS) break;
            } catch (InterruptedException interrupted) {
                abandon(task, open);
                Thread.currentThread().interrupt();
                throw new IOException("Send cancelled");
            } catch (ExecutionException failure) {
                Throwable cause = failure.getCause();
                if (job != null && job.isCancelled()) throw new IOException("Send cancelled");
                if (cause instanceof Fatal) throw (Exception) cause;
                if (!(cause instanceof Exception)) throw new IOException(String.valueOf(cause));
                last = (Exception) cause;
                if (!(cause instanceof IOException) || attempt == ATTEMPTS
                        || System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(RETRY_PAUSE_MS * attempt) >= deadline) break;
                // Connection-level failures (a dropped mobile link, a stale pooled socket)
                // are retried on a fresh connection. Sends are safe to repeat: the server
                // deduplicates them by the client_id in the body.
            }
            if (job != null && job.isCancelled()) throw new IOException("Send cancelled");
            if (TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()) <= RETRY_PAUSE_MS * attempt) break;
            Thread.sleep(RETRY_PAUSE_MS * attempt);
        }
        throw explain(last == null ? new SocketTimeoutException("Request timed out") : last);
    }

    /** A readable summary plus what to do next; the original exception is kept as the cause. */
    static Exception explain(Exception error) {
        Throwable root = error;
        StringBuilder text = new StringBuilder();
        for (int depth = 0; root != null && depth < 4; depth++, root = root.getCause()) {
            String message = String.valueOf(root.getMessage()).trim();
            if (message.isEmpty() || message.equals("null") || text.indexOf(message) >= 0) continue;
            if (text.length() > 0) text.append(" / ");
            text.append(message);
        }
        if (text.length() == 0) text.append(error.getClass().getSimpleName());
        return new IOException("Couldn't finish talking to the server (" + text + ").\n\n"
            + "Retrying is safe: the same message id is reused, so it can't be sent twice.", error);
    }

    private static void abandon(Future<byte[]> task, AtomicReference<HttpURLConnection> open) {
        task.cancel(true);
        HttpURLConnection connection = open.get();
        if (connection != null) connection.disconnect();
    }

    private static byte[] exchange(String base, String password, String path, byte[] data,
                                   AtomicReference<HttpURLConnection> open, Job job) throws Exception {
        HttpURLConnection conn = (HttpURLConnection)new URL(base + path).openConnection();
        open.set(conn);
        if (job != null) job.attach(conn);
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS); conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setInstanceFollowRedirects(false);
        conn.setUseCaches(false);
        // The server answers with HTTP/1.0 and closes each socket. Without this the
        // Android client can hand a later request the socket the server already closed,
        // which surfaces as IOException "connection closed" on an otherwise fine network.
        conn.setRequestProperty("Connection", "close");
        conn.setRequestProperty("Authorization", "Bearer " + password);
        try {
            if (data != null) {
                conn.setRequestMethod("POST"); conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setFixedLengthStreamingMode(data.length);
                try (OutputStream out = conn.getOutputStream()) { out.write(data); }
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                if (code == 401) throw new Fatal("Incorrect password. Open connection settings.");
                if (code == 429) throw new Fatal("Too many login attempts. Wait one minute.");
                throw new Fatal("Server returned HTTP " + code);
            }
            try (InputStream in = conn.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192]; int count;
                while ((count = in.read(buffer)) != -1) {
                    out.write(buffer, 0, count);
                    if (out.size() > 14*1024*1024) throw new Fatal("Response too large");
                }
                return out.toByteArray();
            }
        } catch (javax.net.ssl.SSLException error) {
            throw ConnectionErrors.explain(error);
        } finally { conn.disconnect(); }
    }

    static JSONObject json(Context c, String path, JSONObject body) throws Exception {
        return json(c, path, body, null);
    }
    static JSONObject json(Context c, String path, JSONObject body, Job job) throws Exception {
        String password;
        try { password = Store.password(c); }
        catch (Store.CredentialException error) { throw error; }
        byte[] data;
        try { data = request(Store.url(c), password, path, body, job); }
        catch (Exception error) {
            throw new IOException((error.getMessage() == null ? "Request failed" : error.getMessage())
                    + "\n\n" + ConnectionErrors.diagnostic("HTTP request", error), error);
        }
        try { return new JSONObject(new String(data, java.nio.charset.StandardCharsets.UTF_8)); }
        catch (Exception error) {
            throw ConnectionErrors.failure("Server replied, but its response could not be read", error);
        }
    }
}
