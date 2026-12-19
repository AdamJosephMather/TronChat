package com.tron.chat;

import android.content.Context;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.*;

/** Finite, foreground-only history fetches. No polling, timer, or service. */
final class ChatSync implements AutoCloseable {
    static volatile String status = "Ready";
    static volatile boolean needsCredentials;
    private final Context context;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private Runnable changed;
    private boolean active, queued, draining, closed;
    private long generation;

    ChatSync(Context context, Runnable changed) {
        this.context = context.getApplicationContext(); this.changed = changed;
    }
    synchronized void start() { if (!closed) { active = true; generation++; request(); } }
    synchronized void stop() { active = false; queued = false; generation++; }
    synchronized void request() {
        if (closed || !active || Store.url(context).isEmpty() || !Store.prefs(context).getBoolean("enabled", false)) return;
        queued = true;
        if (!draining) { draining = true; executor.execute(this::drain); }
    }
    private void drain() {
        while (true) {
            long expected;
            synchronized (this) {
                if (closed || !active || !queued) { draining = false; return; }
                expected = generation; queued = false;
            }
            try {
                long cursor = Store.prefs(context).getLong("cursor", 0);
                JSONObject response = Api.json(context, "/v1/messages?after=" + cursor + "&wait=0", null);
                synchronized (this) {
                    if (closed || !active || expected != generation) continue;
                    JSONArray messages = response.getJSONArray("messages");
                    Store.append(context, messages);
                    needsCredentials = false;
                    status = response.optString("state", "idle");
                    if (messages.length() == 100) queued = true; // Drain older history, then stop.
                    if (changed != null) changed.run();
                }
            } catch (Exception error) {
                synchronized (this) {
                    if (closed || !active || expected != generation) continue;
                    needsCredentials = error instanceof Store.CredentialException;
                    status = needsCredentials ? "Saved password unavailable · Tap to reconnect"
                            : "Tap to retry · " + (error.getMessage() == null ? "Server unavailable" : error.getMessage());
                    if (changed != null) changed.run();
                }
            }
        }
    }
    @Override public synchronized void close() { stop(); closed = true; changed = null; executor.shutdown(); }
}
