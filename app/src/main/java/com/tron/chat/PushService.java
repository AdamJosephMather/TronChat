package com.tron.chat;

import com.google.firebase.messaging.*;
import org.json.*;

public class PushService extends FirebaseMessagingService {
    @Override public void onNewToken(String token) {
        Store.prefs(this).edit().putString("fcm_token", token).apply(); register();
    }
    void register() {
        if (Store.url(this).isEmpty() || !Store.prefs(this).getBoolean("enabled", false)) return;
        new Thread(() -> {
            try { Api.json(this, "/v1/devices", new JSONObject().put("token", Store.prefs(this).getString("fcm_token", ""))); }
            catch (Exception ignored) { }
        }).start();
    }
    @Override public void onMessageReceived(RemoteMessage message) {
        android.util.Log.i("TronPush", "Firebase message received");
        if (!Store.prefs(this).getBoolean("enabled", false)) {
            android.util.Log.i("TronPush", "Push ignored: connection disabled");
            return;
        }
        Notifications.channels(this);
        try { Notifications.message(this, Long.parseLong(message.getData().getOrDefault("message_id", "0")), "New message from Tron"); }
        catch (Exception ignored) { }
        Store.broadcast(this);
    }
    @Override public void onDeletedMessages() {
        if (Store.prefs(this).getBoolean("enabled", false)) Store.broadcast(this);
    }
}
