package com.tron.chat;

import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.json.*;
import android.content.Context;

final class Api {
    static volatile long baseTimeoutMs = 45000;
    static volatile long uploadAllowanceMs = 120000;
    static final int CONNECT_TIMEOUT_MS = 12000;
    static final int READ_TIMEOUT_MS = 32000;
    private static final ExecutorService WORKERS = Executors.newCachedThreadPool(r -> {
        Thread thread = new Thread(r, "tron-request");
        thread.setDaemon(true);
        return thread;
    });

    /** Total time one request may take: a floor plus an allowance for its upload size. */
    static long timeoutFor(int bodyBytes) {
        long extra = bodyBytes <= 0 ? 0 : Math.min(uploadAllowanceMs, bodyBytes / 60L);
        return baseTimeoutMs + extra;
    }

    /** Handle the UI can use to abandon an in-flight request (e.g. tap send again to cancel). */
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
        final AtomicReference<HttpURLConnection> open = new AtomicReference<>();
        final Future<byte[]> task = WORKERS.submit(() -> exchange(base, password, path, data, open, job));
        try {
            return task.get(timeoutFor(data == null ? 0 : data.length), TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            abandon(task, open);
            throw new IOException("The server didn't answer in time. Check your connection and tap send to retry; your draft is kept.");
        } catch (InterruptedException interrupted) {
            abandon(task, open);
            Thread.currentThread().interrupt();
            throw new IOException("Send cancelled");
        } catch (ExecutionException failure) {
            Throwable cause = failure.getCause();
            if (job != null && job.isCancelled()) throw new IOException("Send cancelled");
            if (cause instanceof Exception) throw (Exception) cause;
            throw new IOException(String.valueOf(cause));
        }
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
                if (code == 401) throw new IOException("Incorrect password. Open connection settings.");
                if (code == 429) throw new IOException("Too many login attempts. Wait one minute.");
                throw new IOException("Server returned HTTP " + code);
            }
            try (InputStream in = conn.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192]; int count;
                while ((count = in.read(buffer)) != -1) {
                    out.write(buffer, 0, count);
                    if (out.size() > 14*1024*1024) throw new IOException("Response too large");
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
        byte[] data = request(Store.url(c), Store.password(c), path, body, job);
        return new JSONObject(new String(data, java.nio.charset.StandardCharsets.UTF_8));
    }
}
